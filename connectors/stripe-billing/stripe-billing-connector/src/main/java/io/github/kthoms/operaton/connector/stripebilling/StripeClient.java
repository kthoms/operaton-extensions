/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling;

import io.github.kthoms.operaton.connector.stripebilling.internal.CallBudget;
import io.github.kthoms.operaton.connector.stripebilling.internal.Codes;
import io.github.kthoms.operaton.connector.stripebilling.internal.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Calls the Stripe REST API for one account: form-encoded requests, the API key as bearer token, the
 * configured timeouts and the bounded retry of throttled, conflicting and failed attempts.
 *
 * <p>Retrying a {@code GET} is safe (it reads), and every {@code POST} carries an {@code Idempotency-Key}, so
 * Stripe answers a repeated request from the first one's result instead of executing it again
 * (https://docs.stripe.com/api/idempotent_requests). A {@code DELETE} has no key (Stripe ignores one), so a repeat
 * after a lost answer meets a resource that is already deleted and is answered 404 or 400: the caller must not
 * take that for a failure of the first attempt ({@code StripeAction} reads the subscription to tell a cancel-now
 * that already happened from a real failure). What is retried: HTTP 429, 409, 500, 502, 503, 504
 * and I/O failures, unless Stripe says otherwise in {@code Stripe-Should-Retry}. The wait is the service's
 * {@code Retry-After}, else {@code retry-delay} doubled per retry; a wait above {@code max-retry-wait} ends the
 * retries. Redirects are never followed.
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state.
 */
public final class StripeClient {

    private static final Logger LOG = LoggerFactory.getLogger(StripeClient.class);
    private static final String USER_AGENT = "operaton-extensions-stripe-billing-connector";

    private final String account;
    private final StripeAccountConfig config;
    private final URI baseUri;
    private final String authorization;
    private final HttpClient http;
    private final Sleeper sleeper;

    StripeClient(String account, StripeAccountConfig config, Sleeper sleeper) {
        this.account = account;
        this.config = config;
        this.baseUri = config.baseUri("Stripe account '" + account + "': ");
        this.authorization = "Bearer " + config.getApiKey();
        this.sleeper = sleeper;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout())
                .build();
    }

    /** The configured name of the account. */
    public String account() {
        return account;
    }

    /** The configuration of the account; its API key must not be logged. */
    public StripeAccountConfig config() {
        return config;
    }

    /**
     * Sends one request.
     *
     * @param operation names the operation in messages, for example {@code stripe-billing-subscription-create}
     * @param method {@code GET}, {@code POST} or {@code DELETE}
     * @param path the API path, for example {@code /v1/subscriptions/sub_123}
     * @param form the request parameters as name and value, already flattened; the query of a {@code GET}, the
     *     body of a {@code POST}, the query of a {@code DELETE}
     * @param idempotencyKey sent as {@code Idempotency-Key}; required for {@code POST}, ignored for {@code GET} and
     *     {@code DELETE} (Stripe ignores a key on those methods, so none is sent)
     * @throws StripeApiException when Stripe answers with a failure status
     * @throws StripeException when no usable answer arrives
     */
    public StripeReply call(
            String operation, String method, String path, List<Map.Entry<String, String>> form, String idempotencyKey) {
        return call(operation, method, path, form, idempotencyKey, newBudget());
    }

    /** Not API: starts the {@code max-call-duration} of one connector call, to share between its requests. */
    public CallBudget newBudget() {
        return new CallBudget(config.getMaxCallDuration());
    }

    /**
     * Not API (the budget type is internal; public only for {@code internal.StripeAction}). Sends one request of a
     * connector call that may send several: the retries of this request count against
     * {@code budget}, which the other requests of the call share.
     *
     * @param budget the {@code max-call-duration} of the whole connector call, from {@link #newBudget()}
     * @see #call(String, String, String, List, String)
     */
    public StripeReply call(
            String operation,
            String method,
            String path,
            List<Map.Entry<String, String>> form,
            String idempotencyKey,
            CallBudget budget) {
        boolean post = method.equals("POST");
        if (!post && !method.equals("GET") && !method.equals("DELETE")) {
            throw new IllegalArgumentException("unsupported HTTP method " + method);
        }
        if (post && (idempotencyKey == null || idempotencyKey.isBlank())) {
            throw new StripeException(operation + ": a POST needs an idempotency key");
        }
        String encoded = encode(form);
        String target = baseUri + path + (!post && !encoded.isEmpty() ? "?" + encoded : "");
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(target))
                .timeout(config.getRequestTimeout())
                .header("Authorization", authorization)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json");
        if (config.getApiVersion() != null && !config.getApiVersion().isBlank()) {
            builder.header("Stripe-Version", config.getApiVersion());
        }
        if (config.getStripeAccount() != null && !config.getStripeAccount().isBlank()) {
            builder.header("Stripe-Account", config.getStripeAccount());
        }
        if (post) {
            builder.header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Idempotency-Key", idempotencyKey)
                    .POST(HttpRequest.BodyPublishers.ofString(encoded, StandardCharsets.UTF_8));
        } else if (method.equals("DELETE")) {
            builder.DELETE();
        } else {
            builder.GET();
        }
        return send(operation, builder.build(), idempotencyKey, budget);
    }

    private StripeReply send(String operation, HttpRequest request, String idempotencyKey, CallBudget budget) {
        String description = operation + " on Stripe account '" + account + "'";
        int retries = 0;
        while (true) {
            Raw raw = null;
            StripeException failure = null;
            try {
                raw = attempt(description, request);
            } catch (TransportException e) {
                failure = new StripeException(
                        "Cannot call Stripe for " + description + ": "
                                + e.getCause().getClass().getSimpleName()
                                + " (check the base-url, the network and the timeouts)",
                        e.getCause());
            }
            if (raw != null && raw.successful()) {
                return reply(description, raw);
            }
            Duration requested = raw == null ? null : retryAfter(raw.headers());
            if (raw != null && !retryable(raw)) {
                throw apiFailure(description, raw, idempotencyKey);
            }
            Duration wait =
                    requested != null ? requested : config.getRetryDelay().multipliedBy(1L << Math.min(retries, 20));
            Duration elapsed = budget.elapsed();
            // max-call-duration: the next attempt must be able to finish inside it, whatever it takes
            boolean overBudget =
                    elapsed.plus(wait).plus(config.getRequestTimeout()).compareTo(budget.max()) > 0;
            if (retries >= config.getMaxRetries() || wait.compareTo(config.getMaxRetryWait()) > 0 || overBudget) {
                if (overBudget && retries < config.getMaxRetries() && wait.compareTo(config.getMaxRetryWait()) <= 0) {
                    LOG.warn(
                            "Stripe answered {} for {}; not retrying: another attempt after {} could pass"
                                    + " max-call-duration {}",
                            raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                            description,
                            wait,
                            config.getMaxCallDuration());
                }
                if (raw != null) {
                    throw apiFailure(description, raw, idempotencyKey);
                }
                throw failure;
            }
            retries++;
            LOG.warn(
                    "Stripe answered {} for {}; retry {}/{} after {}",
                    raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                    description,
                    retries,
                    config.getMaxRetries(),
                    wait);
            try {
                budget.sleep(sleeper, wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StripeException("Interrupted while waiting to retry " + description, e);
            }
        }
    }

    private static boolean retryable(Raw raw) {
        String should = raw.headers().firstValue("Stripe-Should-Retry").orElse("");
        if (should.equalsIgnoreCase("false")) {
            return false;
        }
        if (should.equalsIgnoreCase("true")) {
            return true;
        }
        int status = raw.status();
        return status == 429 || status == 409 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    private StripeReply reply(String description, Raw raw) {
        String json = new String(raw.body(), StandardCharsets.UTF_8);
        Map<String, Object> body;
        try {
            body = Json.readObject(json);
        } catch (StripeException e) {
            throw new StripeException(
                    "Stripe answered HTTP " + raw.status() + " for " + description + " with a body that is no JSON"
                            + " object (" + e.getMessage() + "); request " + requestId(raw.headers()),
                    e);
        }
        return new StripeReply(
                raw.status(),
                body,
                json,
                requestId(raw.headers()),
                raw.headers()
                        .firstValue("Idempotent-Replayed")
                        .map("true"::equalsIgnoreCase)
                        .orElse(false));
    }

    private StripeApiException apiFailure(String description, Raw raw, String idempotencyKey) {
        String type = null;
        String code = null;
        String declineCode = null;
        String param = null;
        try {
            Object parsed = Json.read(new String(raw.body(), StandardCharsets.UTF_8));
            if (parsed instanceof Map<?, ?> map && map.get("error") instanceof Map<?, ?> error) {
                type = Codes.identifier(text(error.get("type")));
                code = Codes.identifier(text(error.get("code")));
                declineCode = Codes.identifier(text(error.get("decline_code")));
                param = Codes.identifier(text(error.get("param")));
            }
        } catch (StripeException notJson) {
            LOG.debug("The failure answer of {} is no JSON: {}", description, notJson.getMessage());
        }
        String requestId = requestId(raw.headers());
        StringBuilder message = new StringBuilder("Stripe rejected ")
                .append(description)
                .append(": HTTP ")
                .append(raw.status());
        append(message, "type", type);
        append(message, "code", code);
        append(message, "decline_code", declineCode);
        append(message, "param", param);
        append(message, "request", requestId);
        append(message, "idempotency key", idempotencyKey);
        return new StripeApiException(
                message.toString(), raw.status(), type, code, declineCode, param, requestId, retryAfter(raw.headers()));
    }

    private static void append(StringBuilder message, String name, String value) {
        if (value != null) {
            message.append(", ").append(name).append(' ').append(value);
        }
    }

    private static String text(Object value) {
        return value instanceof CharSequence chars ? chars.toString() : null;
    }

    private static String requestId(HttpHeaders headers) {
        return Codes.identifier(headers.firstValue("Request-Id").orElse(null));
    }

    /** The wait the service asked for in {@code Retry-After} (seconds or an HTTP date), or {@code null}. */
    static Duration retryAfter(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("Retry-After");
        if (value.isEmpty()) {
            return null;
        }
        String text = value.get().trim();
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

    static String encode(List<Map.Entry<String, String>> form) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : form) {
            if (out.length() > 0) {
                out.append('&');
            }
            out.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    /** An HTTP answer with the body read completely (never above the cap). */
    private record Raw(int status, HttpHeaders headers, byte[] body) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }
    }

    private Raw attempt(String description, HttpRequest request) throws TransportException {
        long max = config.getMaxResponseBytes();
        try {
            HttpResponse<byte[]> response = awaitWithin(
                    http.sendAsync(request, info -> new CappedBody((int) max + 1)), config.getRequestTimeout());
            byte[] body = response.body();
            if (body.length > max) {
                throw new StripeException(
                        "The response of " + description + " is larger than the allowed " + max + " bytes");
            }
            return new Raw(response.statusCode(), response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StripeException("Interrupted while calling " + description, e);
        } catch (IOException e) {
            throw new TransportException(e);
        }
    }

    /** An I/O failure of one attempt, retried. */
    private static final class TransportException extends Exception {
        private static final long serialVersionUID = 1L;

        TransportException(IOException cause) {
            super(cause);
        }
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}, the whole answer, body included:
     * {@code HttpRequest.Builder.timeout} alone only bounds the wait for the response headers, so a server that
     * sends them and then stalls the body would block the calling thread forever. The deadline and the completion
     * of the exchange exclude each other: {@link CompletableFuture#cancel} succeeds only on a future that is not
     * complete yet, so an answer that arrived in full at the very moment the deadline passed is returned, never
     * discarded (discarding it would repeat a request that Stripe already carried out).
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
            try {
                return exchange.get();
            } catch (ExecutionException lost) {
                throw failure(lost);
            }
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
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
