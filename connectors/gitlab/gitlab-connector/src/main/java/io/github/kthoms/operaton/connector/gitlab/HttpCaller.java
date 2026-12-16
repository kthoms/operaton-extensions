/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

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
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends HTTP requests with the account's timeouts and the bounded retry of rate-limited and
 * transient failures. Redirects are never followed: the access token must not follow a redirect to
 * another URL; the caller reports the failure.
 *
 * <p>What is retried: a rate limit (HTTP 429) for every method, because GitLab rejected the request
 * without executing it; HTTP 500, 502, 503, 504 and I/O failures only for idempotent requests (GET),
 * because a POST may have been executed. The wait is {@code Retry-After}, else the time until {@code
 * RateLimit-Reset}, else the minute GitLab documents for an unannounced limit; for a transient failure
 * {@code Retry-After} when sent, else {@code retry-delay} doubled per retry. A wait above {@code
 * max-retry-wait} ends the retries, and the last answer becomes a {@link GitlabRateLimitedException}
 * (429) or a {@link GitlabApiException} naming the wait. https://docs.gitlab.com/ee/security/rate_limits.html
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state.
 */
final class HttpCaller {

    private static final Logger LOG = LoggerFactory.getLogger(HttpCaller.class);
    static final long MAX_BODY_BYTES = 8L * 1024 * 1024;
    private static final Duration UNANNOUNCED_LIMIT_WAIT = Duration.ofSeconds(60);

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
    private final Duration maxCallDuration;
    private final Sleeper sleeper;
    private final Clock clock;
    private final ScheduledExecutorService watchdog;

    /**
     * @param watchdog closes the streams of answers that stall after their headers; owned by the registry, which
     *     shuts it down
     */
    HttpCaller(
            String description,
            GitlabAccountConfig config,
            Sleeper sleeper,
            Clock clock,
            ScheduledExecutorService watchdog) {
        this.description = description;
        this.watchdog = watchdog;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout());
        SSLContext trust = TlsTrust.sslContext(description, config);
        if (trust != null) {
            builder.sslContext(trust);
        }
        this.client = builder.build();
        this.maxRetries = config.getMaxRetries();
        this.timeout = config.getRequestTimeout();
        this.retryDelay = config.getRetryDelay();
        this.maxRetryWait = config.getMaxRetryWait();
        this.maxCallDuration = config.getMaxCallDuration();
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
     * @throws GitlabException for an I/O failure that is not retried or persisted
     */
    Raw send(HttpRequest request, boolean idempotent) {
        if (watchdog.isShutdown()) {
            throw new GitlabException("Cannot call " + description + ": the connector was closed");
        }
        long start = System.nanoTime();
        Duration slept = Duration.ZERO;
        int retries = 0;
        while (true) {
            Raw raw = null;
            GitlabException failure = null;
            try {
                raw = attempt(request);
            } catch (TransportException e) {
                failure = e.toGitlab(description);
                if (!idempotent) {
                    throw failure;
                }
            }
            Duration wait;
            if (raw != null) {
                RateLimit limit = rateLimit(raw, clock);
                if (limit != null) {
                    wait = limit.delay();
                } else if (idempotent && isTransient(raw.status())) {
                    Duration asked = retryAfter(raw.headers());
                    wait = asked != null ? asked : retryDelay.multipliedBy(1L << Math.min(retries, 20));
                } else {
                    return raw;
                }
            } else {
                wait = retryDelay.multipliedBy(1L << Math.min(retries, 20));
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            if (slept.compareTo(elapsed) > 0) {
                elapsed = slept; // a sleeper that does not really sleep (tests) still counts
            }
            // max-call-duration: the next attempt must be able to finish inside it, whatever it takes
            boolean overBudget = elapsed.plus(wait).plus(timeout).compareTo(maxCallDuration) > 0;
            if (retries >= maxRetries || wait.compareTo(maxRetryWait) > 0 || overBudget) {
                if (overBudget && retries < maxRetries && wait.compareTo(maxRetryWait) <= 0) {
                    LOG.warn(
                            "{} answered {}; not retrying: another attempt after {} could pass max-call-duration {}",
                            description,
                            raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                            wait,
                            maxCallDuration);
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
            slept = slept.plus(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GitlabException("Interrupted while waiting to retry " + description, e);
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
            throw new GitlabException("Interrupted while calling " + description, e);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new TransportException(new HttpTimeoutException("no response within " + timeout));
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw new TransportException(io);
            }
            throw new GitlabException(
                    "Cannot call " + description + ": "
                            + e.getCause().getClass().getSimpleName(),
                    e.getCause());
        }
        InputStream in = response.body();
        ReadGuard state = new ReadGuard();
        ScheduledFuture<?> guard = watchdog.schedule(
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
                throw new GitlabException(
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

        GitlabException toGitlab(String description) {
            return new GitlabException(
                    "Cannot call " + description + ": " + getCause().getClass().getSimpleName()
                            + " (check the base-url, the network and the timeouts)",
                    getCause());
        }
    }

    private static boolean isTransient(int status) {
        return status == 500 || status == 502 || status == 503 || status == 504;
    }

    /**
     * The rate-limit rejection in {@code raw}, or {@code null} when the answer is none: HTTP 429. The wait is
     * {@code Retry-After} (seconds), else the time until {@code RateLimit-Reset} (UTC epoch seconds), else a minute.
     */
    static RateLimit rateLimit(Raw raw, Clock clock) {
        if (raw.status() != 429) {
            return null;
        }
        HttpHeaders headers = raw.headers();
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
            wait = UNANNOUNCED_LIMIT_WAIT;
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

    /** The time of {@code RateLimit-Reset} (UTC epoch seconds), or {@code null}. */
    static Instant reset(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("ratelimit-reset");
        if (value.isEmpty()) {
            return null;
        }
        try {
            return Instant.ofEpochSecond(Long.parseLong(value.get().trim()));
        } catch (NumberFormatException | java.time.DateTimeException e) {
            LOG.warn("Ignoring an unparseable ratelimit-reset value");
            return null;
        }
    }
}
