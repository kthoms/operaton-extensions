/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.incidentnotifier;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Posts a JSON document with {@code java.net.http}. Thread-safe; a non-2xx answer is an {@link IOException}. */
final class HttpJsonPoster {

    private static final Logger LOG = LoggerFactory.getLogger(HttpJsonPoster.class);

    /** The most bytes read from a webhook answer; a non-2xx answer over it still fails the post (by its status); a 2xx answer over it is a delivery. */
    static final int MAX_ANSWER_BYTES = 64 * 1024;

    private static final int MAX_ERROR_BODY = 200;

    private final HttpClient client;
    private final Duration timeout;

    HttpJsonPoster(Duration timeout) {
        this.timeout = timeout;
        this.client = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    void post(URI uri, Map<String, String> headers, String json) throws IOException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        headers.forEach(request::header);
        HttpResponse<byte[]> response;
        try {
            response = sendWithin(client, request.build(), CappedBody.handler(MAX_ANSWER_BYTES));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while posting to " + describe(uri), e);
        }
        int status = response.statusCode();
        boolean oversized = CappedBody.exceeds(response, MAX_ANSWER_BYTES);
        if (status < 200 || status > 299) {
            if (oversized) {
                // the status line came first and decides; the oversized body is neither read further nor quoted
                throw new IOException("POST to " + describe(uri) + " returned HTTP " + status + " with an answer that "
                        + CappedBody.describeExcess(response, MAX_ANSWER_BYTES));
            }
            String body = new String(response.body(), StandardCharsets.UTF_8);
            if (body.length() > MAX_ERROR_BODY) {
                body = body.substring(0, MAX_ERROR_BODY) + "...";
            }
            throw new IOException("POST to " + describe(uri) + " returned HTTP " + status + ": " + body);
        }
        if (oversized) {
            // a 2xx answer is a delivered notification whatever its size (NotificationChannel.send throws only
            // when the delivery failed); the body is not needed
            LOG.warn(
                    "POST to {} returned HTTP {} with an answer that {}; the notification counts as delivered",
                    describe(uri),
                    status,
                    CappedBody.describeExcess(response, MAX_ANSWER_BYTES));
        }
    }

    /** Scheme, host and port only: webhook URLs carry secrets in their path or query. */
    static String describe(URI uri) {
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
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
