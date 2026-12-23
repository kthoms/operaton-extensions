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
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One HTTP exchange with a connect timeout, a deadline for the whole exchange (headers and body, set by the caller per
 * attempt) and a cap on the body size; redirects are never followed. Failures that repeating can fix (timeout, I/O) are reported as
 * retryable {@link DocusignException}s. Not API.
 */
public final class DocusignHttp {

    private static final Logger LOG = LoggerFactory.getLogger(DocusignHttp.class);

    /** A completed exchange: status, the {@code Retry-After} header (if any) and the bounded body. */
    public record Response(int status, String retryAfter, String contentType, byte[] body) {}

    private final HttpClient client;

    public DocusignHttp(Duration connectTimeout) {
        this.client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Sends the request and reads at most {@code maxBodyBytes} of the body, all within {@code deadline}.
     *
     * @param deadline the longest the whole exchange, body included, may take; positive
     * @throws DocusignException retryable on a timeout or I/O failure; not retryable when the body is too large
     */
    public Response exchange(HttpRequest request, long maxBodyBytes, Duration deadline) {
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
                    response.headers().firstValue("Retry-After").orElse(null),
                    response.headers().firstValue("Content-Type").orElse(null),
                    response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw timedOut(deadline, e);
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
            if (cause instanceof HttpTimeoutException) {
                // the request's own timeout is the same deadline and may fire first
                throw timedOut(deadline, cause);
            }
            if (cause instanceof IOException) {
                throw new DocusignException(failed(cause), cause, true);
            }
            throw new DocusignException(failed(cause), cause);
        }
    }

    private static DocusignException timedOut(Duration deadline, Throwable cause) {
        return new DocusignException(
                "docusign: the request took longer than " + deadline
                        + " (request-timeout, or what was left of max-call-duration)",
                cause,
                true);
    }

    /** The message of a failed call: the cause's type and its cleaned, cut message, never its raw {@code toString()}. */
    static String failed(Throwable cause) {
        String message = oneLine(cause);
        return "docusign: the call failed: " + cause.getClass().getSimpleName()
                + (message.isEmpty() ? "" : " " + message);
    }

    /** The first line of the message, cut: a message from the network stack must not flood or forge a log line. */
    private static String oneLine(Throwable t) {
        String m = t.getMessage() == null ? "" : t.getMessage().replaceAll("\\p{Cntrl}", " ");
        return m.length() > 200 ? m.substring(0, 200) : m;
    }

    /**
     * Parses a {@code Retry-After} header: whole seconds or an HTTP date (RFC 1123), the date measured against the
     * given clock (a date in the past is a wait of zero). A negative or unparseable value is logged at WARN (the value
     * itself is not logged) and ignored, so the caller's exponential backoff decides the wait.
     */
    public static Optional<Duration> parseRetryAfter(String value, Clock clock) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String text = value.trim();
        try {
            long seconds = Long.parseLong(text);
            if (seconds < 0) {
                LOG.warn("Ignoring a negative Retry-After value; the exponential backoff decides the wait");
                return Optional.empty();
            }
            return Optional.of(Duration.ofSeconds(seconds));
        } catch (NumberFormatException notSeconds) {
            try {
                Duration until = Duration.between(
                        ZonedDateTime.now(clock), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
                return Optional.of(until.isNegative() ? Duration.ZERO : until);
            } catch (DateTimeParseException notDate) {
                LOG.warn("Ignoring a Retry-After value that is neither seconds nor an HTTP date;"
                        + " the exponential backoff decides the wait");
                return Optional.empty();
            }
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
