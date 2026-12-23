/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import io.github.kthoms.operaton.connector.docusign.DocusignException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One HTTP exchange with a connect timeout, a request timeout, a cap on the whole exchange (body included) and a cap
 * on the body size; redirects are never followed. Failures that repeating can fix (timeout, I/O) are reported as
 * retryable {@link DocusignException}s. Not API.
 */
public final class DocusignHttp {

    /** A completed exchange: status, the {@code Retry-After} header (if any) and the bounded body. */
    public record Response(int status, String retryAfter, String contentType, byte[] body) {}

    private final HttpClient client;
    private final Duration maxCallDuration;

    public DocusignHttp(Duration connectTimeout, Duration maxCallDuration) {
        this.client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * Sends the request and reads at most {@code maxBodyBytes} of the body.
     *
     * @throws DocusignException retryable on a timeout or I/O failure; not retryable when the body is too large
     */
    public Response exchange(HttpRequest request, long maxBodyBytes) {
        AtomicReference<BoundedSubscriber> subscriber = new AtomicReference<>();
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request, info -> {
            BoundedSubscriber bounded = new BoundedSubscriber(maxBodyBytes);
            subscriber.set(bounded);
            return bounded;
        });
        try {
            HttpResponse<byte[]> response = future.get(maxCallDuration.toMillis(), TimeUnit.MILLISECONDS);
            return new Response(
                    response.statusCode(),
                    response.headers().firstValue("Retry-After").orElse(null),
                    response.headers().firstValue("Content-Type").orElse(null),
                    response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new DocusignException(
                    "docusign: the call took longer than max-call-duration (" + maxCallDuration + ")", e, true);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new DocusignException("docusign: interrupted while waiting for DocuSign", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            // cancelling the stream makes the client fail the call with an IOException of its own: the flag tells
            BoundedSubscriber bounded = subscriber.get();
            if (cause instanceof TooLargeException || (bounded != null && bounded.tooLarge)) {
                throw new DocusignException(new TooLargeException(maxBodyBytes).getMessage(), cause);
            }
            if (cause instanceof IOException) {
                throw new DocusignException(
                        "docusign: the call failed: " + cause.getClass().getSimpleName() + " " + oneLine(cause),
                        cause,
                        true);
            }
            throw new DocusignException("docusign: the call failed: " + cause, cause);
        }
    }

    /** The first line of the message, cut: a message from the network stack must not flood or forge a log line. */
    private static String oneLine(Throwable t) {
        String m = t.getMessage() == null ? "" : t.getMessage().replaceAll("\\p{Cntrl}", " ");
        return m.length() > 200 ? m.substring(0, 200) : m;
    }

    /** Parses a {@code Retry-After} header given in seconds; an HTTP date is not supported. */
    public static Optional<Duration> parseRetryAfter(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds < 0 ? Optional.empty() : Optional.of(Duration.ofSeconds(seconds));
        } catch (NumberFormatException e) {
            // an HTTP-date or garbage: ignored on purpose, the backoff decides the wait
            return Optional.empty();
        }
    }

    private static final class TooLargeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TooLargeException(long max) {
            super("docusign: the response is larger than the allowed " + max + " bytes");
        }
    }

    /** Collects the body and cancels the stream as soon as it exceeds the cap. */
    private static final class BoundedSubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final long max;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        private long total;
        private volatile boolean tooLarge;

        BoundedSubscriber(long max) {
            this.max = max;
        }

        @Override
        public CompletableFuture<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (result.isDone()) {
                return;
            }
            for (ByteBuffer buffer : buffers) {
                total += buffer.remaining();
                if (total > max) {
                    tooLarge = true;
                    subscription.cancel();
                    result.completeExceptionally(new TooLargeException(max));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                out.writeBytes(chunk);
            }
        }

        @Override
        public void onError(Throwable throwable) {
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            result.complete(out.toByteArray());
        }
    }
}
