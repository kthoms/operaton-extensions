/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.identityscim.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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
import java.util.stream.Collectors;
import org.operaton.bpm.engine.impl.identity.IdentityProviderException;

/** Posts a form to an OAuth 2.0 token endpoint. Used for client credentials and for the password check. */
final class TokenEndpoint {

    /**
     * The answer of a token endpoint.
     *
     * @param status the HTTP status
     * @param body the parsed JSON body, or {@code null} when the body was empty, not JSON or over the cap
     * @param oversized {@code true} when the answer was over {@link #MAX_BODY_BYTES} and not read; only a
     *     non-2xx answer is returned so, the status alone classifies it
     */
    record Response(int status, JsonNode body, boolean oversized) {

        /**
         * Returns a text field of the body.
         *
         * @param field the field name
         * @return the text, or {@code null} when absent
         */
        String text(String field) {
            if (body == null || !body.hasNonNull(field)) {
                return null;
            }
            return body.get(field).asText();
        }
    }

    /** The most bytes read from a token endpoint answer; an answer over it fails the call. */
    static final int MAX_BODY_BYTES = 64 * 1024;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private TokenEndpoint() {}

    /**
     * Posts the form.
     *
     * @param http the HTTP client
     * @param url the token endpoint
     * @param form the form fields; {@code null} values are left out
     * @param timeout the request timeout
     * @return status and parsed body
     */
    static Response post(HttpClient http, String url, Map<String, String> form, Duration timeout) {
        String body = form.entrySet().stream()
                .filter(e -> e.getValue() != null)
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<byte[]> response;
        try {
            response = sendWithin(http, request, CappedBody.handler(MAX_BODY_BYTES));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdentityProviderException("Interrupted while calling the token endpoint " + url, e);
        } catch (IOException e) {
            throw new IdentityProviderException("The token endpoint " + url + " could not be reached: " + e, e);
        }
        if (CappedBody.exceeds(response, MAX_BODY_BYTES)) {
            if (response.statusCode() < 200 || response.statusCode() > 299) {
                // the status line came first and decides: callers classify by it, the oversized body is not read
                return new Response(response.statusCode(), null, true);
            }
            throw new IdentityProviderException("The answer of the token endpoint " + url + " "
                    + CappedBody.describeExcess(response, MAX_BODY_BYTES) + " (HTTP " + response.statusCode() + ")");
        }
        JsonNode json = null;
        byte[] bytes = response.body();
        if (bytes != null && bytes.length > 0) {
            try {
                json = MAPPER.readTree(bytes);
            } catch (JsonProcessingException e) {
                if (response.statusCode() == 200) {
                    throw new IdentityProviderException(
                            "The token endpoint " + url + " answered 200 with a body that is not JSON", e);
                }
            } catch (IOException e) {
                throw new IdentityProviderException("Reading the answer of the token endpoint " + url + " failed", e);
            }
        }
        return new Response(response.statusCode(), json, false);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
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
