/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import io.github.kthoms.operaton.connector.gitlab.internal.Json;
import io.github.kthoms.operaton.connector.gitlab.internal.Uris;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;

/**
 * The HTTP client of one GitLab account: authenticates every call with the account's token, retries
 * rate-limited and transient failures (see {@link HttpCaller}) and turns every non-2xx answer into a
 * {@link GitlabApiException}. Paths are relative to the instance's {@code /api/v4} and already
 * percent-encoded.
 *
 * <p>Thread-safe: this class holds no mutable state besides the immutable {@link GitlabAccountConfig}
 * snapshot and the thread-safe {@link HttpCaller}.
 */
public final class GitlabClient {

    static final String USER_AGENT = "operaton-gitlab-connector";

    /** A successful answer: status, headers and the complete body. */
    public record Response(int status, HttpHeaders headers, byte[] body) {

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /**
         * The body as a JSON object; the single accessor for answers that must carry data.
         *
         * @param what names the answer in the message, for example {@code gitlab-issue-create: the created issue}
         * @throws GitlabException when the body is empty or not a JSON object
         */
        public Map<String, Object> object(String what) {
            if (body.length == 0) {
                throw new GitlabException(what + ": GitLab answered HTTP " + status + " without a body");
            }
            return Json.readObject(text());
        }

        /**
         * The body as a JSON array of objects.
         *
         * @throws GitlabException when the body is empty or not a JSON array
         */
        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> array(String what) {
            if (body.length == 0) {
                throw new GitlabException(what + ": GitLab answered HTTP " + status + " without a body");
            }
            if (!(Json.read(text()) instanceof List<?> list)) {
                throw new GitlabException(what + ": expected a JSON array in the GitLab answer");
            }
            for (Object element : list) {
                if (!(element instanceof Map<?, ?>)) {
                    throw new GitlabException(what + ": expected a JSON array of objects in the GitLab answer");
                }
            }
            return (List<Map<String, Object>>) list;
        }

        public Optional<String> header(String name) {
            return headers.firstValue(name);
        }
    }

    private final String account;
    private final GitlabAccountConfig config;
    private final String apiUrl;
    private final HttpCaller http;
    private final Sleeper sleeper;

    GitlabClient(
            String account,
            GitlabAccountConfig config,
            Sleeper sleeper,
            Clock clock,
            ScheduledExecutorService watchdog) {
        this.account = account;
        this.config = config.copy();
        this.apiUrl = this.config.getBaseUrl().trim().replaceAll("/+$", "") + "/api/v4";
        this.http = new HttpCaller("GitLab account '" + account + "'", this.config, sleeper, clock, watchdog);
        this.sleeper = sleeper;
    }

    public String account() {
        return account;
    }

    /** The account's default project (id or path), or {@code null}; the configuration itself is not handed out. */
    public String defaultProject() {
        return blankToNull(config.getDefaultProject());
    }

    /** The longest a call that does not wait can block, see {@link GitlabAccountConfig#worstCaseExchange()}. */
    Duration worstCaseCall() {
        return config.worstCaseExchange();
    }

    /** The longest a call that waits for a pipeline can block, see {@link GitlabAccountConfig#worstCaseWaitingCall()}. */
    Duration worstCaseWaitingCall() {
        return config.worstCaseWaitingCall();
    }

    /** The per-attempt deadline of this account. */
    Duration requestTimeout() {
        return config.getRequestTimeout();
    }

    /** The account's default time between two pipeline reads. */
    public Duration pollInterval() {
        return config.getPollInterval();
    }

    /** The longest a call may wait for a pipeline. */
    public Duration maxPipelineWait() {
        return config.getMaxPipelineWait();
    }

    /**
     * Waits {@code duration} between two reads of a pipeline, through the account's sleeper.
     *
     * @throws GitlabException when the thread is interrupted (the interrupt flag stays set)
     */
    public void pause(Duration duration) {
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitlabException("Interrupted while waiting for GitLab account '" + account + "'", e);
        }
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

    /** PUT {@code json} to {@code path}; GitLab updates issues and merge requests this way. */
    public Response put(String path, Object json) {
        return exchange("PUT", uri(path, Map.of()), body(json), false);
    }

    private static byte[] body(Object json) {
        return Json.write(json).getBytes(StandardCharsets.UTF_8);
    }

    private Response exchange(String method, URI uri, byte[] body, boolean idempotent) {
        HttpCaller.Raw raw = http.send(build(method, uri, body), idempotent);
        if (!raw.successful()) {
            throw Failures.of(method + " " + resource(uri), account, raw, http.clock());
        }
        return new Response(raw.status(), raw.headers(), raw.body());
    }

    private HttpRequest build(String method, URI uri, byte[] body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(config.getRequestTimeout())
                .header("PRIVATE-TOKEN", config.getToken().trim())
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT);
        if (body != null) {
            request.header("Content-Type", "application/json; charset=utf-8");
        }
        HttpRequest.BodyPublisher publisher =
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body);
        return request.method(method, publisher).build();
    }

    /** The coarse kind of resource the call addressed: {@code /projects/{id}/<family>} or {@code (other)}; never the project. */
    private String resource(URI uri) {
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        String basePath = URI.create(apiUrl).getRawPath();
        if (basePath != null && path.startsWith(basePath)) {
            path = path.substring(basePath.length());
        }
        String[] segments = path.startsWith("/") ? path.substring(1).split("/") : path.split("/");
        if (segments.length > 2 && segments[0].equals("projects")) {
            return "/projects/{id}/" + segments[2];
        }
        return "(other)";
    }

    private URI uri(String path, Map<String, String> query) {
        StringBuilder url = new StringBuilder(apiUrl).append(path);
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
            throw new GitlabException("Expected '" + key + "' in the GitLab response to be an array");
        }
        return (List<Map<String, Object>>) list;
    }
}
