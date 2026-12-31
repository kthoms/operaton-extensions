/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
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
import java.util.LinkedHashMap;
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
 * The authenticated GraphQL calls of one Shopify shop: the Admin API access token as {@code
 * X-Shopify-Access-Token}, timeouts that cover the whole exchange, the retries on a throttled answer (the
 * {@code THROTTLED} error code, waiting the time the bucket needs to restore the query's cost, or HTTP 429
 * with {@code Retry-After}) and on server errors for operations that are safe to repeat, and error
 * messages that never contain the token or record data. Thread-safe: the {@link HttpClient} is.
 */
final class ShopifyHttp {

    private static final Logger LOG = LoggerFactory.getLogger(ShopifyHttp.class);
    /** The largest answer read; a larger one fails the call. */
    static final long MAX_JSON_BYTES = 32L * 1024 * 1024;

    private static final Set<Integer> TRANSIENT_SERVER_ERRORS = Set.of(500, 502, 503, 504);
    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1,40}");
    private static final Duration MAX_WAIT = Duration.ofSeconds(Long.MAX_VALUE);
    private static final Pattern CODE = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,79}");
    private static final int MAX_DETAIL = 2000;

    /** The error codes of top-level GraphQL errors this class reacts to. */
    static final String THROTTLED = "THROTTLED";

    static final String INTERNAL_SERVER_ERROR = "INTERNAL_SERVER_ERROR";

    private final String shop;
    private final ShopifyShopConfig config;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient client;
    private final URI endpoint;

    ShopifyHttp(String shop, ShopifyShopConfig config, Sleeper sleeper, Clock clock) {
        this.shop = shop;
        this.config = config;
        this.sleeper = sleeper;
        this.clock = clock;
        this.endpoint = URI.create(config.endpoint());
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Runs one GraphQL document with its variables. A throttled answer is retried for every operation
     * (Shopify executed nothing); a server error only when {@code idempotent} or {@code
     * retry-unsafe-operations} is set.
     *
     * @param label what the call does, for messages and logs; must not contain record data
     * @param document the GraphQL document, a constant: values only travel as {@code variables}
     * @param variables the variables of the document
     * @param idempotent whether repeating the call after a server error cannot duplicate an effect
     * @param deadline when the whole operation must be done ({@code max-call-duration} after it started);
     *     no attempt or wait reaches past it
     * @return the {@code data} object of the answer
     * @throws ShopifyApiException for an error answer: HTTP status outside 2xx or top-level {@code errors}
     */
    Map<String, Object> graphql(
            String label, String document, Map<String, Object> variables, boolean idempotent, Instant deadline) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("query", document);
        request.put("variables", variables);
        byte[] body = Json.write(request).getBytes(StandardCharsets.UTF_8);
        String what = "Shopify " + label + " (shop '" + shop + "')";
        int retries = 0;
        while (true) {
            HttpRequest httpRequest = HttpRequest.newBuilder(endpoint)
                    .timeout(attemptTimeout(what, deadline))
                    .header("X-Shopify-Access-Token", config.getAccessToken())
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            Exchange exchange = exchange(httpRequest, what);
            int status = exchange.status();
            Map<String, Object> answer = parse(exchange.body());
            Duration requested;
            ShopifyApiException failure;
            if (status >= 200 && status <= 299) {
                if (answer == null) {
                    throw new ShopifyException(
                            what + ": Shopify answered HTTP " + status + " with a body that is not a JSON object");
                }
                List<String> codes = errorCodes(answer);
                if (!hasErrors(answer)) {
                    logCost(what, answer);
                    if (!(answer.get("data") instanceof Map<?, ?> data)) {
                        throw new ShopifyException(what + ": the answer has no 'data' object");
                    }
                    return Json.castMap(data);
                }
                failure = graphqlFailure(what, status, codes, answer);
                if (codes.contains(THROTTLED)) {
                    requested = throttleWait(answer);
                } else if (codes.contains(INTERNAL_SERVER_ERROR) && (idempotent || config.isRetryUnsafeOperations())) {
                    requested = null;
                } else {
                    throw failure;
                }
            } else {
                failure = httpFailure(what, status, answer);
                if (status == 429) {
                    requested = retryAfter(exchange.headers(), clock);
                    if (requested == null && answer != null) {
                        requested = throttleWait(answer);
                    }
                } else if (TRANSIENT_SERVER_ERRORS.contains(status)
                        && (idempotent || config.isRetryUnsafeOperations())) {
                    requested = null;
                } else {
                    throw failure;
                }
            }
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (Shopify needs a wait of " + wait + ", more than max-retry-wait "
                                + config.getMaxRetryWait() + ")");
            }
            if (retries >= config.getMaxRetries()) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (still failing after " + retries + " "
                                + (retries == 1 ? "retry" : "retries") + ")");
            }
            retries++;
            LOG.warn(
                    "{} answered {}; retry {}/{} after {}",
                    what,
                    failure.getErrorCode(),
                    retries,
                    config.getMaxRetries(),
                    wait);
            pauseWithin(wait, what, deadline);
        }
    }

    /**
     * The wait a throttled answer needs: the points missing for the query ({@code requestedQueryCost} minus
     * {@code throttleStatus.currentlyAvailable}) over the {@code restoreRate} per second, rounded up to the
     * millisecond; at least one second when the bucket already holds enough (Shopify's recommended backoff).
     * {@code null} when the answer has no usable {@code extensions.cost}.
     */
    static Duration throttleWait(Map<String, Object> answer) {
        if (!(answer.get("extensions") instanceof Map<?, ?> extensions)
                || !(extensions.get("cost") instanceof Map<?, ?> cost)
                || !(cost.get("throttleStatus") instanceof Map<?, ?> throttle)) {
            return null;
        }
        BigDecimal requested = decimal(cost.get("requestedQueryCost"));
        BigDecimal available = decimal(throttle.get("currentlyAvailable"));
        BigDecimal rate = decimal(throttle.get("restoreRate"));
        if (requested == null || available == null || rate == null || rate.signum() <= 0) {
            return null;
        }
        BigDecimal missing = requested.subtract(available);
        if (missing.signum() <= 0) {
            return Duration.ofSeconds(1);
        }
        BigDecimal millis = missing.multiply(BigDecimal.valueOf(1000)).divide(rate, 0, RoundingMode.CEILING);
        if (millis.compareTo(BigDecimal.valueOf(Long.MAX_VALUE / 1_000_000)) > 0) {
            return MAX_WAIT;
        }
        return Duration.ofMillis(Math.max(1000, millis.longValueExact()));
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            try {
                return new BigDecimal(number.toString());
            } catch (NumberFormatException e) {
                LOG.debug("Ignoring a non-finite cost value ({})", e.getClass().getSimpleName());
                return null;
            }
        }
        return null;
    }

    private static void logCost(String what, Map<String, Object> answer) {
        if (LOG.isDebugEnabled()
                && answer.get("extensions") instanceof Map<?, ?> extensions
                && extensions.get("cost") instanceof Map<?, ?> cost) {
            LOG.debug("{} cost {}", what, Json.write(cost));
        }
    }

    private static boolean hasErrors(Map<String, Object> answer) {
        Object errors = answer.get("errors");
        return errors != null && !(errors instanceof List<?> list && list.isEmpty());
    }

    /** The {@code extensions.code} of each top-level error that has one (short machine tokens only). */
    static List<String> errorCodes(Map<String, Object> answer) {
        List<String> codes = new ArrayList<>();
        if (answer.get("errors") instanceof List<?> errors) {
            for (Object error : errors) {
                if (error instanceof Map<?, ?> map
                        && map.get("extensions") instanceof Map<?, ?> extensions
                        && extensions.get("code") instanceof String code
                        && CODE.matcher(code).matches()) {
                    codes.add(code);
                }
            }
        }
        return codes;
    }

    /** The message texts of the answer's {@code errors}: a list of error objects or one text. */
    private static String errorMessages(Map<String, Object> answer) {
        if (answer == null) {
            return null;
        }
        Object errors = answer.get("errors");
        if (errors instanceof String text) {
            return clip(text);
        }
        if (errors instanceof Map<?, ?> map) {
            return clip(Json.write(map));
        }
        if (!(errors instanceof List<?> list)) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (Object error : list) {
            Object message = error instanceof Map<?, ?> map ? map.get("message") : error;
            if (message != null) {
                text.append(text.length() > 0 ? "; " : "").append(message);
            }
        }
        return text.length() == 0 ? null : clip(text.toString());
    }

    private static String clip(String text) {
        return text.length() > MAX_DETAIL ? text.substring(0, MAX_DETAIL) : text;
    }

    /** Top-level GraphQL errors: always technical (credentials, throttling, the query or Shopify itself). */
    private static ShopifyApiException graphqlFailure(
            String what, int status, List<String> codes, Map<String, Object> answer) {
        StringBuilder message = new StringBuilder(what)
                .append(" failed with HTTP ")
                .append(status)
                .append(" (GraphQL errors: ");
        appendCodes(message, codes, "no code");
        message.append(')');
        return new ShopifyApiException(
                message.toString(),
                status,
                codes,
                codes.isEmpty() ? "GRAPHQL_ERROR" : codes.get(0),
                errorMessages(answer),
                true);
    }

    /** An HTTP status outside 2xx: the shop, the credentials, the URL or Shopify; always technical. */
    private static ShopifyApiException httpFailure(String what, int status, Map<String, Object> answer) {
        List<String> codes = answer == null ? List.of() : errorCodes(answer);
        StringBuilder message =
                new StringBuilder(what).append(" failed with HTTP ").append(status);
        message.append(" (").append(meaning(status));
        if (!codes.isEmpty()) {
            message.append(": ");
            appendCodes(message, codes, "");
        }
        message.append(')');
        return new ShopifyApiException(
                message.toString(), status, codes, "HTTP_" + status, errorMessages(answer), true);
    }

    static void appendCodes(StringBuilder message, List<String> codes, String none) {
        if (codes.isEmpty()) {
            message.append(none);
            return;
        }
        for (int i = 0; i < codes.size() && i < 5; i++) {
            message.append(i > 0 ? ", " : "").append(codes.get(i));
        }
        if (codes.size() > 5) {
            message.append(", ").append(codes.size() - 5).append(" more");
        }
    }

    /** What Shopify documents for an HTTP status of the Admin GraphQL API. */
    private static String meaning(int status) {
        return switch (status) {
            case 400 -> "bad request";
            case 401 -> "invalid or missing access token";
            case 402 -> "the shop is frozen: payment required";
            case 403 -> "forbidden: missing access scope or the shop is blocked";
            case 404 -> "not found: check shop-domain and api-version";
            case 423 -> "the shop is locked";
            case 429 -> "throttled";
            default -> status >= 500 ? "Shopify server error" : "unexpected status";
        };
    }

    /** The body as a JSON object, or {@code null} when it is not one. */
    private static Map<String, Object> parse(byte[] body) {
        if (body.length == 0) {
            return null;
        }
        try {
            return Json.readObject(new String(body, StandardCharsets.UTF_8));
        } catch (ShopifyException notJson) {
            LOG.debug("The answer is not a JSON object: {}", notJson.getMessage());
            return null;
        }
    }

    private static ShopifyApiException withMessage(ShopifyApiException original, String message) {
        ShopifyApiException copy = new ShopifyApiException(
                message,
                original.getStatus(),
                original.getCodes(),
                original.getErrorCode(),
                original.getDetail(),
                original.isTechnical());
        copy.initCause(original);
        return copy;
    }

    /**
     * The timeout of the next attempt: {@code request-timeout}, shortened to what is left of the operation's
     * {@code max-call-duration}; fails when nothing is left.
     */
    private Duration attemptTimeout(String what, Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.compareTo(Duration.ofMillis(1)) < 0) {
            throw new ShopifyException(what + ": the operation would take longer than max-call-duration "
                    + config.getMaxCallDuration() + " (it runs inside the engine transaction and must end before the"
                    + " job lock expires); lower maxRecords or raise max-call-duration below the job lock time");
        }
        return left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
    }

    /** Waits before a retry unless the wait would reach past the deadline, which fails the call instead. */
    private void pauseWithin(Duration wait, String what, Instant deadline) {
        if (clock.instant().plus(wait).isAfter(deadline)) {
            throw new ShopifyException(what + ": waiting " + wait + " to retry would exceed max-call-duration "
                    + config.getMaxCallDuration() + " (it runs inside the engine transaction and must end before the"
                    + " job lock expires)");
        }
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ShopifyException("Interrupted while waiting to retry " + what, e);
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

    /** One HTTP answer: status, headers and the body bytes. */
    private record Exchange(int status, HttpHeaders headers, byte[] body) {}

    private Exchange exchange(HttpRequest request, String what) {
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
                throw new ShopifyException(
                        what + " answers with " + declared + " bytes, more than the allowed " + MAX_JSON_BYTES);
            }
            byte[] body = response.body();
            if (body.length > MAX_JSON_BYTES) {
                throw new ShopifyException(what + " answers with more than the allowed " + MAX_JSON_BYTES + " bytes");
            }
            return new Exchange(response.statusCode(), response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ShopifyException("Interrupted while calling " + what, e);
        } catch (IOException e) {
            if (e instanceof HttpTimeoutException
                    && request.timeout()
                            .filter(t -> t.compareTo(config.getRequestTimeout()) < 0)
                            .isPresent()) {
                // the attempt timeout was shortened to what was left of max-call-duration
                throw new ShopifyException(
                        what + ": the operation ran into max-call-duration " + config.getMaxCallDuration()
                                + " while waiting for the answer (it runs inside the engine transaction and must end"
                                + " before the job lock expires); lower maxRecords or raise max-call-duration below"
                                + " the job lock time",
                        e);
            }
            throw new ShopifyException(
                    "Cannot call " + what + ": " + e.getClass().getSimpleName()
                            + " (check the network, shop-domain, base-url and the timeouts)",
                    e);
        }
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
