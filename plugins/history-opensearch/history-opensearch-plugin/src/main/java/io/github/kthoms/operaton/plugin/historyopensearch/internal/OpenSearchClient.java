/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyopensearch.OpenSearchConnection;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A minimal client for the REST API of OpenSearch (and API-compatible Elasticsearch), built on
 * {@code java.net.http}: the plugin needs three calls (templates, bulk, search) and must not add
 * a second HTTP stack or a second Jackson to the engine's class path. Requests rotate over the
 * configured endpoints; an endpoint that fails is skipped by the next attempt. Thread-safe.
 */
public final class OpenSearchClient {

    private static final Logger LOG = LoggerFactory.getLogger(OpenSearchClient.class);
    private static final Set<Integer> RETRYABLE_STATUS = Set.of(408, 425, 429, 500, 502, 503, 504);
    private static final int ERROR_BODY_LIMIT = 500;

    private final List<URI> uris;
    private final ObjectMapper json;
    private final HttpClient http;
    private final java.time.Duration requestTimeout;
    private final int maxResponseBytes;
    private final String authorization;
    private final AtomicInteger next = new AtomicInteger();

    /** Creates the client; builds the TLS context when TLS settings are present. */
    public OpenSearchClient(OpenSearchConnection connection, ObjectMapper json) {
        this.uris = connection.uris();
        this.json = json;
        this.requestTimeout = connection.requestTimeout();
        this.maxResponseBytes = (int) connection.maxResponseBytes();
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(connection.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER);
        boolean tls = uris.stream().anyMatch(uri -> "https".equalsIgnoreCase(uri.getScheme()));
        if (tls) {
            builder.sslContext(TlsContexts.create(connection.tls()));
            if (connection.tls().insecureSkipVerify()) {
                LOG.warn(
                        "history-opensearch: TLS verification is DISABLED (insecureSkipVerify); do not use this in production");
            }
        }
        this.http = builder.build();
        if (connection.hasBasicAuth()) {
            this.authorization = "Basic "
                    + Base64.getEncoder()
                            .encodeToString((connection.username() + ":" + connection.password())
                                    .getBytes(StandardCharsets.UTF_8));
        } else if (connection.hasApiKey()) {
            this.authorization = "ApiKey " + connection.apiKey();
        } else {
            this.authorization = null;
        }
    }

    /**
     * Sends one request and returns the parsed JSON response.
     *
     * @param method HTTP method
     * @param path path and query, starting with {@code /}
     * @param body request body, or {@code null}
     * @param contentType content type of the body
     * @throws RestException when the request fails or the status is not 2xx
     */
    public JsonNode execute(String method, String path, String body, String contentType) {
        URI base = uris.get(Math.floorMod(next.getAndIncrement(), uris.size()));
        URI target = URI.create(base.toString().replaceAll("/+$", "") + path);
        HttpRequest.Builder request =
                HttpRequest.newBuilder(target).timeout(requestTimeout).header("Accept", "application/json");
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", contentType);
            request.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        }
        HttpResponse<byte[]> response;
        try {
            response = sendWithin(http, request.build(), CappedBody.handler(maxResponseBytes));
        } catch (IOException e) {
            throw new RestException(method + " " + describe(base, path) + " failed: " + e, -1, true, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RestException(method + " " + describe(base, path) + " interrupted", -1, false, e);
        }
        int status = response.statusCode();
        if (CappedBody.exceeds(response, maxResponseBytes)) {
            // the status line came first: an error status keeps its retryability, the oversized body is not
            // quoted; a 2xx answer is needed in full (the bulk answer lists the failed items), so it fails and
            // a retry would meet the same size
            boolean error = status / 100 != 2;
            throw new RestException(
                    method + " " + describe(base, path) + " returned HTTP " + status + " with an answer that "
                            + CappedBody.describeExcess(response, maxResponseBytes)
                            + "; raise maxResponseBytes (max-response-bytes) or lower batchSize",
                    status,
                    error && RETRYABLE_STATUS.contains(status),
                    null);
        }
        String answer = new String(response.body(), StandardCharsets.UTF_8);
        if (status / 100 != 2) {
            String text = answer;
            if (text.length() > ERROR_BODY_LIMIT) {
                text = text.substring(0, ERROR_BODY_LIMIT) + "...";
            }
            throw new RestException(
                    method + " " + describe(base, path) + " returned HTTP " + status + ": " + text,
                    status,
                    RETRYABLE_STATUS.contains(status),
                    null);
        }
        String text = answer;
        if (text.isBlank()) {
            return json.createObjectNode();
        }
        try {
            return json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new RestException(
                    method + " " + describe(base, path) + " returned unreadable JSON", status, false, e);
        }
    }

    private static String describe(URI base, String path) {
        int query = path.indexOf('?');
        return base.getScheme() + "://" + base.getHost() + (base.getPort() > 0 ? ":" + base.getPort() : "")
                + (query < 0 ? path : path.substring(0, query));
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
