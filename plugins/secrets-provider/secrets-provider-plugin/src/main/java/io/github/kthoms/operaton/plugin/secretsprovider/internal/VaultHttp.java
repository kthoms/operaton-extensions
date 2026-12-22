/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends one request to the Vault HTTP API with a deadline that covers the whole answer (headers and body), reads
 * at most {@value #MAX_RESPONSE_BYTES} bytes of it, and parses it as JSON with a nesting limit of
 * {@value #MAX_DEPTH}. No redirects are followed and nothing is retried: a failure is thrown and the engine's job
 * retry takes over. Request and answer bodies are never logged or put into messages (they hold tokens and
 * secret values); only Vault's {@code errors} texts are.
 *
 * <p>Thread-safe: the JDK {@link HttpClient} is.
 */
final class VaultHttp {

    /** The largest answer that is read. */
    static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    /** The deepest JSON nesting that is parsed. */
    static final int MAX_DEPTH = 64;

    private static final int MAX_ERROR_TEXT = 300;

    private final URI address;
    private final Duration requestTimeout;
    private final HttpClient client;
    private final ObjectMapper mapper = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_DEPTH)
                            .build())
                    .build())
            .build();

    /** One answer: the HTTP status and the parsed body ({@code null} when the body is empty). */
    record Answer(int status, JsonNode body) {

        /**
         * Vault's {@code errors} texts, joined and shortened, for an exception message.
         *
         * @return {@code ": <errors>"}, or an empty string when the answer has none
         */
        String errors() {
            if (body == null
                    || !body.path("errors").isArray()
                    || body.path("errors").isEmpty()) {
                return "";
            }
            StringBuilder text = new StringBuilder();
            for (JsonNode error : body.path("errors")) {
                if (!text.isEmpty()) {
                    text.append("; ");
                }
                text.append(error.asText().strip());
            }
            String joined = text.toString().replaceAll("\\s+", " ");
            return ": " + (joined.length() > MAX_ERROR_TEXT ? joined.substring(0, MAX_ERROR_TEXT) + "..." : joined);
        }
    }

    VaultHttp(URI address, Duration requestTimeout) {
        this.address = address;
        this.requestTimeout = requestTimeout;
        this.client = HttpClient.newBuilder()
                .connectTimeout(requestTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Sends a GET.
     *
     * @param path the API path relative to the address, starting with {@code v1/}
     * @param token the Vault token for {@code X-Vault-Token}
     * @param what the operation, for messages ("reading 'secret/crm'")
     * @return the answer
     */
    Answer get(String path, String token, String what) {
        HttpRequest request = request(path).header("X-Vault-Token", token).GET().build();
        return send(request, what);
    }

    /**
     * Sends a POST with a JSON body.
     *
     * @param path the API path relative to the address, starting with {@code v1/}
     * @param body the fields of the JSON object
     * @param what the operation, for messages
     * @return the answer
     */
    Answer post(String path, Map<String, String> body, String what) {
        byte[] json;
        try {
            json = mapper.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            throw new SecretsProviderException("Vault: cannot build the request body for " + what, e);
        }
        HttpRequest request = request(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json))
                .build();
        return send(request, what);
    }

    private HttpRequest.Builder request(String path) {
        // a relative path keeps the address's own path (a Vault behind a path prefix: https://host/vault/v1/...)
        // no HttpRequest.timeout: it ends at the headers; awaitWithin bounds the whole answer
        return HttpRequest.newBuilder(address.resolve(path))
                .header("Accept", "application/json")
                .header("X-Vault-Request", "true");
    }

    private Answer send(HttpRequest request, String what) {
        HttpResponse<byte[]> response =
                awaitWithin(client.sendAsync(request, CappedBody.handler(MAX_RESPONSE_BYTES)), what);
        if (CappedBody.exceeds(response, MAX_RESPONSE_BYTES)) {
            throw new SecretsProviderException("Vault: the answer to " + what + " (HTTP " + response.statusCode() + ") "
                    + CappedBody.describeExcess(response, MAX_RESPONSE_BYTES));
        }
        byte[] bytes = response.body();
        if (bytes.length == 0) {
            return new Answer(response.statusCode(), null);
        }
        try {
            return new Answer(response.statusCode(), mapper.readTree(bytes));
        } catch (IOException e) {
            // the parser's message may quote the body, which can hold a secret: keep only the exception type
            throw new SecretsProviderException("Vault: the answer to " + what + " (HTTP " + response.statusCode()
                    + ") is not valid JSON or nested deeper than " + MAX_DEPTH + " levels ("
                    + e.getClass().getSimpleName() + ")");
        }
    }

    private HttpResponse<byte[]> awaitWithin(CompletableFuture<HttpResponse<byte[]>> exchange, String what) {
        try {
            return exchange.get(requestTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new SecretsProviderException("Vault: no complete answer to " + what + " within "
                        + requestTimeout.toMillis() + " ms (vaultRequestTimeout)");
            }
            // the exchange completed at the moment the deadline passed: take its outcome
            return outcome(exchange, what);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new SecretsProviderException("Vault: interrupted while " + what, e);
        } catch (ExecutionException e) {
            throw failure(e, what);
        }
    }

    private HttpResponse<byte[]> outcome(CompletableFuture<HttpResponse<byte[]>> done, String what) {
        try {
            return done.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SecretsProviderException("Vault: interrupted while " + what, e);
        } catch (ExecutionException e) {
            throw failure(e, what);
        }
    }

    private SecretsProviderException failure(ExecutionException e, String what) {
        Throwable cause = e.getCause() != null ? e.getCause() : e;
        return new SecretsProviderException(
                "Vault at " + address + " cannot be reached while " + what + ": " + cause, cause);
    }
}
