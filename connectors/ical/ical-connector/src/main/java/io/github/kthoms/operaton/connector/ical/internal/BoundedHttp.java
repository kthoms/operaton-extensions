/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.internal;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One HTTP exchange with a connect timeout, a deadline for the whole exchange (headers and body) and a cap on the body
 * size; redirects are never followed here. Adapted from the HTTP helper of the DocuSign connector of this repository
 * (self-contained extensions share no code). Thread-safe: the {@link HttpClient} is. Not API.
 */
public final class BoundedHttp {

    /** A completed exchange: status, the {@code Location} header (if any) and the bounded body. */
    public record Response(int status, String location, byte[] body) {}

    private final HttpClient client;

    public BoundedHttp(Duration connectTimeout) {
        this.client = HttpClient.newBuilder()
                // HTTP/1.1 only: a calendar download is one plain GET, and the h2c upgrade the client would offer on
                // plain http is answered inconsistently by some servers
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Sends the request and reads at most {@code maxBodyBytes} of the body, all within {@code deadline}.
     *
     * @param host the host, for the messages
     * @param deadline the longest the whole exchange, body included, may take from now; positive
     * @param configuredTimeout the configured request timeout, named in the message
     * @throws IcalOperationException on a timeout, an I/O failure or a body over the cap
     */
    public Response exchange(
            HttpRequest request, String host, long maxBodyBytes, Duration deadline, Duration configuredTimeout) {
        AtomicReference<BoundedSubscriber> subscriber = new AtomicReference<>();
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request, info -> {
            BoundedSubscriber bounded = new BoundedSubscriber(maxBodyBytes);
            subscriber.set(bounded);
            return bounded;
        });
        try {
            HttpResponse<byte[]> response = future.get(Math.max(1, deadline.toMillis()), TimeUnit.MILLISECONDS);
            return new Response(
                    response.statusCode(),
                    response.headers().firstValue("Location").orElse(null),
                    response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw timedOut(host, configuredTimeout, e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IcalOperationException("Interrupted while downloading the calendar from " + host, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            BoundedSubscriber bounded = subscriber.get();
            if (cause instanceof TooLargeException || (bounded != null && bounded.tooLarge)) {
                throw new IcalOperationException(
                        "The calendar from %s is larger than the limit of %d bytes (maxDocumentBytes)"
                                .formatted(host, maxBodyBytes),
                        new IcalOperationException.LibraryFailure(cause));
            }
            if (cause instanceof HttpTimeoutException) {
                throw timedOut(host, configuredTimeout, cause);
            }
            // the message of a network exception can quote the URL, which can carry a secret: type and host only
            throw new IcalOperationException(
                    "The download of the calendar from %s failed (%s)"
                            .formatted(
                                    host,
                                    cause == null ? "unknown" : cause.getClass().getSimpleName()),
                    cause == null ? null : new IcalOperationException.LibraryFailure(cause));
        }
    }

    private static IcalOperationException timedOut(String host, Duration deadline, Throwable cause) {
        return new IcalOperationException(
                "The download of the calendar from %s took longer than %s (requestTimeout)".formatted(host, deadline),
                new IcalOperationException.LibraryFailure(cause));
    }

    private static final class TooLargeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TooLargeException() {
            super("too large", null, false, false);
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
                    result.completeExceptionally(new TooLargeException());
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
