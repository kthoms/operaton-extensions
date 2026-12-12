/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The authenticated HTTP calls of one HubSpot account: the private-app access token as bearer
 * credential, timeouts that cover the whole exchange, the bounded exponential backoff on retryable
 * answers (HTTP 429 with {@code Retry-After}, and 502, 503, 504 for operations that are safe to repeat),
 * and error messages that never contain the token or record data. Thread-safe: the {@link
 * HttpClient} is.
 */
final class HubSpotHttp {

    private static final Logger LOG = LoggerFactory.getLogger(HubSpotHttp.class);
    private static final long MAX_JSON_BYTES = 32L * 1024 * 1024;
    private static final Set<Integer> TRANSIENT_SERVER_ERRORS = Set.of(502, 503, 504);
    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1,40}");
    private static final Duration MAX_WAIT = Duration.ofSeconds(Long.MAX_VALUE);
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

    /** An HTTP answer: status, headers and the body bytes. */
    record Response(int status, HttpHeaders headers, byte[] body) {
        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /** The body parsed as a JSON object; fails loudly when it is not one. */
        Map<String, Object> json() {
            return Json.readObject(text());
        }
    }

    private final String account;
    private final HubSpotAccountConfig config;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient client;

    HubSpotHttp(String account, HubSpotAccountConfig config, Sleeper sleeper, Clock clock) {
        this.account = account;
        this.config = config;
        this.sleeper = sleeper;
        this.clock = clock;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * An authenticated call; any answer outside 2xx throws {@link HubSpotApiException}.
     *
     * @param method the HTTP method
     * @param pathAndQuery the already encoded path (starting with {@code /crm/}) and query
     * @param label what the call does, for messages and logs; must not contain record data
     * @param jsonBody the request body or {@code null}
     * @param idempotent whether repeating the call after a server error cannot duplicate an effect
     * @param deadline when the whole operation must be done ({@code max-call-duration} after it
     *     started); no attempt or wait reaches past it
     */
    Response call(
            String method, String pathAndQuery, String label, String jsonBody, boolean idempotent, Instant deadline) {
        if (!pathAndQuery.startsWith("/crm/")) {
            throw new HubSpotException(label + ": refusing a path outside /crm/");
        }
        byte[] body = jsonBody == null ? null : jsonBody.getBytes(StandardCharsets.UTF_8);
        String what = "HubSpot " + label + " (account '" + account + "')";
        int retries = 0;
        while (true) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(config.getBaseUrl() + pathAndQuery))
                    .timeout(attemptTimeout(what, deadline))
                    .header("Authorization", "Bearer " + config.getAccessToken())
                    .header("Accept", "application/json");
            if (body != null) {
                request.header("Content-Type", "application/json; charset=UTF-8");
                request.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
            } else {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            }
            Response response = exchange(request.build(), what);
            int status = response.status();
            if (status >= 200 && status <= 299) {
                return response;
            }
            HubSpotApiException failure = failure(what, response);
            boolean retryable = status == 429
                    || (TRANSIENT_SERVER_ERRORS.contains(status) && (idempotent || config.isRetryUnsafeOperations()));
            if (!retryable) {
                throw failure;
            }
            Duration requested = retryAfter(response.headers(), clock);
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (the service asks to wait " + wait + ", more than max-retry-wait "
                                + config.getMaxRetryWait() + ")");
            }
            if (retries >= config.getMaxRetries()) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (still failing after " + retries + " "
                                + (retries == 1 ? "retry" : "retries") + ")");
            }
            retries++;
            LOG.warn("{} answered HTTP {}; retry {}/{} after {}", what, status, retries, config.getMaxRetries(), wait);
            pauseWithin(wait, what, deadline);
        }
    }

    /**
     * The timeout of the next attempt: {@code request-timeout}, shortened to what is left of the
     * operation's {@code max-call-duration}; fails when nothing is left.
     */
    private Duration attemptTimeout(String what, Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.compareTo(Duration.ofMillis(1)) < 0) {
            throw new HubSpotException(what + ": the operation would take longer than max-call-duration "
                    + config.getMaxCallDuration() + " (it runs inside the engine transaction and must end before the"
                    + " job lock expires); lower maxRecords or raise max-call-duration below the job lock time");
        }
        return left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
    }

    /** Waits before a retry unless the wait would reach past the deadline, which fails the call instead. */
    private void pauseWithin(Duration wait, String what, Instant deadline) {
        if (clock.instant().plus(wait).isAfter(deadline)) {
            throw new HubSpotException(what + ": waiting " + wait + " to retry would exceed max-call-duration "
                    + config.getMaxCallDuration() + " (it runs inside the engine transaction and must end before the"
                    + " job lock expires)");
        }
        pause(wait, what);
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

    private void pause(Duration wait, String what) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HubSpotException("Interrupted while waiting to retry " + what, e);
        }
    }

    private Response exchange(HttpRequest request, String what) {
        try {
            HttpResponse<byte[]> response = sendWithin(client, request, info -> {
                long announced =
                        info.headers().firstValueAsLong("Content-Length").orElse(-1);
                // an announced size above the limit is refused below without reading the body
                return new CappedBody(announced > MAX_JSON_BYTES ? 1 : (int) (MAX_JSON_BYTES + 1));
            });
            long declared =
                    response.headers().firstValueAsLong("Content-Length").orElse(-1);
            if (declared > MAX_JSON_BYTES) {
                throw new HubSpotException(
                        what + " answers with " + declared + " bytes, more than the allowed " + MAX_JSON_BYTES);
            }
            byte[] body = response.body();
            if (body.length > MAX_JSON_BYTES) {
                throw new HubSpotException(what + " answers with more than the allowed " + MAX_JSON_BYTES + " bytes");
            }
            return new Response(response.statusCode(), response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HubSpotException("Interrupted while calling " + what, e);
        } catch (IOException e) {
            if (e instanceof HttpTimeoutException
                    && request.timeout()
                            .filter(t -> t.compareTo(config.getRequestTimeout()) < 0)
                            .isPresent()) {
                // the attempt timeout was shortened to what was left of max-call-duration
                throw new HubSpotException(
                        what + ": the operation ran into max-call-duration " + config.getMaxCallDuration()
                                + " while waiting for the answer (it runs inside the engine transaction and must end"
                                + " before the job lock expires); lower maxRecords or raise max-call-duration below"
                                + " the job lock time",
                        e);
            }
            throw new HubSpotException(
                    "Cannot call " + what + ": " + e.getClass().getSimpleName()
                            + " (check the network, base-url and the timeouts)",
                    e);
        }
    }

    /**
     * The exception for an error answer. Its message names the call, the status, the category, the
     * detail error codes and the correlation id only; HubSpot's text stays in {@link
     * HubSpotApiException#getDetail()}.
     */
    private static HubSpotApiException failure(String what, Response response) {
        String category = null;
        String correlationId = null;
        String detail = null;
        List<String> codes = new ArrayList<>();
        try {
            Map<String, Object> error = response.json();
            category = error.get("category") instanceof String text ? token(text) : null;
            correlationId = error.get("correlationId") instanceof String text ? token(text) : null;
            detail = error.get("message") instanceof String text ? text : null;
            if (error.get("errors") instanceof List<?> entries) {
                collectCodes(entries, codes);
            }
        } catch (HubSpotException notJson) {
            LOG.debug("The error answer (HTTP {}) is not a JSON object", response.status());
        }
        return apiException(what, response.status(), category, correlationId, codes, detail);
    }

    /** The exception for an error reported inside a successful or multi-status batch answer. */
    static HubSpotApiException batchFailure(String what, int status, Map<String, Object> error) {
        String category = error.get("category") instanceof String text ? token(text) : null;
        String detail = error.get("message") instanceof String text ? text : null;
        List<String> codes = new ArrayList<>();
        if (error.get("errors") instanceof List<?> entries) {
            collectCodes(entries, codes);
        }
        return apiException(what, status, category, null, codes, detail);
    }

    private static void collectCodes(List<?> entries, List<String> codes) {
        for (Object entry : entries) {
            if (entry instanceof Map<?, ?> map && map.get("code") instanceof String code && token(code) != null) {
                codes.add(code);
            }
        }
    }

    private static HubSpotApiException apiException(
            String what, int status, String category, String correlationId, List<String> codes, String detail) {
        StringBuilder message =
                new StringBuilder(what).append(" failed with HTTP ").append(status);
        message.append(" (").append(category == null ? "no category" : category);
        if (!codes.isEmpty()) {
            message.append(": ");
            for (int i = 0; i < codes.size() && i < 5; i++) {
                message.append(i > 0 ? ", " : "").append(codes.get(i));
            }
            if (codes.size() > 5) {
                message.append(", ").append(codes.size() - 5).append(" more");
            }
        }
        if (correlationId != null) {
            message.append("; correlationId ").append(correlationId);
        }
        message.append(')');
        return new HubSpotApiException(message.toString(), status, category, correlationId, codes, detail);
    }

    /** Keeps only a short machine token (letters, digits, '_' '.' '-'); anything else is not echoed. */
    static String token(String value) {
        return TOKEN.matcher(value).matches() ? value : null;
    }

    private static HubSpotApiException withMessage(HubSpotApiException original, String message) {
        HubSpotApiException copy = new HubSpotApiException(
                message,
                original.getStatus(),
                original.getCategory(),
                original.getCorrelationId(),
                original.getCodes(),
                original.getDetail());
        copy.initCause(original);
        return copy;
    }

    // --- helpers ------------------------------------------------------------------------------

    /** The wait the service asked for with {@code Retry-After}, or {@code null}. */
    static Duration retryAfter(HttpHeaders headers, Clock clock) {
        return headers.firstValue("Retry-After").map(v -> parseWait(v, clock)).orElse(null);
    }

    /**
     * {@code Retry-After} is {@code delay-seconds} (digits only) or an HTTP-date (RFC 9110 section
     * 10.2.3). A date in the past means no wait; a number too large for a {@code long} the longest
     * wait, which then exceeds {@code max-retry-wait}; anything else is ignored with a warning and the
     * backoff applies.
     */
    private static Duration parseWait(String value, Clock clock) {
        String text = value.trim();
        if (DELAY_SECONDS.matcher(text).matches()) {
            return text.length() > 18 ? MAX_WAIT : Duration.ofSeconds(Long.parseLong(text));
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

    /**
     * Sends {@code request} and waits for the complete answer, body included, for at most the
     * request's timeout. {@code HttpRequest.Builder.timeout} alone only bounds the wait for the
     * response headers, so a server that sends them and then stalls the body would block the
     * calling thread forever.
     */
    private static <T> HttpResponse<T> sendWithin(
            HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        Duration deadline = request.timeout()
                .orElseThrow(() -> new IllegalArgumentException("the request has no timeout to bound the exchange"));
        return awaitWithin(client.sendAsync(request, handler), deadline);
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}. An answer that arrived in full at the
     * moment the deadline passed is returned, never discarded: discarding it would make the caller
     * repeat a request the server has already carried out.
     */
    static <T> HttpResponse<T> awaitWithin(CompletableFuture<HttpResponse<T>> exchange, Duration deadline)
            throws IOException, InterruptedException {
        try {
            return exchange.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new HttpTimeoutException("request timed out: no complete response (headers and body) within "
                        + deadline.toMillis() + " ms");
            }
            return outcome(exchange);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static <T> HttpResponse<T> outcome(CompletableFuture<HttpResponse<T>> done)
            throws IOException, InterruptedException {
        try {
            return done.get();
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static IOException failure(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IOException("the HTTP exchange failed", cause);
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
