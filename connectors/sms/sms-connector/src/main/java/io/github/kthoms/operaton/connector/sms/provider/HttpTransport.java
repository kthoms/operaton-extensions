/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.provider;

import io.github.kthoms.operaton.connector.sms.PhoneNumbers;
import io.github.kthoms.operaton.connector.sms.SmsProviderConfig;
import io.github.kthoms.operaton.connector.sms.SmsSendException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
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
 * The HTTP calls of one provider configuration: explicit timeouts that bound the whole exchange (body
 * included), bodies capped at 1 MiB, and error texts cleaned of secrets and phone numbers. No retry: a
 * failed send is reported to the engine, which retries the job. Thread-safe.
 *
 * <p>The bounded exchange ({@link #awaitWithin}) and the capped body follow the chat connector of this
 * repository (connectors/chat, same license), copied because extensions share no code.
 */
final class HttpTransport {

    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int MAX_QUOTED_BODY = 300;

    /** An HTTP answer: status and body text. */
    record Response(int status, String body) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }
    }

    private final String name;
    private final String provider;
    private final SmsProviderConfig config;
    private final HttpClient client;

    HttpTransport(String name, String provider, SmsProviderConfig config) {
        this.name = name;
        this.provider = provider;
        this.config = config;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    Response postForm(URI uri, Map<String, String> headers, String form) {
        return post(uri, headers, "application/x-www-form-urlencoded; charset=utf-8", form);
    }

    Response postJson(URI uri, Map<String, String> headers, String json) {
        return post(uri, headers, "application/json; charset=utf-8", json);
    }

    private Response post(URI uri, Map<String, String> headers, String contentType, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(config.getRequestTimeout())
                .header("Accept", "application/json")
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        headers.forEach(request::header);
        try {
            HttpResponse<byte[]> response = awaitWithin(
                    client.sendAsync(request.build(), info -> new CappedBody(MAX_BODY_BYTES)),
                    config.getRequestTimeout());
            return new Response(response.statusCode(), new String(response.body(), StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmsSendException("Interrupted while calling " + describe(), provider, e);
        } catch (IOException e) {
            throw new SmsSendException(
                    "Cannot call " + describe() + ": " + e.getClass().getSimpleName()
                            + (e instanceof HttpTimeoutException ? " (" + e.getMessage() + ")" : "")
                            + "; the message may or may not have been accepted",
                    provider,
                    e);
        }
    }

    /** The configuration and provider, never the URL (a gateway URL may carry a token). */
    String describe() {
        return "SMS provider '" + name + "' (" + provider + ")";
    }

    /** {@code text} cut to a readable length, cleaned of this configuration's secrets and of phone numbers. */
    String quote(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String cleaned = text.strip().replaceAll("\\s+", " ");
        for (String secret : config.secrets()) {
            cleaned = cleaned.replace(secret, "***");
        }
        cleaned = PhoneNumbers.maskAll(cleaned);
        if (cleaned.length() > MAX_QUOTED_BODY) {
            cleaned = cleaned.substring(0, MAX_QUOTED_BODY) + "...";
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
