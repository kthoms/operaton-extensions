/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.provider;

import io.github.kthoms.operaton.connector.pushnotifications.CallBudget;
import io.github.kthoms.operaton.connector.pushnotifications.PushProviderConfig;
import io.github.kthoms.operaton.connector.pushnotifications.PushSendException;
import io.github.kthoms.operaton.connector.pushnotifications.Sleeper;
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
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The HTTP calls of one provider configuration: every exchange is bounded by the request timeout and the rest of the
 * call's budget (body included), answers are capped at {@value #MAX_BODY_BYTES} bytes (a larger answer fails the call),
 * a rate limit or server error is retried within {@code max-attempts} when the provider's {@code Retry-After} fits
 * {@code max-retry-wait} and the budget, and error texts are cleaned of secrets. Redirects are never followed.
 * Thread-safe.
 */
final class Http {

    static final int MAX_BODY_BYTES = 256 * 1024;
    private static final int MAX_QUOTED = 300;
    private static final long MAX_RETRY_AFTER_SECONDS = 86_400;

    /** An HTTP answer. */
    record Response(int status, String body, HttpHeaders headers, HttpClient.Version version) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }

        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    /** An answer over {@link #MAX_BODY_BYTES}. */
    private static final class BodyTooLarge extends IOException {
        private static final long serialVersionUID = 1L;

        BodyTooLarge() {
            super("the answer is larger than " + MAX_BODY_BYTES + " bytes");
        }
    }

    private final String provider;
    private final String name;
    private final PushProviderConfig config;
    private final Sleeper sleeper;
    private final HttpClient client;

    Http(String name, String provider, PushProviderConfig config, Sleeper sleeper, HttpClient.Version version) {
        this.name = name;
        this.provider = provider;
        this.config = config;
        this.sleeper = sleeper;
        this.client = HttpClient.newBuilder()
                .version(version)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** The configuration and provider, never the URL. */
    String describe() {
        return "push provider '" + name + "' (" + provider + ")";
    }

    /**
     * Posts and returns the first answer that is not a rate limit or a server error; those are retried as described
     * on the class.
     */
    Response postWithRetry(URI uri, Map<String, String> headers, String contentType, String body, CallBudget budget) {
        for (int attempt = 1; ; attempt++) {
            Response response = post(uri, headers, contentType, body, budget);
            if (!isTransient(response.status())) {
                return response;
            }
            Duration wait = waitBeforeRetry(response, attempt, budget);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new PushSendException("Interrupted while waiting to retry " + describe(), provider, true, e);
            }
        }
    }

    private Response post(URI uri, Map<String, String> headers, String contentType, String body, CallBudget budget) {
        Duration deadline = budget.remaining();
        if (deadline.isZero()) {
            throw new PushSendException(
                    "The call to " + describe() + " exceeded max-call-duration of "
                            + config.getMaxCallDuration().toSeconds() + " s",
                    provider,
                    -1,
                    true);
        }
        if (deadline.compareTo(config.getRequestTimeout()) > 0) {
            deadline = config.getRequestTimeout();
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(deadline)
                .header("Accept", "application/json")
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        headers.forEach(request::header);
        try {
            HttpResponse<byte[]> response =
                    awaitWithin(client.sendAsync(request.build(), info -> new CappedBody(MAX_BODY_BYTES)), deadline);
            return new Response(
                    response.statusCode(),
                    new String(response.body(), StandardCharsets.UTF_8),
                    response.headers(),
                    response.version());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PushSendException("Interrupted while calling " + describe(), provider, true, e);
        } catch (BodyTooLarge e) {
            throw new PushSendException(
                    "The answer of " + describe() + " is larger than " + MAX_BODY_BYTES + " bytes", provider, false, e);
        } catch (IOException e) {
            throw new PushSendException(
                    "Cannot call " + describe() + ": " + e.getClass().getSimpleName()
                            + (e instanceof HttpTimeoutException ? " (" + e.getMessage() + ")" : "")
                            + "; the notification may or may not have been accepted",
                    provider,
                    true,
                    e);
        }
    }

    static boolean isTransient(int status) {
        return status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    private Duration waitBeforeRetry(Response response, int attempt, CallBudget budget) {
        String what = "HTTP " + response.status() + " from " + describe();
        if (attempt >= config.getMaxAttempts()) {
            throw new PushSendException(
                    what + " after " + attempt + " attempt(s) (max-attempts)", provider, response.status(), true);
        }
        Long retryAfter = retryAfterSeconds(response.header("retry-after"));
        Duration wait;
        if (retryAfter != null) {
            wait = Duration.ofSeconds(Math.min(retryAfter, MAX_RETRY_AFTER_SECONDS));
        } else {
            wait = Duration.ofSeconds(1L << Math.min(attempt - 1, 20));
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                wait = config.getMaxRetryWait();
            }
        }
        if (wait.compareTo(config.getMaxRetryWait()) > 0) {
            throw new PushSendException(
                    what + " asks to retry after " + wait.toSeconds() + " s, more than max-retry-wait of "
                            + config.getMaxRetryWait().toSeconds() + " s; the job retry takes over",
                    provider,
                    response.status(),
                    true);
        }
        if (wait.compareTo(budget.remaining()) >= 0) {
            throw new PushSendException(
                    what + ": waiting " + wait.toSeconds() + " s would exceed max-call-duration of "
                            + config.getMaxCallDuration().toSeconds() + " s",
                    provider,
                    response.status(),
                    true);
        }
        return wait;
    }

    /** {@code Retry-After} in seconds; an HTTP date or any other form counts as absent. */
    private static Long retryAfterSeconds(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String value = header.trim();
        if (value.length() > 12 || !value.chars().allMatch(Character::isDigit)) {
            return null;
        }
        return Long.parseLong(value);
    }

    /** {@code text} cut to a readable length, cleaned of this configuration's secrets. */
    String quote(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        // secrets first: a PEM key holds line breaks, which the whitespace collapse would turn into spaces
        String cleaned = text;
        for (String secret : config.secrets()) {
            cleaned = cleaned.replace(secret, "***");
        }
        cleaned = cleaned.strip().replaceAll("\\s+", " ");
        if (cleaned.length() > MAX_QUOTED) {
            cleaned = cleaned.substring(0, MAX_QUOTED) + "...";
        }
        return cleaned;
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}, body included. An answer that completed at the
     * moment the deadline passed is returned rather than discarded.
     */
    static <T> HttpResponse<T> awaitWithin(CompletableFuture<HttpResponse<T>> exchange, Duration deadline)
            throws IOException, InterruptedException {
        try {
            return exchange.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new HttpTimeoutException(
                        "no complete response (headers and body) within " + deadline.toMillis() + " ms");
            }
            try {
                return exchange.get();
            } catch (ExecutionException failed) {
                throw failure(failed);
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

    /** Collects a body of at most {@code limit} bytes; a larger one fails the exchange. */
    private static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        CappedBody(int limit) {
            this.limit = limit;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (bytes.size() + buffer.remaining() > limit) {
                    subscription.cancel();
                    result.completeExceptionally(new BodyTooLarge());
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.write(chunk, 0, chunk.length);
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
