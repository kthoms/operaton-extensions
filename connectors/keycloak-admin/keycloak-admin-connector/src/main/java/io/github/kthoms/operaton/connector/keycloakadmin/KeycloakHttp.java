/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP exchanges of one Keycloak connection: a deadline per attempt that covers the complete answer
 * (headers and body), answers read size-bounded, and the bounded retry of answers that say "try again":
 * HTTP 429 for requests that are safe to repeat, and for the others only when the answer carries a usable
 * {@code Retry-After} (a proxy may have forwarded the request before it answered 429, so without the server's
 * explicit go-ahead a repeat could duplicate the effect); HTTP 502, 503, 504 and I/O failures only for requests
 * that are safe to repeat. The wait is {@code Retry-After}, else {@code retry-delay} doubled per retry; a wait
 * longer than {@code max-retry-wait}, or one that would pass
 * the call's deadline ({@code max-call-duration}), ends the retries. Redirects are never followed: the
 * client secret and the access token must not travel to another URL.
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state.
 */
final class KeycloakHttp {

    private static final Logger LOG = LoggerFactory.getLogger(KeycloakHttp.class);
    /** The largest answer read; Keycloak's answers to the calls of this connector are a few kilobytes. */
    static final long MAX_BODY_BYTES = 8L * 1024 * 1024;

    private static final Set<Integer> TRANSIENT_SERVER_ERRORS = Set.of(502, 503, 504);
    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1,40}");
    private static final Duration LONGEST_WAIT = Duration.ofSeconds(Long.MAX_VALUE);

    /** An HTTP answer: status, headers and the complete body. */
    record Response(int status, HttpHeaders headers, byte[] body) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private final String connection;
    private final KeycloakAdminConnectionConfig config;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient client;

    KeycloakHttp(String connection, KeycloakAdminConnectionConfig config, Sleeper sleeper, Clock clock) {
        this.connection = connection;
        this.config = config;
        this.sleeper = sleeper;
        this.clock = clock;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    Clock clock() {
        return clock;
    }

    /**
     * Sends a request, retrying as described on the class.
     *
     * @param request builds the request for one attempt with the given timeout
     * @param what the call for messages and logs, for example {@code POST /users}; never user data
     * @param idempotent whether repeating the request after an unknown outcome cannot repeat an effect
     * @param deadline when the whole connector call must be done; no attempt or wait reaches past it
     * @return the last answer, successful or not
     * @throws KeycloakAdminException for an I/O failure that is not retried or persisted, a requested wait above
     *     {@code max-retry-wait}, or a used up {@code max-call-duration}
     */
    Response send(Function<Duration, HttpRequest> request, String what, boolean idempotent, Instant deadline) {
        String described = "Keycloak " + what + " (connection '" + connection + "')";
        int retries = 0;
        while (true) {
            Response response;
            try {
                response = exchange(request.apply(attemptTimeout(described, deadline)), described);
            } catch (TransportFailure e) {
                if (!idempotent || retries >= config.getMaxRetries()) {
                    throw e.toException(described, retries);
                }
                Duration wait = backoff(retries);
                retries++;
                LOG.warn(
                        "{} failed with {}; retry {}/{} after {}",
                        described,
                        e.kind(),
                        retries,
                        config.getMaxRetries(),
                        wait);
                pauseWithin(wait, described, deadline);
                continue;
            }
            int status = response.status();
            boolean retryable = status == 429 || (TRANSIENT_SERVER_ERRORS.contains(status) && idempotent);
            if (!retryable) {
                return response;
            }
            Duration requested = retryAfter(response.headers(), clock);
            if (status == 429 && !idempotent && requested == null) {
                // a proxy may have forwarded the request before it answered 429; only the server's explicit
                // Retry-After says it was refused, so a request whose repeat duplicates an effect stops here
                throw new KeycloakAdminApiException(
                        described + " answered HTTP 429 without a usable Retry-After; a request that is not safe to"
                                + " repeat is retried only when the server asks for it with Retry-After, so the job"
                                + " fails and the engine's retry cycle takes over",
                        status,
                        null);
            }
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw new KeycloakAdminApiException(
                        described + " answered HTTP " + status + " and asks to wait " + wait
                                + ", more than max-retry-wait " + config.getMaxRetryWait()
                                + "; the job fails and the engine's retry cycle takes over",
                        status,
                        null);
            }
            if (retries >= config.getMaxRetries()) {
                return response;
            }
            retries++;
            LOG.warn(
                    "{} answered HTTP {}; retry {}/{} after {}",
                    described,
                    status,
                    retries,
                    config.getMaxRetries(),
                    wait);
            pauseWithin(wait, described, deadline);
        }
    }

    /**
     * The timeout of the next attempt: {@code request-timeout}, shortened to what is left of the call's
     * {@code max-call-duration}; fails when nothing is left.
     */
    private Duration attemptTimeout(String described, Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.compareTo(Duration.ofMillis(1)) < 0) {
            throw new KeycloakAdminException(described + ": the connector call would take longer than"
                    + " max-call-duration " + config.getMaxCallDuration() + "; raise max-call-duration (below the job"
                    + " executor's lock time) or lower request-timeout, max-retries or max-retry-wait");
        }
        return left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
    }

    /** Waits before a retry unless the wait would reach past the deadline, which fails the call instead. */
    private void pauseWithin(Duration wait, String described, Instant deadline) {
        if (clock.instant().plus(wait).isAfter(deadline)) {
            throw new KeycloakAdminException(described + ": waiting " + wait + " to retry would exceed"
                    + " max-call-duration " + config.getMaxCallDuration());
        }
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KeycloakAdminException("Interrupted while waiting to retry " + described, e);
        }
    }

    /** The bounded exponential backoff: {@code retry-delay * 2^retry}, plus up to 25 % jitter, at most {@code max-retry-wait}. */
    Duration backoff(int retry) {
        long baseMillis = config.getRetryDelay().toMillis();
        long maxMillis = config.getMaxRetryWait().toMillis();
        // baseMillis << retry overflows exactly when baseMillis > Long.MAX_VALUE >> retry
        long exponential = retry >= 63 || baseMillis > (Long.MAX_VALUE >> retry) ? Long.MAX_VALUE : baseMillis << retry;
        long capped = Math.min(exponential, maxMillis);
        long jitter = ThreadLocalRandom.current().nextLong(capped / 4 + 1);
        long total = capped > Long.MAX_VALUE - jitter ? Long.MAX_VALUE : capped + jitter;
        return Duration.ofMillis(Math.min(total, maxMillis));
    }

    private Response exchange(HttpRequest request, String described) throws TransportFailure {
        try {
            HttpResponse<byte[]> response = sendWithin(request, info -> {
                long announced =
                        info.headers().firstValueAsLong("Content-Length").orElse(-1);
                // an announced size above the limit is refused below without reading the body
                return new CappedBody(announced > MAX_BODY_BYTES ? 1 : (int) (MAX_BODY_BYTES + 1));
            });
            long declared =
                    response.headers().firstValueAsLong("Content-Length").orElse(-1);
            if (declared > MAX_BODY_BYTES) {
                throw new KeycloakAdminException(
                        described + " answers with " + declared + " bytes, more than the allowed " + MAX_BODY_BYTES);
            }
            byte[] body = response.body();
            if (body.length > MAX_BODY_BYTES) {
                throw new KeycloakAdminException(
                        described + " answers with more than the allowed " + MAX_BODY_BYTES + " bytes");
            }
            return new Response(response.statusCode(), response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KeycloakAdminException("Interrupted while calling " + described, e);
        } catch (IOException e) {
            boolean shortened = request.timeout()
                    .filter(t -> t.compareTo(config.getRequestTimeout()) < 0)
                    .isPresent();
            throw new TransportFailure(e, e instanceof HttpTimeoutException && shortened);
        }
    }

    /**
     * Sends {@code request} and waits for the complete answer, body included, for at most the request's
     * timeout. {@code HttpRequest.Builder.timeout} alone only bounds the wait for the response headers, so a
     * server that sends them and then stalls the body would block the job thread for ever.
     */
    private <T> HttpResponse<T> sendWithin(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        Duration timeout = request.timeout()
                .orElseThrow(() -> new IllegalArgumentException("the request has no timeout to bound the exchange"));
        return awaitWithin(client.sendAsync(request, handler), timeout);
    }

    /**
     * Waits for {@code exchange} for at most {@code timeout}. An answer that arrived in full at the moment the
     * timeout passed is returned, never discarded: discarding it would make the caller repeat a request the
     * server has already carried out.
     */
    static <T> HttpResponse<T> awaitWithin(CompletableFuture<HttpResponse<T>> exchange, Duration timeout)
            throws IOException, InterruptedException {
        try {
            return exchange.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new HttpTimeoutException(
                        "no complete response (headers and body) within " + timeout.toMillis() + " ms");
            }
            return outcome(exchange);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw ioFailure(e);
        }
    }

    private static <T> HttpResponse<T> outcome(CompletableFuture<HttpResponse<T>> done)
            throws IOException, InterruptedException {
        try {
            return done.get();
        } catch (ExecutionException e) {
            throw ioFailure(e);
        }
    }

    private static IOException ioFailure(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IOException("the HTTP exchange failed", cause);
    }

    // --- Retry-After -----------------------------------------------------------------------------

    /** The wait the service asked for with {@code Retry-After}, or {@code null}. */
    static Duration retryAfter(HttpHeaders headers, Clock clock) {
        return headers.firstValue("Retry-After").map(v -> parseWait(v, clock)).orElse(null);
    }

    /**
     * {@code Retry-After} is {@code delay-seconds} (digits only) or an HTTP-date (RFC 9110 section 10.2.3). A
     * date in the past means no wait; a number too large for a {@code long} the longest wait, which then
     * exceeds {@code max-retry-wait}; anything else is ignored with a warning and the backoff applies.
     */
    private static Duration parseWait(String value, Clock clock) {
        String text = value.trim();
        if (DELAY_SECONDS.matcher(text).matches()) {
            return text.length() > 18 ? LONGEST_WAIT : Duration.ofSeconds(Long.parseLong(text));
        }
        try {
            Duration until = Duration.between(
                    ZonedDateTime.now(clock), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
            return until.isNegative() ? Duration.ZERO : until;
        } catch (DateTimeParseException notDate) {
            LOG.warn("Ignoring the unparseable Retry-After value");
            return null;
        }
    }

    /** An I/O failure of one attempt: the only failure that is retried, and only for idempotent requests. */
    private final class TransportFailure extends Exception {
        private static final long serialVersionUID = 1L;
        private final boolean ranIntoCallDeadline;

        TransportFailure(IOException cause, boolean ranIntoCallDeadline) {
            super(cause);
            this.ranIntoCallDeadline = ranIntoCallDeadline;
        }

        String kind() {
            return getCause().getClass().getSimpleName();
        }

        KeycloakAdminException toException(String described, int retries) {
            if (ranIntoCallDeadline) {
                return new KeycloakAdminException(
                        described + ": the connector call ran into max-call-duration " + config.getMaxCallDuration()
                                + " while waiting for the answer",
                        getCause());
            }
            return new KeycloakAdminException(
                    "Cannot call " + described + ": " + kind()
                            + (retries > 0
                                    ? " (still failing after " + retries + (retries == 1 ? " retry)" : " retries)")
                                    : "")
                            + " (check the network, server-url and the timeouts)",
                    getCause());
        }
    }

    /** Collects the first {@code keep} bytes of a body, then cancels the rest of it. */
    private static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int keep;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        CappedBody(int keep) {
            this.keep = keep;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                int take = Math.min(buffer.remaining(), keep - bytes.size());
                if (take > 0) {
                    byte[] chunk = new byte[take];
                    buffer.get(chunk);
                    bytes.write(chunk, 0, take);
                }
            }
            if (bytes.size() >= keep) {
                subscription.cancel();
                result.complete(bytes.toByteArray());
            }
        }

        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }
    }
}
