/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Supplies the Vault token. With {@link VaultConfig.AuthMethod#TOKEN} it is the configured token, or the content of
 * the token file, read at the first use and again after {@link #invalidate(String)} (the provider calls it when Vault
 * answers 403), so a rotated token file (a Vault Agent sink) is picked up without a restart. With
 * {@link VaultConfig.AuthMethod#KUBERNETES} it logs in at {@code POST /v1/auth/<mount>/login} with the role and
 * the service account token read from {@code kubernetesJwtPath} (read again at every login, so a rotated projected
 * token is picked up), keeps the returned client token and logs in again once four fifths of its lease have passed,
 * or at once after {@link #invalidate(String)} (the provider calls it when Vault answers 403).
 *
 * <p>API: https://developer.hashicorp.com/vault/api-docs/auth/kubernetes#login
 *
 * <p>Thread-safe: the login is synchronized.
 */
final class VaultAuthenticator {

    /** The largest service account token file that is read. */
    static final int MAX_JWT_BYTES = 64 * 1024;

    private final VaultConfig config;
    private final VaultHttp http;
    private final LongSupplier nanoClock;

    private String loginToken;
    private long refreshAtNanos;

    VaultAuthenticator(VaultConfig config, VaultHttp http, LongSupplier nanoClock) {
        this.config = config;
        this.http = http;
        this.nanoClock = nanoClock;
    }

    /** Whether a 403 can be cured by a new login or by reading the token file again. */
    boolean canRenew() {
        return config.authMethod() == VaultConfig.AuthMethod.KUBERNETES || config.tokenFile() != null;
    }

    /**
     * The token for the next request.
     *
     * @return the Vault token
     */
    synchronized String token() {
        if (config.authMethod() == VaultConfig.AuthMethod.TOKEN) {
            if (config.tokenFile() == null) {
                return config.token();
            }
            if (loginToken == null) {
                loginToken = VaultTokenFile.read(config.tokenFile());
            }
            return loginToken;
        }
        if (loginToken == null || nanoClock.getAsLong() - refreshAtNanos >= 0) {
            login();
        }
        return loginToken;
    }

    /**
     * Drops the token that Vault refused, so that the next {@link #token()} logs in again (or reads the token file
     * again). A token another thread obtained in the meantime is kept.
     *
     * @param refused the token of the refused request
     */
    synchronized void invalidate(String refused) {
        if (refused.equals(loginToken)) {
            loginToken = null;
        }
    }

    private void login() {
        String role = config.kubernetesRole();
        String mount = config.kubernetesAuthMount();
        Map<String, String> body = new LinkedHashMap<>();
        body.put("role", role);
        body.put("jwt", readJwt());
        String what = "logging in with role '" + role + "' at auth/" + mount;
        VaultHttp.Answer answer = http.post("v1/auth/" + mount + "/login", body, what);
        if (answer.status() != 200) {
            throw new SecretsProviderException(
                    "Vault Kubernetes login failed: HTTP " + answer.status() + " for " + what + answer.errors());
        }
        JsonNode auth = answer.body() == null ? null : answer.body().path("auth");
        JsonNode clientToken = auth == null ? null : auth.path("client_token");
        JsonNode lease = auth == null ? null : auth.path("lease_duration");
        if (clientToken == null
                || !clientToken.isTextual()
                || clientToken.asText().isEmpty()) {
            throw new SecretsProviderException(
                    "Vault Kubernetes login: the answer to " + what + " has no auth.client_token");
        }
        if (lease == null || !lease.canConvertToLong() || lease.asLong() < 0) {
            throw new SecretsProviderException(
                    "Vault Kubernetes login: the answer to " + what + " has no valid auth.lease_duration");
        }
        // capped at ten years, so that an absurd lease cannot overflow the clock arithmetic
        long leaseSeconds = Math.min(lease.asLong(), 315_360_000L);
        long now = nanoClock.getAsLong();
        // lease 0 means the token does not expire; it is replaced only after a 403
        refreshAtNanos = leaseSeconds == 0 ? now + Long.MAX_VALUE / 2 : now + leaseSeconds * 800_000_000L;
        loginToken = clientToken.asText();
    }

    private String readJwt() {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(config.kubernetesJwtPath())) {
            bytes = in.readNBytes(MAX_JWT_BYTES + 1);
        } catch (IOException e) {
            throw new SecretsProviderException(
                    "Vault Kubernetes login: the service account token " + config.kubernetesJwtPath()
                            + " cannot be read",
                    e);
        }
        if (bytes.length > MAX_JWT_BYTES) {
            throw new SecretsProviderException("Vault Kubernetes login: the service account token "
                    + config.kubernetesJwtPath() + " is larger than " + MAX_JWT_BYTES + " bytes");
        }
        String jwt = new String(bytes, StandardCharsets.UTF_8).strip();
        if (jwt.isEmpty()) {
            throw new SecretsProviderException(
                    "Vault Kubernetes login: the service account token " + config.kubernetesJwtPath() + " is empty");
        }
        return jwt;
    }
}
