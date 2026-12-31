/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Supplies the Vault token of one connection. With {@code token} it is the configured token. With
 * {@code approle} it logs in at {@code POST /v1/auth/<auth-mount>/login} with the role id and the
 * secret id (<a href="https://developer.hashicorp.com/vault/api-docs/auth/approle#login-with-approle">API</a>),
 * keeps the client token and logs in again once four fifths of its lease have passed, or at once
 * after {@link #invalidate(String)} (the client calls it when Vault answers 403 to the token).
 *
 * <p>Thread-safe: the login is synchronized.
 */
final class VaultAuth {

    /** Ten years: caps an absurd lease so the clock arithmetic cannot overflow. */
    private static final long MAX_LEASE_SECONDS = 315_360_000L;

    private final String connection;
    private final VaultConnectionConfig config;
    private final VaultHttp http;
    private final LongSupplier nanoClock;

    private String loginToken;
    private long refreshAtNanos;

    VaultAuth(String connection, VaultConnectionConfig config, VaultHttp http, LongSupplier nanoClock) {
        this.connection = connection;
        this.config = config;
        this.http = http;
        this.nanoClock = nanoClock;
    }

    /** Whether a 403 can be cured by a new login. */
    boolean canRenew() {
        return config.isAppRole();
    }

    /** The token for the next request; logs in first when needed. */
    synchronized String token(Instant deadline) {
        if (!config.isAppRole()) {
            return config.getToken();
        }
        if (loginToken == null || nanoClock.getAsLong() - refreshAtNanos >= 0) {
            login(deadline);
        }
        return loginToken;
    }

    /** Drops the token Vault refused; a token another thread obtained in the meantime is kept. */
    synchronized void invalidate(String refused) {
        if (refused != null && refused.equals(loginToken)) {
            loginToken = null;
        }
    }

    private void login(Instant deadline) {
        VaultConnectionConfig.AppRole approle = config.getApprole();
        Map<String, String> body = new LinkedHashMap<>();
        body.put("role_id", approle.getRoleId());
        body.put("secret_id", approle.getSecretId());
        String what = "AppRole login at auth/" + approle.getAuthMount();
        VaultHttp.Answer answer =
                http.send("POST", "v1/auth/" + approle.getAuthMount() + "/login", body, null, what, deadline, false);
        if (!answer.ok()) {
            throw http.failure(what, answer);
        }
        JsonNode auth = answer.body() == null ? null : answer.body().path("auth");
        JsonNode clientToken = auth == null ? null : auth.path("client_token");
        JsonNode lease = auth == null ? null : auth.path("lease_duration");
        String where = "Vault " + what + " (connection '" + connection + "'): the answer";
        if (clientToken == null
                || !clientToken.isTextual()
                || clientToken.asText().isEmpty()) {
            throw new VaultException(where + " has no auth.client_token");
        }
        if (lease == null || !lease.canConvertToLong() || lease.asLong() < 0) {
            throw new VaultException(where + " has no valid auth.lease_duration");
        }
        long leaseSeconds = Math.min(lease.asLong(), MAX_LEASE_SECONDS);
        long now = nanoClock.getAsLong();
        // lease 0: the token does not expire; it is replaced only after a 403
        refreshAtNanos = leaseSeconds == 0 ? now + Long.MAX_VALUE / 2 : now + leaseSeconds * 800_000_000L;
        loginToken = clientToken.asText();
    }
}
