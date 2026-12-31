/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.Json;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.Uris;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The client of one configured Keycloak connection: authenticates every call of the Admin REST API with the
 * service account's access token (see {@link TokenCache}), repeats a call once with a new token after a 401,
 * applies the transport rules of {@link KeycloakHttp} and turns every non-2xx answer into a {@link
 * KeycloakAdminApiException}. Paths are relative to {@code <server-url>/admin/realms/<realm>} and already
 * percent-encoded.
 *
 * <p>Thread-safe: the only mutable state is the synchronized {@link TokenCache}; the configuration is a
 * validated copy that is never changed.
 */
public final class KeycloakAdminClient {

    /** A successful answer: status, headers and the complete body. */
    public record Response(int status, HttpHeaders headers, byte[] body) {

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /**
         * The body as a JSON object.
         *
         * @param what names the answer in the message, for example {@code keycloak-admin-user-find: the user}
         * @throws KeycloakAdminException when the body is empty or not a JSON object
         */
        public Map<String, Object> object(String what) {
            if (body.length == 0) {
                throw new KeycloakAdminException(what + ": Keycloak answered HTTP " + status + " without a body");
            }
            return Json.readObject(text(), what);
        }

        /**
         * The body as a JSON array.
         *
         * @throws KeycloakAdminException when the body is empty or not a JSON array
         */
        public List<?> array(String what) {
            if (body.length == 0) {
                throw new KeycloakAdminException(what + ": Keycloak answered HTTP " + status + " without a body");
            }
            return Json.readArray(text(), what);
        }

        public Optional<String> header(String name) {
            return headers.firstValue(name);
        }
    }

    private final String name;
    private final KeycloakAdminConnectionConfig config;
    private final String adminBase;
    private final KeycloakHttp http;
    private final TokenCache tokens;

    KeycloakAdminClient(String name, KeycloakAdminConnectionConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.adminBase = config.getServerUrl() + "/admin/realms/" + Uris.segment(config.getRealm());
        this.http = new KeycloakHttp(name, config, sleeper, clock);
        this.tokens = new TokenCache(name, config, http);
    }

    /** The configured name of the connection. */
    public String name() {
        return name;
    }

    /** The realm whose users this connection manages. */
    public String realm() {
        return config.getRealm();
    }

    /** The connection's {@code max-call-duration}. */
    Duration maxCallDuration() {
        return config.getMaxCallDuration();
    }

    /** How many tokens this connection requested so far; for tests. */
    int tokenRequests() {
        return tokens.requests();
    }

    /** Starts one connector call: every request made through it shares one {@code max-call-duration}. */
    public Call call() {
        return new Call(http.clock().instant().plus(config.getMaxCallDuration()));
    }

    /**
     * The requests of one connector call, bounded together by the connection's {@code max-call-duration}. Not
     * thread-safe: a call runs on one thread.
     */
    public final class Call {

        private final Instant deadline;

        private Call(Instant deadline) {
            this.deadline = deadline;
        }

        /** The realm the call manages, for messages. */
        public String realm() {
            return config.getRealm();
        }

        /** The connection's {@code allowed-roles}: empty refuses every role, {@code *} alone allows every role. */
        public List<String> allowedRoles() {
            return config.getAllowedRoles();
        }

        /** The connection's {@code allowed-group-paths}: empty refuses every group, {@code *} alone allows every group. */
        public List<String> allowedGroupPaths() {
            return config.getAllowedGroupPaths();
        }

        /** The connection's {@code allow-email-verified}. */
        public boolean allowEmailVerified() {
            return config.isAllowEmailVerified();
        }

        /**
         * GET {@code path} with query parameters (encoded here).
         *
         * @param what the call for messages, for example {@code GET /users}; never user data
         */
        public Response get(String path, Map<String, String> query, String what) {
            return exchange("GET", uri(path, query), null, what, true);
        }

        /**
         * POST {@code json} (maps, lists, texts, numbers, booleans) or nothing ({@code null}).
         *
         * @param idempotent whether repeating the request after an unknown outcome cannot repeat an effect
         */
        public Response post(String path, Object json, String what, boolean idempotent) {
            return exchange("POST", uri(path, Map.of()), json, what, idempotent);
        }

        /** PUT {@code json} or nothing, with query parameters (encoded here). */
        public Response put(String path, Map<String, String> query, Object json, String what, boolean idempotent) {
            return exchange("PUT", uri(path, query), json, what, idempotent);
        }

        /** DELETE, with a JSON body or none. */
        public Response delete(String path, Object json, String what, boolean idempotent) {
            return exchange("DELETE", uri(path, Map.of()), json, what, idempotent);
        }

        private Response exchange(String method, URI uri, Object json, String what, boolean idempotent) {
            byte[] body = json == null ? null : Json.write(json).getBytes(StandardCharsets.UTF_8);
            String described = what + " in realm '" + config.getRealm() + "'";
            String token = tokens.token(deadline);
            KeycloakHttp.Response response = send(method, uri, body, token, described, idempotent);
            if (response.status() == 401) {
                // the token was refused before the request was carried out (revoked, the realm's keys rotated):
                // request a new one and repeat once
                tokens.invalidate(token);
                token = tokens.token(deadline);
                response = send(method, uri, body, token, described, idempotent);
            }
            if (!response.successful()) {
                throw Failures.of("Keycloak " + described + " (connection '" + name + "')", response);
            }
            return new Response(response.status(), response.headers(), response.body());
        }

        private KeycloakHttp.Response send(
                String method, URI uri, byte[] body, String token, String described, boolean idempotent) {
            return http.send(
                    timeout -> {
                        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                                .timeout(timeout)
                                .header("Authorization", "Bearer " + token)
                                .header("Accept", "application/json");
                        if (body != null) {
                            request.header("Content-Type", "application/json");
                        }
                        return request.method(
                                        method,
                                        body == null
                                                ? HttpRequest.BodyPublishers.noBody()
                                                : HttpRequest.BodyPublishers.ofByteArray(body))
                                .build();
                    },
                    described,
                    idempotent,
                    deadline);
        }
    }

    private URI uri(String path, Map<String, String> query) {
        StringBuilder url = new StringBuilder(adminBase).append(path);
        char separator = '?';
        for (Map.Entry<String, String> entry : query.entrySet()) {
            url.append(separator).append(Uris.query(entry.getKey())).append('=').append(Uris.query(entry.getValue()));
            separator = '&';
        }
        return URI.create(url.toString());
    }
}
