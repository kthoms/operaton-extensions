/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import com.google.api.client.http.HttpResponseException;
import com.google.cloud.bigquery.BigQueryException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code Retry-After} header of a BigQuery answer (seconds or an HTTP date, RFC 9110 section 10.2.3), and the
 * wait before the next attempt that honours it. Both retry loops of the connector use it: {@link ResultReader} reads
 * the header of its own requests, and for the SDK's requests {@link #of} reads it from the HTTP answer that a
 * {@code BigQueryException} keeps as its cause. No state is shared between calls (no thread-local side channel).
 */
final class RetryAfter {

    private static final Logger LOG = LoggerFactory.getLogger(RetryAfter.class);

    private RetryAfter() {}

    /** The wait asked for by a {@code Retry-After} value, or {@code null} when there is none or it is not readable. */
    static Duration parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            double seconds = Double.parseDouble(text);
            if (!Double.isFinite(seconds) || seconds < 0) {
                LOG.warn("Ignoring a Retry-After value that is not a finite, non-negative number of seconds");
                return null;
            }
            return Duration.ofMillis((long) Math.ceil(Math.min(seconds, 31_536_000d) * 1000));
        } catch (NumberFormatException notSeconds) {
            try {
                Duration until = Duration.between(
                        ZonedDateTime.now(), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
                return until.isNegative() ? Duration.ZERO : until;
            } catch (DateTimeParseException notDate) {
                LOG.warn("Ignoring an unparseable Retry-After value");
                return null;
            }
        }
    }

    /**
     * The wait before the next attempt: the exponential backoff of {@code retry-delay} (the shift capped at 10), or
     * the service's {@code Retry-After} when that is longer.
     *
     * @param attempt the number of the attempt that failed, from 0
     */
    static long waitMillis(Duration retryDelay, int attempt, Duration retryAfter) {
        long backoff = retryDelay.toMillis() << Math.min(attempt, 10);
        return retryAfter == null ? backoff : Math.max(backoff, retryAfter.toMillis());
    }

    /**
     * The wait to sleep before the next attempt, inside the call deadline: a backoff that would pass the deadline is
     * cut to end just before it (the next attempt then fails on the deadline, as before), but a {@code Retry-After}
     * that does not fit fails fast instead of sleeping, because an attempt before that time would only be refused
     * again.
     *
     * <p>A {@code Retry-After} longer than {@code max-retry-wait} fails at once too, with a plain {@link
     * BigqueryConnectorException} (never a BPMN error): the job executor's retry takes over instead of this thread
     * sleeping.
     *
     * @param maxRetryWait the longest {@code Retry-After} that is waited for
     * @param what what failed, the start of the message of that failure
     */
    static long checkFits(long waitMillis, Duration retryAfter, Duration maxRetryWait, Deadline deadline, String what) {
        if (retryAfter != null && retryAfter.compareTo(maxRetryWait) > 0) {
            throw new BigqueryConnectorException(what + "; BigQuery asked to wait " + retryAfter.toMillis()
                    + " ms before the next attempt (Retry-After), more than max-retry-wait (" + maxRetryWait.toMillis()
                    + " ms), so it is not retried here; the job retry of the engine takes over");
        }
        long remaining = deadline.remaining().toMillis();
        if (retryAfter != null && retryAfter.toMillis() >= remaining) {
            throw new BigqueryConnectorException(what + "; BigQuery asked to wait " + retryAfter.toMillis()
                    + " ms before the next attempt (Retry-After), more than the " + remaining
                    + " ms left of max-call-duration, so it is not retried");
        }
        return Math.min(waitMillis, Math.max(1, remaining - 1));
    }

    /**
     * The {@code Retry-After} of the answer behind {@code e}, or {@code null}: the SDK keeps the failed HTTP answer as
     * the cause of its {@link BigQueryException} (a {@link HttpResponseException}), which carries the headers. The
     * value travels with the exception, so no state is shared between calls or threads.
     */
    static Duration of(BigQueryException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof HttpResponseException http) {
                return parse(
                        http.getHeaders() == null ? null : http.getHeaders().getFirstHeaderStringValue("Retry-After"));
            }
        }
        return null;
    }
}
