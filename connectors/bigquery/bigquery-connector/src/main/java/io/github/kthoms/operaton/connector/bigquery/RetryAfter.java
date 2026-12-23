/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import com.google.api.client.http.HttpRequestInitializer;
import com.google.api.client.http.HttpResponseInterceptor;
import com.google.cloud.ServiceOptions;
import com.google.cloud.http.HttpTransportOptions;
import java.io.Serial;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code Retry-After} header of a BigQuery answer (seconds or an HTTP date, RFC 9110 section 10.2.3), and the
 * wait before the next attempt that honours it. Both retry loops of the connector use it: {@link ResultReader} reads
 * the header of its own requests, and the SDK's requests record it through {@link #transportOptions}, because a
 * {@code BigQueryException} does not carry the headers of the answer.
 */
final class RetryAfter {

    private static final Logger LOG = LoggerFactory.getLogger(RetryAfter.class);

    /** The {@code Retry-After} of the last answer the SDK received on this thread, {@code null} for none. */
    private static final ThreadLocal<Duration> LAST = new ThreadLocal<>();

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
     * @param what what failed, the start of the message of that failure
     */
    static long checkFits(long waitMillis, Duration retryAfter, Deadline deadline, String what) {
        long remaining = deadline.remaining().toMillis();
        if (retryAfter != null && retryAfter.toMillis() >= remaining) {
            throw new BigqueryConnectorException(what + "; BigQuery asked to wait " + retryAfter.toMillis()
                    + " ms before the next attempt (Retry-After), more than the " + remaining
                    + " ms left of max-call-duration, so it is not retried");
        }
        return Math.min(waitMillis, Math.max(1, remaining - 1));
    }

    /** Clears what {@link #last()} returns, before an SDK call. */
    static void clear() {
        LAST.remove();
    }

    /** The {@code Retry-After} of the last answer the SDK received on this thread since {@link #clear()}. */
    static Duration last() {
        return LAST.get();
    }

    /**
     * Transport options of the SDK client whose requests record the {@code Retry-After} of every answer on the
     * calling thread (the SDK executes a request on the thread that calls it).
     */
    static HttpTransportOptions transportOptions(int connectTimeoutMillis, int readTimeoutMillis) {
        return new Recording(HttpTransportOptions.newBuilder()
                .setConnectTimeout(connectTimeoutMillis)
                .setReadTimeout(readTimeoutMillis));
    }

    private static final class Recording extends HttpTransportOptions {

        @Serial
        private static final long serialVersionUID = 1L;

        Recording(HttpTransportOptions.Builder builder) {
            super(builder);
        }

        @Override
        public HttpRequestInitializer getHttpRequestInitializer(ServiceOptions<?, ?> serviceOptions) {
            HttpRequestInitializer delegate = super.getHttpRequestInitializer(serviceOptions);
            return request -> {
                delegate.initialize(request);
                HttpResponseInterceptor previous = request.getResponseInterceptor();
                request.setResponseInterceptor(response -> {
                    LAST.set(parse(response.getHeaders().getFirstHeaderStringValue("Retry-After")));
                    if (previous != null) {
                        previous.interceptResponse(response);
                    }
                });
            };
        }
    }
}
