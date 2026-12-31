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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Supplies the Vault token of one connection. With {@code token} it is the configured token. With
 * {@code approle} it logs in at {@code POST /v1/auth/<auth-mount>/login} with the role id and the
 * secret id (<a href="https://developer.hashicorp.com/vault/api-docs/auth/approle#login-with-approle">API</a>),
 * keeps the client token and logs in again once four fifths of its lease have passed, or after
 * {@link #renewAfterRefusal(String, Instant)}, but only when the refused token itself is invalid. A
 * 403 is also what a policy that lacks the capability answers, and a new token has the same policy, so
 * the token is first checked with {@code GET auth/token/lookup-self} (a valid token is answered, an
 * expired, revoked or used-up one gets 403), and only an invalid token is replaced. The token that a login replaces is revoked ({@code POST auth/token/revoke-self}), so
 * a misconfigured process cannot pile up live tokens.
 *
 * <p>Thread-safe: the login is synchronized.
 */
final class VaultAuth {

    /** Ten years: caps an absurd lease so the clock arithmetic cannot overflow. */
    private static final long MAX_LEASE_SECONDS = 315_360_000L;

    private static final Logger LOG = LoggerFactory.getLogger(VaultAuth.class);

    private final String connection;
    private final VaultConnectionProperties config;
    private final VaultHttp http;
    private final LongSupplier nanoClock;

    /**
     * A token that a refusal replaced, and whose repeated request was refused again, is not replaced a second time
     * within this time: a role without the default policy cannot call {@code lookup-self} even with a valid token, so
     * the lookup would read every policy denial as an invalid token and every job would log in again.
     */
    private static final long REFUSAL_RELOGIN_BACKOFF_NANOS = 30_000_000_000L;

    private String loginToken;
    private long refreshAtNanos;
    private boolean repeatDenied;
    private long repeatDeniedAtNanos;

    VaultAuth(String connection, VaultConnectionProperties config, VaultHttp http, LongSupplier nanoClock) {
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
            String old = loginToken;
            login(deadline);
            repeatDenied = false;
            if (old != null) {
                revoke(old, deadline, true);
            }
        }
        return loginToken;
    }

    /**
     * Called when Vault answered 403 to {@code refused}. Logs in again only when that token is invalid.
     *
     * @return the new token to repeat the request with, or {@code null} when the 403 is a denial by policy and must be reported as it is
     */
    synchronized String renewAfterRefusal(String refused, Instant deadline) {
        if (!config.isAppRole() || refused == null || loginToken == null) {
            return null;
        }
        if (!refused.equals(loginToken)) {
            // another thread has logged in since the request was sent
            return loginToken;
        }
        if (repeatDenied && nanoClock.getAsLong() - repeatDeniedAtNanos < REFUSAL_RELOGIN_BACKOFF_NANOS) {
            LOG.debug(
                    "Vault connection '{}': 403 again for a token that a refusal gave less than 30 s ago;"
                            + " treated as a policy denial, not logging in again",
                    connection);
            return null;
        }
        if (!tokenIsInvalid(refused, deadline)) {
            LOG.debug(
                    "Vault connection '{}': 403, but the token is valid (a policy denial); not logging in again",
                    connection);
            return null;
        }
        login(deadline);
        repeatDenied = false;
        revoke(refused, deadline, false);
        return loginToken;
    }

    /**
     * Tells how the request that was repeated with the token from {@link #renewAfterRefusal} was answered: a 403
     * again means the first refusal was a policy denial that the token lookup could not tell apart (the role may not
     * call {@code lookup-self}), so the next refusals within the back-off are not answered with another login.
     */
    synchronized void repeatAnswered(String token, boolean denied) {
        if (token != null && token.equals(loginToken)) {
            repeatDenied = denied;
            repeatDeniedAtNanos = nanoClock.getAsLong();
        }
    }

    /** {@code GET auth/token/lookup-self}: 403 means the token itself is invalid; any other failure is not proof. */
    private boolean tokenIsInvalid(String token, Instant deadline) {
        String what = "token lookup at auth/token/lookup-self";
        VaultHttp.Answer answer = http.send("GET", "v1/auth/token/lookup-self", null, token, what, deadline, false);
        if (answer.status() == 403) {
            return true;
        }
        if (!answer.ok()) {
            LOG.warn(
                    "Vault connection '{}': {} answered HTTP {}; the 403 is treated as a policy denial",
                    connection,
                    what,
                    answer.status());
        }
        return false;
    }

    /**
     * {@code POST auth/token/revoke-self} for the token a login replaced. A failure never fails the call: a
     * token that expired cannot be revoked (403) and one that was left is cleaned up by its TTL.
     */
    private void revoke(String token, Instant deadline, boolean expectedValid) {
        String what = "token revocation at auth/token/revoke-self";
        try {
            VaultHttp.Answer answer = http.send("POST", "v1/auth/token/revoke-self", null, token, what, deadline, true);
            if (!answer.ok()) {
                if (expectedValid) {
                    LOG.warn(
                            "Vault connection '{}': {} answered HTTP {}; the replaced token stays until it expires",
                            connection,
                            what,
                            answer.status());
                } else {
                    LOG.debug(
                            "Vault connection '{}': {} answered HTTP {} (the token was invalid)",
                            connection,
                            what,
                            answer.status());
                }
            }
        } catch (VaultConnectorException e) {
            LOG.warn(
                    "Vault connection '{}': {} failed, the replaced token stays until it expires: {}",
                    connection,
                    what,
                    e.getMessage());
        }
    }

    private void login(Instant deadline) {
        VaultConnectionProperties.AppRole approle = config.getApprole();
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
            throw new VaultConnectorException(where + " has no auth.client_token");
        }
        if (lease == null || !lease.canConvertToLong() || lease.asLong() < 0) {
            throw new VaultConnectorException(where + " has no valid auth.lease_duration");
        }
        long leaseSeconds = Math.min(lease.asLong(), MAX_LEASE_SECONDS);
        long now = nanoClock.getAsLong();
        // lease 0: the token does not expire; it is replaced only after a 403
        refreshAtNanos = leaseSeconds == 0 ? now + Long.MAX_VALUE / 2 : now + leaseSeconds * 800_000_000L;
        loginToken = clientToken.asText();
    }
}
