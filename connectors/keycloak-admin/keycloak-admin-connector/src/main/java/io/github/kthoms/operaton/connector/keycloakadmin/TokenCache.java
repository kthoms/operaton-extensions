/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.Json;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.Uris;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * The access token of one connection, requested with the OAuth 2.0 client credentials grant from the token
 * endpoint of {@code auth-realm} and kept until shortly before it expires: {@value #RENEW_BEFORE_SECONDS}
 * seconds, or half the lifetime of a token that lives shorter than twice that. A token that the Admin REST
 * API rejects with 401 is forgotten through {@link #invalidate(String)}. Requests are serialized so that
 * concurrent job executor threads request one token, not many; a thread that waits for the token request of
 * another thread waits no longer than its own call deadline ({@code max-call-duration}).
 *
 * <p>Thread-safe. The client secret and the token are never logged and never part of an exception message.
 */
final class TokenCache {

    static final long RENEW_BEFORE_SECONDS = 30;
    private static final Pattern ERROR_CODE = Pattern.compile("[a-z_]{1,64}");

    private final String connection;
    private final KeycloakAdminConnectionConfig config;
    private final KeycloakHttp http;
    private final URI endpoint;
    private final byte[] form;

    private final ReentrantLock lock = new ReentrantLock();
    // guarded by this (short sections only; the network call is made outside it)
    private String cached;
    private Instant renewAt;
    private int requests;

    TokenCache(String connection, KeycloakAdminConnectionConfig config, KeycloakHttp http) {
        this.connection = connection;
        this.config = config;
        this.http = http;
        this.endpoint = URI.create(config.getServerUrl() + "/realms/" + Uris.segment(config.effectiveAuthRealm())
                + "/protocol/openid-connect/token");
        this.form = ("grant_type=client_credentials&client_id=" + Uris.query(config.getClientId()) + "&client_secret="
                        + Uris.query(config.getClientSecret()))
                .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * A valid token, requested when there is none or it is about to expire.
     *
     * @throws KeycloakAdminException when the lock held by another thread's token request is not free before
     *     {@code deadline}
     */
    String token(Instant deadline) {
        String valid = valid();
        if (valid != null) {
            return valid;
        }
        acquire(deadline);
        try {
            valid = valid(); // another thread may have requested it while this one waited
            return valid != null ? valid : request(deadline);
        } finally {
            lock.unlock();
        }
    }

    private synchronized String valid() {
        return cached != null && http.clock().instant().isBefore(renewAt) ? cached : null;
    }

    /** Waits for the lock for at most the time left until {@code deadline}; never past it. */
    private void acquire(Instant deadline) {
        Duration left = Duration.between(http.clock().instant(), deadline);
        try {
            if (!lock.tryLock(Math.max(left.toNanos(), 0L), TimeUnit.NANOSECONDS)) {
                throw new KeycloakAdminException("Keycloak connection '" + connection
                        + "': waiting for the token request of another call would exceed max-call-duration "
                        + config.getMaxCallDuration() + "; the job fails and the engine's retry cycle takes over");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KeycloakAdminException(
                    "Interrupted while waiting for the token request of Keycloak connection '" + connection + "'", e);
        }
    }

    /** Forgets {@code rejected} so that the next {@link #token(Instant)} requests a new one; a newer token stays. */
    synchronized void invalidate(String rejected) {
        if (rejected != null && rejected.equals(cached)) {
            cached = null;
            renewAt = null;
        }
    }

    /** How many tokens were requested so far; for tests. */
    synchronized int requests() {
        return requests;
    }

    /** Requests a token over the network without holding the monitor, which {@link #invalidate} and others need. */
    private String request(Instant deadline) {
        Instant now = http.clock().instant();
        synchronized (this) {
            requests++;
        }
        String what = "token request to realm '" + config.effectiveAuthRealm() + "'";
        KeycloakHttp.Response response = http.send(
                timeout -> HttpRequest.newBuilder(endpoint)
                        .timeout(timeout)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Accept", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(form))
                        .build(),
                what,
                true,
                deadline);
        String described = "Keycloak connection '" + connection + "': the " + what;
        if (!response.successful()) {
            throw refused(described, response);
        }
        Map<String, Object> json = Json.readObject(response.text(), described + " answer");
        if (!(json.get("access_token") instanceof String token) || token.isBlank()) {
            throw new KeycloakAdminException(
                    described + " answered HTTP " + response.status() + " without access_token");
        }
        if (json.get("token_type") instanceof String type && !"bearer".equalsIgnoreCase(type)) {
            throw new KeycloakAdminException(described + " answered a token of type other than Bearer");
        }
        if (!(json.get("expires_in") instanceof Number expiresIn) || expiresIn.longValue() <= 0) {
            throw new KeycloakAdminException(described + " answered without a positive expires_in");
        }
        // in milliseconds, so that half of a one-second lifetime is not rounded down to nothing
        long lifetimeMillis = Math.min(expiresIn.longValue(), Long.MAX_VALUE / 1000) * 1000;
        long renewBeforeMillis = Math.min(RENEW_BEFORE_SECONDS * 1000, lifetimeMillis / 2);
        synchronized (this) {
            cached = token;
            renewAt = now.plusMillis(lifetimeMillis - renewBeforeMillis);
        }
        return token;
    }

    /**
     * A refused token request is never a BPMN error: it describes the configuration (client id, secret, realm,
     * service accounts switched off), not the process data. The message names Keycloak's error code ({@code
     * unauthorized_client}, {@code invalid_client}), never the description.
     */
    private static KeycloakAdminException refused(String described, KeycloakHttp.Response response) {
        String code = Failures.field(response, "error");
        return new KeycloakAdminException(described + " was refused with HTTP " + response.status()
                + (code != null && ERROR_CODE.matcher(code).matches() ? " (" + code + ")" : "")
                + "; check server-url, auth-realm, client-id and client-secret, and that the client is confidential"
                + " with service accounts enabled");
    }
}
