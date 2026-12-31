/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectionProperties;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectorException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A minimal client for the HTTP API of CouchDB, built on {@code java.net.http}: the connector needs a handful of calls
 * and must not add a second HTTP stack to the engine's class path. A failed request is reported, never retried: a write
 * may have been applied. Redirects are not followed. Thread-safe.
 */
public final class RestClient {

    private static final Logger LOG = LoggerFactory.getLogger(RestClient.class);
    private static final int ERROR_TEXT_LIMIT = ServerText.MAX;

    /** An answer with a status the caller accepted; {@code body} is a JSON object or array. */
    public record Response(int status, JsonNode body) {}

    private final String connectionName;
    private final URI base;
    private final ObjectMapper json;
    private final HttpClient http;
    private final Duration requestTimeout;
    private final int maxResponseBytes;
    private final String authorization;

    public RestClient(String connectionName, CouchDbConnectionProperties p, ObjectMapper json) {
        this.connectionName = connectionName;
        this.json = json;
        this.base = url(connectionName, p.getUrl());
        this.requestTimeout = positive(connectionName, "request-timeout", p.getRequestTimeout());
        long cap = p.getMaxResponseBytes();
        if (cap < 1 || cap > CouchDbConnectionProperties.MAX_RESPONSE_BYTES_LIMIT) {
            throw new CouchDbConnectorException("Connection '" + connectionName
                    + "': max-response-bytes must be between 1 and "
                    + CouchDbConnectionProperties.MAX_RESPONSE_BYTES_LIMIT + ", but is " + cap);
        }
        this.maxResponseBytes = (int) cap;
        HttpClient.Builder builder = HttpClient.newBuilder()
                // CouchDB speaks HTTP/1.1; the default would try an h2c upgrade on cleartext connections
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(positive(connectionName, "connect-timeout", p.getConnectTimeout()))
                .followRedirects(HttpClient.Redirect.NEVER);
        boolean https = "https".equalsIgnoreCase(base.getScheme());
        boolean tlsSettings = p.isInsecureSkipVerify() || notBlank(p.getTrustStore()) || notBlank(p.getKeyStore());
        if (https) {
            if (p.isInsecureSkipVerify() && notBlank(p.getTrustStore())) {
                throw new CouchDbConnectorException("Connection '" + connectionName + "': insecure-skip-verify and"
                        + " trust-store are both set; insecure-skip-verify would ignore the trust store. Remove one");
            }
            builder.sslContext(TlsContexts.create(p));
            if (p.isInsecureSkipVerify()) {
                LOG.warn(
                        "couchdb connection '{}': TLS verification is DISABLED (insecure-skip-verify); do not use this in production",
                        connectionName);
            }
        } else if (tlsSettings) {
            throw new CouchDbConnectorException("Connection '" + connectionName
                    + "': TLS settings (trust-store, key-store, insecure-skip-verify) are set but the url is not https;"
                    + " they would be ignored and traffic would be sent in clear text");
        }
        this.http = builder.build();
        boolean basic = notBlank(p.getUsername());
        if (basic && p.getUsername().indexOf(':') >= 0) {
            throw new CouchDbConnectorException("Connection '" + connectionName
                    + "': username must not contain ':' (Basic authentication separates user name and password by it)");
        }
        if (basic && p.getPassword() == null) {
            throw new CouchDbConnectorException(
                    "Connection '" + connectionName + "': 'username' is set but 'password' is not");
        }
        if (!basic && notBlank(p.getPassword())) {
            throw new CouchDbConnectorException(
                    "Connection '" + connectionName + "': 'password' is set but 'username' is not");
        }
        this.authorization = basic
                ? "Basic "
                        + Base64.getEncoder()
                                .encodeToString(
                                        (p.getUsername() + ":" + p.getPassword()).getBytes(StandardCharsets.UTF_8))
                : null;
        checkTransport(connectionName, p, base);
    }

    /** Plain http only to a loopback host unless {@code allow-insecure-http} is set, which logs a warning (SEC-3). */
    private static void checkTransport(String name, CouchDbConnectionProperties p, URI uri) {
        if ("https".equalsIgnoreCase(uri.getScheme()) || isLoopback(uri.getHost())) {
            return;
        }
        if (!p.isAllowInsecureHttp()) {
            throw new CouchDbConnectorException("Connection '" + name + "': url (host " + uri.getHost()
                    + ") uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and documents would travel in clear text)");
        }
        LOG.warn(
                "couchdb connection '{}': plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and documents travel in clear text",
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

    private static URI url(String name, String text) {
        if (text == null || text.isBlank()) {
            throw new CouchDbConnectorException("Connection '" + name + "': url is required");
        }
        // the url is never echoed: a mistyped one may carry credentials (ftp://app:secret@host, http://app:p@ss@host)
        URI uri;
        try {
            uri = URI.create(text.trim());
        } catch (IllegalArgumentException e) {
            // the parser's message quotes the url, so it is not kept as the cause; the reason without the value is
            LOG.debug(
                    "Connection '{}': the url does not parse ({})",
                    name,
                    e.getClass().getSimpleName());
            throw new CouchDbConnectorException("Connection '" + name + "': invalid url (not a URI; expected"
                    + " http://host:port or https://host:port; the value is not shown, it may contain credentials)");
        }
        if (uri.getHost() == null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new CouchDbConnectorException("Connection '" + name + "': invalid url (expected http://host:port or"
                    + " https://host:port; the value is not shown, it may contain credentials)");
        }
        if (uri.getRawUserInfo() != null) {
            throw new CouchDbConnectorException(
                    "Connection '" + name + "': credentials must not be part of the url; use username and password");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new CouchDbConnectorException(
                    "Connection '" + name + "': the url must not have a query or a fragment");
        }
        return uri;
    }

    private static Duration positive(String name, String what, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new CouchDbConnectorException(
                    "Connection '" + name + "': " + what + " must be positive, but is " + value);
        }
        return value;
    }

    /**
     * Sends one request and returns the parsed JSON answer.
     *
     * @param method HTTP method
     * @param path path and query, starting with {@code /}, every segment already encoded
     * @param body JSON request body, or {@code null}
     * @param accepted statuses besides 2xx that the caller handles itself
     * @throws CouchDbConnectorException when the request fails or answers with another status; its status is the
     *     HTTP status (0 when there was no answer)
     */
    public Response execute(String method, String path, String body, Set<Integer> accepted) {
        URI target = URI.create(base.toString().replaceAll("/+$", "") + path);
        HttpRequest.Builder request =
                HttpRequest.newBuilder(target).timeout(requestTimeout).header("Accept", "application/json");
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json");
            request.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        }
        String where = method + " " + describe(path) + " (connection '" + connectionName + "')";
        HttpResponse<byte[]> response;
        // HttpRequest.timeout() ends at the response headers; the deadline of the future covers the body as well
        CompletableFuture<HttpResponse<byte[]>> pending =
                http.sendAsync(request.build(), CappedBody.handler(maxResponseBytes));
        try {
            response = pending.get(requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new CouchDbConnectorException(
                    where + " timed out after " + requestTimeout + " (request-timeout), the answer was not complete;"
                            + " a write may still have been applied",
                    e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
                throw new CouchDbConnectorException(where + " failed: cannot connect: " + cause, cause);
            }
            if (cause instanceof HttpTimeoutException) {
                throw new CouchDbConnectorException(
                        where + " timed out after " + requestTimeout
                                + " (request-timeout); a write may still have been applied",
                        cause);
            }
            throw new CouchDbConnectorException(where + " failed: " + cause, cause);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new CouchDbConnectorException(where + " interrupted", e);
        }
        int status = response.statusCode();
        boolean acceptedStatus = status / 100 == 2 || accepted.contains(status);
        if (CappedBody.exceeds(response, maxResponseBytes)) {
            String excess = " answer " + CappedBody.describeExcess(response, maxResponseBytes)
                    + " (max-response-bytes); raise max-response-bytes of the connection or ask for less";
            throw new CouchDbConnectorException(
                    acceptedStatus ? where + excess : where + " returned HTTP " + status + " and its" + excess,
                    status,
                    null);
        }
        String text = new String(response.body(), StandardCharsets.UTF_8);
        JsonNode parsed = null;
        if (!text.isBlank()) {
            try {
                parsed = json.readTree(text);
            } catch (JsonProcessingException e) {
                if (acceptedStatus) {
                    throw new CouchDbConnectorException(
                            where + " returned HTTP " + status + " with unreadable JSON", status, e);
                }
                LOG.debug("{} returned HTTP {} with a body that is not JSON", where, status, e);
            }
        }
        if (!acceptedStatus) {
            throw new CouchDbConnectorException(
                    where + " returned HTTP " + status + ": " + errorText(parsed, text), status, null);
        }
        if (parsed == null || !parsed.isContainerNode()) {
            // every answer of the calls used here is a JSON object or array; an empty or foreign body (a proxy's
            // page, a wrong base path) is not an answer of CouchDB
            throw new CouchDbConnectorException(
                    where + " returned HTTP " + status + " without a JSON object or array: " + abbreviate(text),
                    status,
                    null);
        }
        return new Response(status, parsed);
    }

    /** CouchDB's {@code {"error": "...", "reason": "..."}}, or the start of a foreign body. */
    static String errorText(JsonNode parsed, String raw) {
        if (parsed != null && parsed.path("error").isTextual()) {
            String reason = parsed.path("reason").asText("");
            return ServerText.shorten(parsed.get("error").asText())
                    + (reason.isEmpty() ? "" : ": " + ServerText.shorten(reason));
        }
        return abbreviate(raw == null ? "" : raw);
    }

    private static String abbreviate(String text) {
        return ServerText.shorten(text, ERROR_TEXT_LIMIT);
    }

    /** The target for messages: host and path, never the query. */
    private String describe(String path) {
        int query = path.indexOf('?');
        return base.getScheme() + "://" + base.getHost() + (base.getPort() > 0 ? ":" + base.getPort() : "")
                + base.getRawPath().replaceAll("/+$", "")
                + (query < 0 ? path : path.substring(0, query));
    }
}
