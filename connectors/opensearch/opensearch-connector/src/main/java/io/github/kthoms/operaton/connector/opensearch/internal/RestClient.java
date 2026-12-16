/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.opensearch.OpenSearchConnectionProperties;
import io.github.kthoms.operaton.connector.opensearch.OpenSearchConnectorException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
 * A minimal client for the REST API of OpenSearch, built on {@code java.net.http}: the connector needs six calls and
 * must not add a second HTTP stack to the engine's class path. Requests rotate over the configured endpoints; when an
 * endpoint cannot be connected to (so the request was never sent) the next one is tried, any other failure is
 * reported, never retried: a write may have been applied. Thread-safe.
 */
public final class RestClient {

    private static final Logger LOG = LoggerFactory.getLogger(RestClient.class);
    private static final int ERROR_BODY_LIMIT = 500;

    /** An answer with a status the caller accepted. */
    public record Response(int status, JsonNode body) {}

    private final String connectionName;
    private final List<URI> uris;
    private final ObjectMapper json;
    private final HttpClient http;
    private final java.time.Duration requestTimeout;
    private final int maxResponseBytes;
    private final String authorization;
    private final AtomicInteger next = new AtomicInteger();

    public RestClient(String connectionName, OpenSearchConnectionProperties p, ObjectMapper json) {
        this.connectionName = connectionName;
        this.json = json;
        this.uris = uris(connectionName, p);
        this.requestTimeout = positive(connectionName, "request-timeout", p.getRequestTimeout());
        long cap = p.getMaxResponseBytes();
        if (cap < 1 || cap > OpenSearchConnectionProperties.MAX_RESPONSE_BYTES_LIMIT) {
            throw new OpenSearchConnectorException("Connection '" + connectionName
                    + "': max-response-bytes must be between 1 and "
                    + OpenSearchConnectionProperties.MAX_RESPONSE_BYTES_LIMIT + ", but is " + cap);
        }
        this.maxResponseBytes = (int) cap;
        HttpClient.Builder builder = HttpClient.newBuilder()
                // OpenSearch speaks HTTP/1.1; the default would try an h2c upgrade on cleartext connections
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(positive(connectionName, "connect-timeout", p.getConnectTimeout()))
                .followRedirects(HttpClient.Redirect.NEVER);
        boolean https = uris.stream().anyMatch(uri -> "https".equalsIgnoreCase(uri.getScheme()));
        boolean tlsSettings = p.isInsecureSkipVerify() || notBlank(p.getTrustStore()) || notBlank(p.getKeyStore());
        if (https) {
            builder.sslContext(TlsContexts.create(p));
            if (p.isInsecureSkipVerify()) {
                LOG.warn(
                        "opensearch connection '{}': TLS verification is DISABLED (insecure-skip-verify); do not use this in production",
                        connectionName);
            }
        } else if (tlsSettings) {
            throw new OpenSearchConnectorException("Connection '" + connectionName
                    + "': TLS settings (trust-store, key-store, insecure-skip-verify) are set but no URI is https; "
                    + "they would be ignored and traffic would be sent in clear text");
        }
        this.http = builder.build();
        boolean basic = notBlank(p.getUsername());
        if (basic && p.getPassword() == null) {
            throw new OpenSearchConnectorException(
                    "Connection '" + connectionName + "': 'username' is set but 'password' is not");
        }
        if (!basic && p.getPassword() != null && !p.getPassword().isBlank()) {
            throw new OpenSearchConnectorException(
                    "Connection '" + connectionName + "': 'password' is set but 'username' is not");
        }
        if (basic) {
            this.authorization = "Basic "
                    + Base64.getEncoder()
                            .encodeToString((p.getUsername() + ":" + p.getPassword()).getBytes(StandardCharsets.UTF_8));
        } else {
            this.authorization = null;
        }
        for (URI uri : uris) {
            checkTransport(connectionName, p, uri);
        }
    }

    /** Plain http only to a loopback host unless {@code allow-insecure-http} is set, which logs a warning (SEC-3). */
    private static void checkTransport(String name, OpenSearchConnectionProperties p, URI uri) {
        if ("https".equalsIgnoreCase(uri.getScheme()) || isLoopback(uri.getHost())) {
            return;
        }
        if (!p.isAllowInsecureHttp()) {
            throw new OpenSearchConnectorException("Connection '" + name + "': URI (host " + uri.getHost()
                    + ") uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and data would travel in clear text)");
        }
        LOG.warn(
                "opensearch connection '{}': plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and data travel in clear text",
                name,
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static List<URI> uris(String name, OpenSearchConnectionProperties p) {
        if (p.getUris() == null || p.getUris().isEmpty()) {
            throw new OpenSearchConnectorException("Connection '" + name + "': at least one URI is required (uris)");
        }
        List<URI> result = new ArrayList<>();
        for (String text : p.getUris()) {
            URI uri;
            try {
                uri = URI.create(text.trim());
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new OpenSearchConnectorException("Connection '" + name + "': invalid URI '" + text + "'", e);
            }
            if (uri.getHost() == null
                    || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                throw new OpenSearchConnectorException("Connection '" + name + "': invalid URI '" + text
                        + "' (expected http://host:port or https://host:port)");
            }
            if (uri.getUserInfo() != null) {
                throw new OpenSearchConnectorException(
                        "Connection '" + name + "': credentials must not be part of a URI; use username and password");
            }
            result.add(uri);
        }
        return List.copyOf(result);
    }

    private static java.time.Duration positive(String name, String what, java.time.Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new OpenSearchConnectorException(
                    "Connection '" + name + "': " + what + " must be positive, but is " + value);
        }
        return value;
    }

    /**
     * Sends one request and returns the parsed JSON answer.
     *
     * @param method HTTP method
     * @param path path and query, starting with {@code /}
     * @param body request body, or {@code null}
     * @param contentType content type of the body
     * @param accepted statuses besides 2xx that the caller handles itself (an answer with an {@code error} object is
     *     never accepted: it is a failure, not a business outcome)
     * @throws OpenSearchConnectorException when the request fails or answers with another status
     */
    public Response execute(String method, String path, String body, String contentType, Set<Integer> accepted) {
        int start = Math.floorMod(next.getAndIncrement(), uris.size());
        OpenSearchConnectorException unreachable = null;
        for (int i = 0; i < uris.size(); i++) {
            URI base = uris.get((start + i) % uris.size());
            try {
                return send(base, method, path, body, contentType, accepted);
            } catch (NotConnectedException e) {
                OpenSearchConnectorException failure = new OpenSearchConnectorException(e.getMessage(), e.getCause());
                if (unreachable == null) {
                    unreachable = failure;
                } else {
                    // every endpoint that was tried stays visible in the failure
                    unreachable.addSuppressed(failure);
                }
            }
        }
        throw unreachable;
    }

    private Response send(URI base, String method, String path, String body, String contentType, Set<Integer> accepted)
            throws NotConnectedException {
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
        String where = method + " " + describe(base, path) + " (connection '" + connectionName + "')";
        HttpResponse<byte[]> response;
        // HttpRequest.timeout() ends at the response headers; the deadline of the future covers the body as well
        CompletableFuture<HttpResponse<byte[]>> pending =
                http.sendAsync(request.build(), CappedBody.handler(maxResponseBytes));
        try {
            response = pending.get(requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new OpenSearchConnectorException(
                    where + " timed out after " + requestTimeout + " (request-timeout), the answer was not complete; "
                            + "OpenSearch may still be working on it",
                    e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
                throw new NotConnectedException(where + " failed: cannot connect: " + cause, cause);
            }
            if (cause instanceof HttpTimeoutException) {
                throw new OpenSearchConnectorException(
                        where + " timed out after " + requestTimeout
                                + " (request-timeout); OpenSearch may still be working on it",
                        cause);
            }
            throw new OpenSearchConnectorException(where + " failed: " + cause, cause);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new OpenSearchConnectorException(where + " interrupted", e);
        }
        int status = response.statusCode();
        if (CappedBody.exceeds(response, maxResponseBytes)) {
            // the status line arrives before the body: a non-2xx answer keeps its status (the caller classifies
            // retryability by it); a 2xx answer fails on the cap
            String excess = " answer " + CappedBody.describeExcess(response, maxResponseBytes)
                    + " (max-response-bytes); raise max-response-bytes of the connection or ask for less";
            throw new OpenSearchConnectorException(
                    status / 100 != 2 && !accepted.contains(status)
                            ? where + " returned HTTP " + status + " and its" + excess
                            : where + excess,
                    status,
                    null);
        }
        String text = new String(response.body(), StandardCharsets.UTF_8);
        JsonNode parsed = null;
        if (text != null && !text.isBlank()) {
            try {
                parsed = json.readTree(text);
            } catch (JsonProcessingException e) {
                if (status / 100 == 2) {
                    throw new OpenSearchConnectorException(where + " returned unreadable JSON", status, e);
                }
            }
        }
        boolean failed = status / 100 != 2 && !accepted.contains(status);
        if (parsed != null && parsed.path("error").isObject()) {
            failed = true;
        }
        if (!failed && (parsed == null || !parsed.isObject())) {
            // every answer of the REST calls used here is a JSON object; an empty or foreign body (a proxy's 404,
            // a wrong base path) is not an answer of OpenSearch
            failed = true;
        }
        if (failed) {
            throw new OpenSearchConnectorException(
                    where + " returned HTTP " + status + ": " + errorText(parsed, text), status, null);
        }
        return new Response(status, parsed);
    }

    private static String errorText(JsonNode parsed, String raw) {
        if (parsed != null && parsed.path("error").isObject()) {
            JsonNode error = parsed.get("error");
            return error.path("type").asText("error") + ": "
                    + error.path("reason").asText("");
        }
        String text = raw == null ? "" : raw;
        return text.length() > ERROR_BODY_LIMIT ? text.substring(0, ERROR_BODY_LIMIT) + "..." : text;
    }

    private static String describe(URI base, String path) {
        int query = path.indexOf('?');
        return base.getScheme() + "://" + base.getHost() + (base.getPort() > 0 ? ":" + base.getPort() : "")
                + (query < 0 ? path : path.substring(0, query));
    }

    /** The request never reached a server; the next endpoint may be tried. */
    private static final class NotConnectedException extends Exception {
        private static final long serialVersionUID = 1L;

        NotConnectedException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
