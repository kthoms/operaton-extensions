/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import io.github.kthoms.operaton.connector.github.internal.Json;
import io.github.kthoms.operaton.connector.github.internal.Uris;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The bearer token of one account: the configured token as is, or an installation token requested
 * with a signed JWT and renewed {@value #RENEW_BEFORE_SECONDS} seconds before it expires. Token requests
 * are serialized so that concurrent job executor threads request one token, not many; a thread that waits
 * for the token request of another thread waits no longer than the rest of its own {@code max-call-duration}
 * and then fails. The request itself is made outside the monitor, so {@link #invalidate(String)} never waits
 * for the network.
 *
 * <p>Thread-safe. The token is never logged and never part of an exception message.
 */
final class TokenProvider {

    static final long RENEW_BEFORE_SECONDS = 300;

    private final String account;
    private final GithubAccountConfig config;
    private final String baseUrl;
    private final HttpCaller http;
    private final PrivateKey key;

    private final ReentrantLock lock = new ReentrantLock();
    // after construction guarded by this (short sections only; the token request is made outside the monitor);
    // the constructor writes `cached` once, before the object is shared
    private String cached;
    private Instant expiresAt;

    TokenProvider(String account, GithubAccountConfig config, String baseUrl, HttpCaller http) {
        this.account = account;
        this.config = config;
        this.baseUrl = baseUrl;
        this.http = http;
        if (config.usesApp()) {
            String where = "GitHub account '" + account + "'";
            this.key = config.getPrivateKey() != null && !config.getPrivateKey().isBlank()
                    ? PemKeys.parse(config.getPrivateKey(), where)
                    : PemKeys.readFile(config.getPrivateKeyFile(), where);
        } else {
            this.key = null;
            this.cached = config.getToken().trim();
        }
    }

    /** Whether a rejected token can be replaced by requesting a new one. */
    boolean renewable() {
        return key != null;
    }

    /**
     * The token for the next request, requested when there is none or it is about to expire.
     *
     * @throws GithubException when the token request of another thread is not done before the rest of
     *     {@code budget} runs out
     */
    String token(CallBudget budget) {
        String valid = valid();
        if (valid != null) {
            return valid;
        }
        acquire(budget);
        try {
            valid = valid(); // another thread may have requested it while this one waited
            return valid != null ? valid : request(http.clock().instant(), budget);
        } finally {
            lock.unlock();
        }
    }

    /** The configured token, or the cached installation token while it is not about to expire; else null. */
    private synchronized String valid() {
        if (key == null) {
            return cached;
        }
        Instant now = http.clock().instant();
        return cached != null && expiresAt != null && now.isBefore(expiresAt.minusSeconds(RENEW_BEFORE_SECONDS))
                ? cached
                : null;
    }

    /** Waits for the lock for at most the rest of {@code budget}; never past it. */
    private void acquire(CallBudget budget) {
        long left = budget.max().minus(budget.elapsed()).toNanos();
        try {
            if (!lock.tryLock(Math.max(left, 0L), TimeUnit.NANOSECONDS)) {
                throw new GithubException("GitHub account '" + account
                        + "': waiting for the installation token request of another call would exceed"
                        + " max-call-duration " + budget.max() + "; the job fails and the engine's retry cycle"
                        + " takes over");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GithubException(
                    "Interrupted while waiting for the installation token request of GitHub account '" + account + "'",
                    e);
        }
    }

    /** Forgets {@code rejected} so that the next {@link #token(CallBudget)} requests a new one; a newer token stays. */
    synchronized void invalidate(String rejected) {
        if (key != null && rejected != null && rejected.equals(cached)) {
            cached = null;
            expiresAt = null;
        }
    }

    /** Requests an installation token over the network without holding the monitor; called with {@link #lock}. */
    private String request(Instant now, CallBudget budget) {
        String jwt = AppJwt.create(config.getAppId().trim(), key, now);
        String path =
                "/app/installations/" + Uris.segment(config.getInstallationId().trim()) + "/access_tokens";
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(config.getRequestTimeout())
                .header("Authorization", "Bearer " + jwt)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", config.getApiVersion())
                .header("User-Agent", GithubClient.USER_AGENT)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpCaller.Raw raw = http.send(request, false, budget);
        if (!raw.successful()) {
            throw Failures.of("POST /app/installations (installation token)", account, raw, http.clock());
        }
        Map<String, Object> json = Json.readObject(new String(raw.body(), StandardCharsets.UTF_8));
        if (!(json.get("token") instanceof String token) || token.isBlank()) {
            throw new GithubException("GitHub account '" + account + "': the installation token answer (HTTP "
                    + raw.status() + ") has no 'token'");
        }
        if (!(json.get("expires_at") instanceof String expires)) {
            throw new GithubException(
                    "GitHub account '" + account + "': the installation token answer has no 'expires_at'");
        }
        Instant parsed;
        try {
            parsed = Instant.parse(expires);
        } catch (DateTimeParseException e) {
            throw new GithubException(
                    "GitHub account '" + account + "': the installation token's 'expires_at' is not a timestamp", e);
        }
        if (!parsed.isAfter(now.plus(Duration.ofSeconds(RENEW_BEFORE_SECONDS)))) {
            throw new GithubException("GitHub account '" + account
                    + "': GitHub issued an installation token that expires within " + RENEW_BEFORE_SECONDS
                    + " seconds; check the clock of this host");
        }
        synchronized (this) {
            cached = token;
            expiresAt = parsed;
        }
        return token;
    }
}
