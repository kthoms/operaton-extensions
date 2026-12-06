/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import io.cloudevents.CloudEvent;
import io.cloudevents.http.HttpMessageFactory;
import io.cloudevents.jackson.JsonFormat;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends CloudEvents to one {@link CloudEventTarget} as defined by the CloudEvents 1.0 HTTP protocol binding (the
 * CloudEvents Java SDK writes the headers and the body): a {@code POST} in binary or structured content mode. A 2xx
 * answer is success. I/O errors (including timeouts) and the statuses 408, 425, 429, 500, 502, 503 and 504 are retried
 * with exponential back-off up to the target's {@code maxAttempts}; any other status, and an exhausted retry budget,
 * fail with a {@link CloudEventDeliveryException}. Redirects are not followed (they would carry the credentials to
 * another host). The thread that calls {@link #send} sleeps between attempts. Delivery is at-least-once: a retried
 * request whose first attempt reached the receiver is a duplicate with the same event id, which receivers deduplicate.
 * Thread-safe.
 */
public final class CloudEventSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(CloudEventSender.class);
    private static final Set<Integer> RETRYABLE_STATUS = Set.of(408, 425, 429, 500, 502, 503, 504);

    private final CloudEventTarget target;
    private final HttpClient client;
    private final ExecutorService httpExecutor;

    /** Creates a sender with its own HTTP client. */
    public CloudEventSender(CloudEventTarget target) {
        this.target = Objects.requireNonNull(target, "target");
        // Java 17's HttpClient cannot be closed; the one thing that can is the executor it runs on, so own it
        AtomicInteger threads = new AtomicInteger();
        this.httpExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "cloudevents-http-" + target.name() + "-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.client = HttpClient.newBuilder()
                .executor(httpExecutor)
                .connectTimeout(target.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .proxy(ProxySelector.getDefault())
                .build();
    }

    /**
     * Releases the threads of this sender's HTTP client (Java 17 offers no close on the client itself; its selector
     * thread ends once the idle client is unreachable). Sends after this fail. Idempotent.
     */
    @Override
    public void close() {
        httpExecutor.shutdown();
    }

    /** The target. */
    public CloudEventTarget target() {
        return target;
    }

    /**
     * Sends an event.
     *
     * @param event the event
     * @param mode how to encode it
     * @return the HTTP status of the successful answer
     * @throws CloudEventDeliveryException when the event was not delivered
     */
    public int send(CloudEvent event, EncodingMode mode) {
        Map<String, String> headers = new LinkedHashMap<>();
        AtomicReference<byte[]> body = new AtomicReference<>();
        var writer = HttpMessageFactory.createWriter(headers::put, body::set);
        if (mode == EncodingMode.STRUCTURED) {
            writer.writeStructured(event, JsonFormat.CONTENT_TYPE);
        } else {
            writer.writeBinary(event);
        }
        headers.putAll(target.headers());
        if (target.bearerToken() != null) {
            headers.put("Authorization", "Bearer " + target.bearerToken());
        }
        // the SDK reports an event without data as no body at all
        byte[] payload = body.get() == null ? new byte[0] : body.get();

        Duration backoff = target.initialBackoff();
        Throwable lastFailure = null;
        int lastStatus = 0;
        for (int attempt = 1; attempt <= target.maxAttempts(); attempt++) {
            HttpRequest.Builder request = HttpRequest.newBuilder(target.uri())
                    .timeout(target.requestTimeout())
                    .POST(
                            payload.length == 0
                                    ? HttpRequest.BodyPublishers.noBody()
                                    : HttpRequest.BodyPublishers.ofByteArray(payload));
            headers.forEach(request::header);
            try {
                HttpResponse<Void> response =
                        sendWithin(client, request.build(), HttpResponse.BodyHandlers.discarding());
                lastStatus = response.statusCode();
                if (lastStatus >= 200 && lastStatus < 300) {
                    LOG.debug(
                            "CloudEvent {} delivered to target '{}' ({}, attempt {})",
                            event.getId(),
                            target.name(),
                            lastStatus,
                            attempt);
                    return lastStatus;
                }
                lastFailure = null;
                if (!RETRYABLE_STATUS.contains(lastStatus)) {
                    throw new CloudEventDeliveryException(
                            "target '%s' refused CloudEvent %s with HTTP %d"
                                    .formatted(target.name(), event.getId(), lastStatus),
                            target.name(),
                            attempt,
                            lastStatus,
                            null);
                }
                LOG.warn(
                        "Target '{}' answered HTTP {} to CloudEvent {} (attempt {} of {})",
                        target.name(),
                        lastStatus,
                        event.getId(),
                        attempt,
                        target.maxAttempts());
            } catch (IOException e) {
                lastFailure = e;
                lastStatus = 0;
                LOG.warn(
                        "Target '{}' not reachable for CloudEvent {} (attempt {} of {}): {}",
                        target.name(),
                        event.getId(),
                        attempt,
                        target.maxAttempts(),
                        e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CloudEventDeliveryException(
                        "interrupted while sending CloudEvent %s to target '%s'"
                                .formatted(event.getId(), target.name()),
                        target.name(),
                        attempt,
                        0,
                        e);
            }
            if (attempt < target.maxAttempts()) {
                pause(backoff, event);
                backoff = nextBackoff(backoff);
            }
        }
        String how = lastStatus == 0 ? "no answer" : "HTTP " + lastStatus;
        throw new CloudEventDeliveryException(
                "CloudEvent %s was not delivered to target '%s' after %d attempts (last: %s)"
                        .formatted(event.getId(), target.name(), target.maxAttempts(), how),
                target.name(),
                target.maxAttempts(),
                lastStatus,
                lastFailure);
    }

    private Duration nextBackoff(Duration current) {
        long next = (long) (current.toMillis() * target.backoffMultiplier());
        return Duration.ofMillis(Math.min(Math.max(next, 1), target.maxBackoff().toMillis()));
    }

    private void pause(Duration backoff, CloudEvent event) {
        try {
            Thread.sleep(Math.min(backoff.toMillis(), target.maxBackoff().toMillis()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CloudEventDeliveryException(
                    "interrupted while waiting to resend CloudEvent %s to target '%s'"
                            .formatted(event.getId(), target.name()),
                    target.name(),
                    0,
                    0,
                    e);
        }
    }

    /**
     * Sends {@code request} and waits for the complete answer, body included, for at most the request's
     * timeout. {@code HttpRequest.Builder.timeout} alone only bounds the wait for the response headers, so a
     * server that sends them and then stalls the body would block the calling thread forever.
     *
     * @throws HttpTimeoutException when the whole answer does not arrive in time; the exchange is
     *     cancelled, which closes its connection
     */
    private static <T> HttpResponse<T> sendWithin(
            HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        Duration deadline = request.timeout()
                .orElseThrow(() -> new IllegalArgumentException("the request has no timeout to bound the exchange"));
        return awaitWithin(client.sendAsync(request, handler), deadline);
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}. The deadline and the completion of the exchange
     * exclude each other: {@link CompletableFuture#cancel} succeeds only on a future that is not complete yet,
     * so an answer that arrived in full at the very moment the deadline passed is returned, never discarded
     * (discarding it would make the caller repeat a request the server has already carried out).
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
            // lost the race: the exchange completed (or failed) before it could be cancelled, take its outcome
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
        // like HttpClient.send: anything else (a failing body handler, say) is an I/O failure to the caller
        return new IOException("the HTTP exchange failed", cause);
    }
}
