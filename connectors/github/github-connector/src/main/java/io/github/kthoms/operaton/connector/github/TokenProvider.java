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

/**
 * The bearer token of one account: the configured token as is, or an installation token requested
 * with a signed JWT and renewed {@value #RENEW_BEFORE_SECONDS} seconds before it expires. Renewal is
 * synchronized so that concurrent job executor threads request one token, not many.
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

    synchronized String token(CallBudget budget) {
        if (key == null) {
            return cached;
        }
        Instant now = http.clock().instant();
        if (cached == null || expiresAt == null || !now.isBefore(expiresAt.minusSeconds(RENEW_BEFORE_SECONDS))) {
            request(now, budget);
        }
        return cached;
    }

    /** Forgets {@code rejected} so that the next {@link #token(CallBudget)} requests a new one; a newer token stays. */
    synchronized void invalidate(String rejected) {
        if (key != null && rejected != null && rejected.equals(cached)) {
            cached = null;
            expiresAt = null;
        }
    }

    private void request(Instant now, CallBudget budget) {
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
        cached = token;
        expiresAt = parsed;
    }
}
