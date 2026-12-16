/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import io.github.kthoms.operaton.connector.github.internal.Json;
import io.github.kthoms.operaton.connector.github.internal.Uris;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The HTTP client of one GitHub account: authenticates every call, retries rate-limited and
 * transient failures (see {@link HttpCaller}), renews a rejected installation token once and turns
 * every non-2xx answer into a {@link GithubApiException}. Paths are relative to the account's
 * {@code base-url} and already percent-encoded.
 *
 * <p>Thread-safe: this class holds no mutable state besides the synchronized {@link TokenProvider}
 * and the immutable {@link GithubAccountConfig}.
 */
public final class GithubClient {

    static final String USER_AGENT = "operaton-github-connector";

    /** A successful answer: status, headers and the complete body. */
    public record Response(int status, HttpHeaders headers, byte[] body) {

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /**
         * The body as a JSON object; the single accessor for answers that must carry data.
         *
         * @param what names the answer in the message, for example {@code github-issue-create: the created issue}
         * @throws GithubException when the body is empty or not a JSON object
         */
        public Map<String, Object> object(String what) {
            if (body.length == 0) {
                throw new GithubException(what + ": GitHub answered HTTP " + status + " without a body");
            }
            return Json.readObject(text());
        }

        /**
         * The body as a JSON array of objects.
         *
         * @throws GithubException when the body is empty or not a JSON array
         */
        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> array(String what) {
            if (body.length == 0) {
                throw new GithubException(what + ": GitHub answered HTTP " + status + " without a body");
            }
            if (!(Json.read(text()) instanceof List<?> list)) {
                throw new GithubException(what + ": expected a JSON array in the GitHub answer");
            }
            return (List<Map<String, Object>>) list;
        }

        public Optional<String> header(String name) {
            return headers.firstValue(name);
        }
    }

    private final String account;
    private final GithubAccountConfig config;
    private final String baseUrl;
    private final HttpCaller http;
    private final TokenProvider tokens;

    GithubClient(String account, GithubAccountConfig config, Sleeper sleeper, Clock clock) {
        this.account = account;
        this.config = config.copy();
        this.baseUrl = this.config.getBaseUrl().trim().replaceAll("/+$", "");
        this.http = new HttpCaller("GitHub account '" + account + "'", this.config, sleeper, clock);
        this.tokens = new TokenProvider(account, this.config, baseUrl, http);
    }

    public String account() {
        return account;
    }

    /** The account's default repository owner, or {@code null}; the configuration itself is not handed out. */
    public String defaultOwner() {
        return blankToNull(config.getDefaultOwner());
    }

    /** The account's default repository, or {@code null}. */
    public String defaultRepo() {
        return blankToNull(config.getDefaultRepo());
    }

    /** The longest a connector call with this account can block, see {@link GithubAccountConfig#worstCaseCall()}. */
    Duration worstCaseCall() {
        return config.worstCaseCall();
    }

    /** The per-attempt deadline of this account. */
    Duration requestTimeout() {
        return config.getRequestTimeout();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** GET {@code path} with optional query parameters. */
    public Response get(String path, Map<String, String> query) {
        return exchange("GET", uri(path, query), null, true);
    }

    /** POST {@code json} (a map or list written as JSON) to {@code path}. */
    public Response post(String path, Object json) {
        return exchange("POST", uri(path, Map.of()), body(json), false);
    }

    /** PATCH {@code json} to {@code path}. */
    public Response patch(String path, Object json) {
        return exchange("PATCH", uri(path, Map.of()), body(json), false);
    }

    private static byte[] body(Object json) {
        return Json.write(json).getBytes(StandardCharsets.UTF_8);
    }

    private Response exchange(String method, URI uri, byte[] body, boolean idempotent) {
        CallBudget budget = new CallBudget(config.getMaxCallDuration(), config.getRequestTimeout());
        String token = tokens.token(budget);
        HttpCaller.Raw raw = http.send(build(method, uri, body, token), idempotent, budget);
        if (raw.status() == 401 && tokens.renewable()) {
            tokens.invalidate(token);
            token = tokens.token(budget);
            raw = http.send(build(method, uri, body, token), idempotent, budget);
        }
        if (!raw.successful()) {
            throw Failures.of(method + " " + resource(uri), account, raw, http.clock());
        }
        return new Response(raw.status(), raw.headers(), raw.body());
    }

    private HttpRequest build(String method, URI uri, byte[] body, String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(config.getRequestTimeout())
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", config.getApiVersion())
                .header("User-Agent", USER_AGENT);
        if (body != null) {
            request.header("Content-Type", "application/json; charset=utf-8");
        }
        HttpRequest.BodyPublisher publisher =
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body);
        return request.method(method, publisher).build();
    }

    /** The coarse kind of resource the call addressed: the first path segment if it is a known family, else {@code (other)}. */
    private String resource(URI uri) {
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        String basePath = URI.create(baseUrl).getRawPath();
        if (basePath != null && !basePath.isEmpty() && path.startsWith(basePath)) {
            path = path.substring(basePath.length());
        }
        String[] segments = path.startsWith("/") ? path.substring(1).split("/") : path.split("/");
        String first = segments.length > 0 ? segments[0] : "";
        if (!List.of("repos", "app", "orgs", "user", "users").contains(first)) {
            return "(other)";
        }
        // /repos/{owner}/{repo}/<family>: name the family, never the owner or repository
        if (first.equals("repos") && segments.length > 3) {
            return "/repos/{owner}/{repo}/" + segments[3];
        }
        return "/" + first;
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

    /** Convenience for the operations: a list element of a JSON object, empty when absent. */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> list(Map<String, Object> json, String key) {
        Object value = json.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new GithubException("Expected '" + key + "' in the GitHub response to be an array");
        }
        return (List<Map<String, Object>>) list;
    }
}
