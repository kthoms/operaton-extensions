/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import io.github.kthoms.operaton.connector.msgraph.internal.Codes;
import io.github.kthoms.operaton.connector.msgraph.internal.Json;
import io.github.kthoms.operaton.connector.msgraph.internal.Uris;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP client of one Graph account: authenticates every call, retries throttled and transient
 * failures (see {@link HttpCaller}), renews a rejected token once and turns every non-2xx answer
 * into a {@link GraphApiException}. Paths are relative to the account's {@code base-url} and
 * already percent-encoded.
 *
 * <p>Thread-safe: this class holds no mutable state besides the synchronized {@link TokenProvider}
 * and the immutable {@link GraphAccountConfig}.
 */
public final class GraphClient {

    private static final Logger LOG = LoggerFactory.getLogger(GraphClient.class);
    private static final long MAX_JSON_RESPONSE = 8L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 3;

    /** A successful answer: status, headers and the complete body. */
    public record Response(int status, HttpHeaders headers, byte[] body) {

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /**
         * The body as a JSON object.
         *
         * @throws GraphException when the body is empty or not a JSON object
         */
        public Map<String, Object> json() {
            return object("the Graph response");
        }

        /**
         * The body as a JSON object; the single accessor for answers that must carry data.
         *
         * @param what names the answer in the message, for example {@code msgraph-planner-create-task: the created task}
         * @throws GraphException when the body is empty or not a JSON object
         */
        public Map<String, Object> object(String what) {
            if (body.length == 0) {
                throw new GraphException(what + ": Graph answered HTTP " + status + " without a body");
            }
            return Json.readObject(text());
        }

        /**
         * The body of a create or upload answer: a JSON object with a non-blank string {@code id}.
         *
         * @throws GraphException when the body is empty, not an object, or has no id
         */
        public Map<String, Object> created(String what) {
            Map<String, Object> json = object(what);
            if (!(json.get("id") instanceof String id) || id.isBlank()) {
                throw new GraphException(what + ": the Graph answer (HTTP " + status + ") has no 'id'");
            }
            return json;
        }

        public Optional<String> header(String name) {
            return headers.firstValue(name);
        }
    }

    private final String account;
    private final GraphAccountConfig config;
    private final String baseUrl;
    private final HttpCaller http;
    private final TokenProvider tokens;

    GraphClient(String account, GraphAccountConfig config, Sleeper sleeper, Clock clock, RefreshTokenStore store) {
        this.account = account;
        this.config = config;
        this.baseUrl = config.getBaseUrl().replaceAll("/+$", "");
        this.http = new HttpCaller("Microsoft Graph account '" + account + "'", config, sleeper);
        this.tokens = new TokenProvider(account, config, http, clock, store, config.getRequestTimeout());
    }

    public String account() {
        return account;
    }

    /** A copy of the validated configuration: changing it does not change this client. */
    public GraphAccountConfig config() {
        return config.copy();
    }

    /** GET {@code path} with optional query parameters. */
    public Response get(String path, Map<String, String> query) {
        return exchange("GET", uri(path, query), null, null, true, MAX_JSON_RESPONSE);
    }

    /** GET an absolute URL taken from {@code @odata.nextLink}; it must point to the account's Graph host. */
    public Response getNextLink(String url) {
        URI base = URI.create(baseUrl);
        URI next;
        try {
            next = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new GraphException("Graph returned an invalid @odata.nextLink", e);
        }
        if (!base.getScheme().equals(next.getScheme())
                || !base.getHost().equalsIgnoreCase(next.getHost())
                || port(base) != port(next)) {
            throw new GraphException("Refusing to follow @odata.nextLink to another host than " + base.getHost()
                    + " (the access token is only sent to the Graph endpoint)");
        }
        return exchange("GET", next, null, null, true, MAX_JSON_RESPONSE);
    }

    /** POST {@code json} (a map or list written as JSON) to {@code path}. */
    public Response post(String path, Object json) {
        byte[] body = Json.write(json).getBytes(StandardCharsets.UTF_8);
        return exchange("POST", uri(path, Map.of()), body, "application/json; charset=utf-8", false, MAX_JSON_RESPONSE);
    }

    /**
     * PUT the bytes to {@code path}.
     *
     * @param repeatable whether repeating the PUT after an unknown outcome is safe: only when it overwrites
     *     ({@code conflictBehavior=replace}); with {@code fail} a repeat answers 409 for a file that was
     *     stored, with {@code rename} it creates a second file
     */
    public Response put(
            String path, Map<String, String> query, byte[] content, String contentType, boolean repeatable) {
        return exchange("PUT", uri(path, query), content, contentType, repeatable, MAX_JSON_RESPONSE);
    }

    /**
     * GET the content of a drive item: Graph answers {@code 302} with a pre-authenticated URL, which is
     * followed without the access token.
     *
     * @param maxBytes the body cap
     */
    public Response getContent(String path, long maxBytes) {
        return exchangeRaw("GET", uri(path, Map.of()), null, null, true, maxBytes, true);
    }

    private Response exchange(
            String method, URI uri, byte[] body, String contentType, boolean idempotent, long maxBytes) {
        return exchangeRaw(method, uri, body, contentType, idempotent, maxBytes, false);
    }

    private Response exchangeRaw(
            String method,
            URI uri,
            byte[] body,
            String contentType,
            boolean idempotent,
            long maxBytes,
            boolean followDownload) {
        CallBudget budget = http.newBudget();
        String token = tokens.token(budget);
        HttpCaller.Raw raw = http.send(build(method, uri, body, contentType, token), idempotent, maxBytes, budget);
        if (raw.status() == 401) {
            tokens.invalidate(token);
            token = tokens.token(budget);
            raw = http.send(build(method, uri, body, contentType, token), idempotent, maxBytes, budget);
        }
        if (followDownload) {
            URI current = uri;
            for (int hops = 0; raw.redirect(); hops++) {
                String location = raw.headers().firstValue("Location").orElse(null);
                if (location == null || hops >= MAX_REDIRECTS) {
                    break;
                }
                // pre-authenticated download URL: the access token must not be sent along
                current = redirectTarget(current, location);
                HttpRequest download = HttpRequest.newBuilder(current)
                        .timeout(config.getRequestTimeout())
                        .GET()
                        .build();
                raw = http.send(download, true, maxBytes, budget);
            }
        }
        if (!raw.successful()) {
            throw failure(method, uri, raw);
        }
        return new Response(raw.status(), raw.headers(), raw.body());
    }

    /**
     * The redirect target resolved against the request URL; https only (http for loopback hosts). The
     * message names no URL: a download URL is pre-authenticated.
     */
    private URI redirectTarget(URI request, String location) {
        URI target;
        try {
            target = request.resolve(location);
        } catch (IllegalArgumentException e) {
            throw new GraphException("Graph answered " + description() + " with an invalid redirect Location");
        }
        if (!Uris.isSecure(target)) {
            throw new GraphException("Refusing to follow a redirect of " + description()
                    + " to a URL that is not https (the file would travel unencrypted)");
        }
        return target;
    }

    private String description() {
        return "Microsoft Graph account '" + account + "'";
    }

    private HttpRequest build(String method, URI uri, byte[] body, String contentType, String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(config.getRequestTimeout())
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .header("User-Agent", "operaton-msgraph-connector");
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        HttpRequest.BodyPublisher publisher =
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body);
        return request.method(method, publisher).build();
    }

    /**
     * The exception for a failed answer. The message carries the HTTP status, Graph's error code and the
     * request-id only when they are short identifiers, and the coarse kind of resource; never Graph's free
     * text message, the path or the query, which can hold names and file names of process data.
     */
    private GraphApiException failure(String method, URI uri, HttpCaller.Raw raw) {
        String code = null;
        String requestId =
                Codes.identifier(raw.headers().firstValue("request-id").orElse(null));
        try {
            Map<String, Object> json = Json.readObject(new String(raw.body(), StandardCharsets.UTF_8));
            if (json.get("error") instanceof Map<?, ?> error) {
                code = error.get("code") instanceof String s ? Codes.identifier(s) : null;
                if (requestId == null
                        && error.get("innerError") instanceof Map<?, ?> inner
                        && inner.get("request-id") instanceof String s) {
                    requestId = Codes.identifier(s);
                }
            }
        } catch (GraphException notJson) {
            // not a Graph error body (a proxy page, a redirect without body): the status says enough
            LOG.debug("The error answer of account '{}' is not a JSON object", account);
            code = null;
        }
        String detail = (code == null ? "" : " " + code) + (requestId == null ? "" : " (request-id " + requestId + ")");
        return new GraphApiException(
                method + " " + resource(uri) + " failed with HTTP " + raw.status() + detail + " [account '" + account
                        + "']",
                raw.status(),
                code,
                requestId,
                HttpCaller.retryAfter(raw.headers()));
    }

    /** The first path segment below the base URL if it names a Graph resource family, else {@code ?}. */
    private String resource(URI uri) {
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        String basePath = URI.create(baseUrl).getRawPath();
        if (basePath != null && !basePath.isEmpty() && path.startsWith(basePath)) {
            path = path.substring(basePath.length());
        }
        String first = path.startsWith("/") ? path.substring(1) : path;
        int slash = first.indexOf('/');
        first = slash < 0 ? first : first.substring(0, slash);
        return List.of("users", "drives", "sites", "teams", "planner").contains(first) ? "/" + first : "(other)";
    }

    private URI uri(String path, Map<String, String> query) {
        StringBuilder url = new StringBuilder(baseUrl).append(path);
        char separator = '?';
        for (Map.Entry<String, String> entry : query.entrySet()) {
            url.append(separator).append(Uris.query(entry.getKey())).append('=').append(Uris.query(entry.getValue()));
            separator = '&';
        }
        return URI.create(url.toString());
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equals(uri.getScheme()) ? 443 : 80;
    }

    /** Convenience for the operations: a list element of a JSON object, empty when absent. */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> list(Map<String, Object> json, String key) {
        Object value = json.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new GraphException("Expected '" + key + "' in the Graph response to be an array");
        }
        return (List<Map<String, Object>>) list;
    }
}
