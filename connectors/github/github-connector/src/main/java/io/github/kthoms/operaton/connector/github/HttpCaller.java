/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends HTTP requests with the account's timeouts and the bounded retry of rate-limited and
 * transient failures. Redirects are never followed: GitHub answers 301 for a renamed repository,
 * and the access token must not follow it to another URL; the caller reports the failure.
 *
 * <p>What is retried: a rate limit (HTTP 429, or 403 with {@code x-ratelimit-remaining: 0}, a
 * {@code retry-after} header or a "rate limit" message) for every method, because GitHub rejected
 * the request without executing it; HTTP 502, 503, 504 and I/O failures only for idempotent
 * requests (GET), because a POST may have been executed. The wait is {@code retry-after}, else the
 * time until {@code x-ratelimit-reset}, else, for an unannounced secondary limit, the minute GitHub
 * documents; for a transient failure {@code retry-delay} doubled per retry. A wait above {@code
 * max-retry-wait} or a retry that could not finish inside {@code max-call-duration} ends the retries, and the last answer becomes a {@link GithubRateLimitedException}
 * naming the reset time.
 * https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state.
 */
final class HttpCaller {

    private static final Logger LOG = LoggerFactory.getLogger(HttpCaller.class);
    static final long MAX_BODY_BYTES = 8L * 1024 * 1024;
    /** Closes the streams of answers that stall after their headers; one daemon thread serves every account. */
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "github-connector-response-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    private static final Duration SECONDARY_LIMIT_WAIT = Duration.ofSeconds(60);

    /** An HTTP answer with the body read completely (never above the cap). */
    record Raw(int status, HttpHeaders headers, byte[] body) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }
    }

    /** A rate-limit rejection: how long to wait and when the limit resets. */
    record RateLimit(Duration delay, Instant resetAt) {}

    private final String description;
    private final HttpClient client;
    private final int maxRetries;
    private final Duration timeout;
    private final Duration retryDelay;
    private final Duration maxRetryWait;
    private final Sleeper sleeper;
    private final Clock clock;

    HttpCaller(String description, GithubAccountConfig config, Sleeper sleeper, Clock clock) {
        this.description = description;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout())
                .build();
        this.maxRetries = config.getMaxRetries();
        this.timeout = config.getRequestTimeout();
        this.retryDelay = config.getRetryDelay();
        this.maxRetryWait = config.getMaxRetryWait();
        this.sleeper = sleeper;
        this.clock = clock;
    }

    Clock clock() {
        return clock;
    }

    /**
     * Sends {@code request}, retrying as described above.
     *
     * @param idempotent whether repeating the request after an unknown outcome is safe
     * @return the last answer, successful or not
     * @throws GithubException for an I/O failure that is not retried or persisted
     */
    Raw send(HttpRequest request, boolean idempotent, CallBudget budget) {
        if (!budget.mayStartRequest()) {
            throw new GithubException("Cannot call " + description + ": the max-call-duration " + budget.max()
                    + " of the call is used up by earlier requests of the same call");
        }
        int retries = 0;
        while (true) {
            Raw raw = null;
            GithubException failure = null;
            try {
                raw = attempt(request);
            } catch (TransportException e) {
                failure = e.toGithub(description);
                if (!idempotent) {
                    throw failure;
                }
            }
            Duration wait;
            if (raw != null) {
                RateLimit limit = rateLimit(raw, clock);
                if (limit != null) {
                    wait = limit.delay();
                } else if (idempotent && (raw.status() == 502 || raw.status() == 503 || raw.status() == 504)) {
                    wait = retryDelay.multipliedBy(1L << Math.min(retries, 20));
                } else {
                    return raw;
                }
            } else {
                wait = retryDelay.multipliedBy(1L << Math.min(retries, 20));
            }
            // max-call-duration: the next attempt must be able to finish inside it, whatever it takes
            boolean overBudget = budget.cannotAfford(wait);
            if (retries >= maxRetries || wait.compareTo(maxRetryWait) > 0 || overBudget) {
                if (overBudget && retries < maxRetries && wait.compareTo(maxRetryWait) <= 0) {
                    LOG.warn(
                            "{} answered {}; not retrying: another attempt after {} could pass max-call-duration {}",
                            description,
                            raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                            wait,
                            budget.max());
                }
                if (raw != null) {
                    return raw;
                }
                throw failure;
            }
            retries++;
            LOG.warn(
                    "{} answered {}; retry {}/{} after {}",
                    description,
                    raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                    retries,
                    maxRetries,
                    wait);
            budget.slept(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GithubException("Interrupted while waiting to retry " + description, e);
            }
        }
    }

    /**
     * One attempt under one deadline of {@code request-timeout} for the whole answer, body included:
     * {@link HttpRequest#timeout()} stops at the response headers, so a server that sends headers and then
     * stalls would block the job thread for ever. The send is asynchronous and bounded by the deadline; the body
     * read is bounded by a watchdog that closes the stream (which aborts the exchange) when the deadline passes.
     */
    private Raw attempt(HttpRequest request) throws TransportException {
        long deadline = System.nanoTime() + timeout.toNanos();
        CompletableFuture<HttpResponse<InputStream>> pending =
                client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> response;
        try {
            response = pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new GithubException("Interrupted while calling " + description, e);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new TransportException(new HttpTimeoutException("no response within " + timeout));
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw new TransportException(io);
            }
            throw new GithubException(
                    "Cannot call " + description + ": "
                            + e.getCause().getClass().getSimpleName(),
                    e.getCause());
        }
        InputStream in = response.body();
        ReadGuard state = new ReadGuard();
        ScheduledFuture<?> guard = WATCHDOG.schedule(
                () -> {
                    if (!state.expire()) {
                        return; // the read finished first: the answer is complete and stays
                    }
                    try {
                        in.close();
                    } catch (IOException e) {
                        LOG.debug("Closing the stalled response of {} failed: {}", description, e.toString());
                    }
                },
                Math.max(1, deadline - System.nanoTime()),
                TimeUnit.NANOSECONDS);
        try (in) {
            byte[] body = in.readNBytes((int) MAX_BODY_BYTES + 1);
            if (!state.complete()) {
                throw new HttpTimeoutException("the response body did not arrive within " + timeout);
            }
            if (body.length > MAX_BODY_BYTES) {
                throw new GithubException(
                        "The response of " + description + " is larger than the allowed " + MAX_BODY_BYTES + " bytes");
            }
            return new Raw(response.statusCode(), response.headers(), body);
        } catch (IOException e) {
            throw new TransportException(
                    state.expired()
                            ? new HttpTimeoutException("the response body did not arrive within " + timeout)
                            : e);
        } finally {
            guard.cancel(false);
        }
    }

    /**
     * Decides, once, whether one body read finished or timed out: the reader calls {@link #complete()} when
     * it has the whole body, the watchdog {@link #expire()}s at the deadline, and whichever comes first wins. A
     * complete answer is therefore never discarded because the deadline passed an instant later, which for a POST
     * would turn an executed call into a reported failure and a duplicate on repeat.
     */
    static final class ReadGuard {
        private static final int RUNNING = 0;
        private static final int DONE = 1;
        private static final int EXPIRED = 2;
        private final java.util.concurrent.atomic.AtomicInteger state = new java.util.concurrent.atomic.AtomicInteger();

        /** @return whether the read completed in time ({@code false}: the watchdog expired it first) */
        boolean complete() {
            return state.compareAndSet(RUNNING, DONE);
        }

        /** @return whether the deadline won; {@code false} when the read had completed already */
        boolean expire() {
            return state.compareAndSet(RUNNING, EXPIRED);
        }

        boolean expired() {
            return state.get() == EXPIRED;
        }
    }

    /** An I/O failure of one attempt, the only failure that is retried. */
    private static final class TransportException extends Exception {
        private static final long serialVersionUID = 1L;

        TransportException(IOException cause) {
            super(cause);
        }

        GithubException toGithub(String description) {
            return new GithubException(
                    "Cannot call " + description + ": " + getCause().getClass().getSimpleName()
                            + " (check the base-url, the network and the timeouts)",
                    getCause());
        }
    }

    /**
     * The rate-limit rejection in {@code raw}, or {@code null} when the answer is none. HTTP 429 always is
     * one; HTTP 403 only with {@code x-ratelimit-remaining: 0}, a {@code retry-after} header or a message
     * that names the rate limit, because 403 also means "no permission".
     */
    static RateLimit rateLimit(Raw raw, Clock clock) {
        HttpHeaders headers = raw.headers();
        boolean limited = raw.status() == 429;
        if (raw.status() == 403) {
            limited = "0".equals(headers.firstValue("x-ratelimit-remaining").orElse(null))
                    || headers.firstValue("retry-after").isPresent()
                    || new String(raw.body(), java.nio.charset.StandardCharsets.UTF_8)
                            .toLowerCase(Locale.ROOT)
                            .contains("rate limit");
        }
        if (!limited) {
            return null;
        }
        Instant now = clock.instant();
        Duration retryAfter = retryAfter(headers);
        Instant reset = reset(headers);
        Duration wait;
        if (retryAfter != null) {
            wait = retryAfter;
        } else if (reset != null) {
            wait = Duration.between(now, reset);
            wait = wait.isNegative() ? Duration.ZERO : wait;
        } else {
            wait = SECONDARY_LIMIT_WAIT;
        }
        return new RateLimit(wait, reset != null && retryAfter == null ? reset : now.plus(wait));
    }

    /** The wait the service asked for in {@code retry-after} (seconds), or {@code null}. */
    static Duration retryAfter(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("retry-after");
        if (value.isEmpty()) {
            return null;
        }
        try {
            double seconds = Double.parseDouble(value.get().trim());
            if (!Double.isFinite(seconds) || seconds < 0) {
                LOG.warn("Ignoring a retry-after value that is not a finite, non-negative number of seconds");
                return null;
            }
            return Duration.ofMillis((long) Math.ceil(Math.min(seconds, 31_536_000d) * 1000));
        } catch (NumberFormatException e) {
            LOG.warn("Ignoring an unparseable retry-after value");
            return null;
        }
    }

    /** The time of {@code x-ratelimit-reset} (UTC epoch seconds), or {@code null}. */
    static Instant reset(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("x-ratelimit-reset");
        if (value.isEmpty()) {
            return null;
        }
        try {
            return Instant.ofEpochSecond(Long.parseLong(value.get().trim()));
        } catch (NumberFormatException | java.time.DateTimeException e) {
            LOG.warn("Ignoring an unparseable x-ratelimit-reset value");
            return null;
        }
    }
}
