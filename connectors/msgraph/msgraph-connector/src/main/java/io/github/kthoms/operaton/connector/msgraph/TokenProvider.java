/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import io.github.kthoms.operaton.connector.msgraph.internal.Codes;
import io.github.kthoms.operaton.connector.msgraph.internal.Json;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gets and caches the access token of one account from the Entra ID token endpoint, with plain
 * OAuth 2.0: the client credentials grant (secret, or a signed JWT assertion for a certificate) or,
 * for delegated access, the refresh token grant. Protocol: {@code
 * https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-client-creds-grant-flow} and
 * {@code .../v2-oauth2-auth-code-flow#refresh-the-access-token}.
 *
 * <p>Thread-safe: token acquisition is serialised, so concurrent jobs share one token request (a job
 * waits for it at most request-timeout and never past its own max-call-duration, and the request has a short
 * retry budget). A token is renewed five
 * minutes before it expires, or at half its lifetime when that is shorter. Tokens, secrets and assertions are never logged
 * and never part of an exception message.
 */
final class TokenProvider {

    private static final Logger LOG = LoggerFactory.getLogger(TokenProvider.class);
    private static final Duration EARLY_RENEWAL = Duration.ofMinutes(5);
    private static final int MAX_TOKEN_RESPONSE = 256 * 1024;
    /** The retry budget of a token request, which runs while other jobs wait for it. */
    private static final int TOKEN_MAX_RETRIES = 1;

    private static final Duration TOKEN_MAX_RETRY_WAIT = Duration.ofSeconds(10);

    record Cached(String token, Instant expiresAt) {
        /** Masks the secret: a record prints its components by default. */
        @Override
        public String toString() {
            return "Cached[token=***, expiresAt=" + expiresAt + "]";
        }
    }

    private final String account;
    private final GraphAccountConfig config;
    private final HttpCaller http;
    private final Clock clock;
    private final URI tokenEndpoint;
    private final CertificateCredential certificate;
    private final RefreshTokenStore store;
    private final Duration lockWait;
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicReference<Cached> cached = new AtomicReference<>();

    /** Guarded by {@link #lock}. */
    private String refreshToken;

    private boolean refreshTokenLoaded;

    TokenProvider(
            String account,
            GraphAccountConfig config,
            HttpCaller http,
            Clock clock,
            RefreshTokenStore store,
            Duration lockWait) {
        this.account = account;
        this.config = config;
        this.http = http;
        this.clock = clock;
        this.store = store;
        this.lockWait = lockWait;
        String authority = config.getAuthority().replaceAll("/+$", "");
        this.tokenEndpoint = URI.create(authority + "/" + encode(config.getTenantId()) + "/oauth2/v2.0/token");
        this.certificate = config.getCertificateKeystore() == null
                        || config.getCertificateKeystore().isBlank()
                ? null
                : CertificateCredential.load(account, config);
    }

    TokenProvider(String account, GraphAccountConfig config, HttpCaller http, Clock clock) {
        this(account, config, http, clock, new InMemoryRefreshTokenStore(), config.getRequestTimeout());
    }

    /**
     * A valid access token, requested when none is cached or the cached one is about to expire. Token
     * requests are serialised so concurrent jobs share one; a job waits for the request of another job at
     * most {@code lockWait} and never longer than the rest of its own {@code max-call-duration}, and then
     * fails, instead of blocking behind a slow token endpoint.
     */
    String token() {
        return token(new CallBudget(config.getMaxCallDuration(), config.getRequestTimeout()));
    }

    /** Like {@link #token()}, the token request counting against the budget of the call that needs the token. */
    String token(CallBudget budget) {
        Cached current = cached.get();
        if (current != null && clock.instant().isBefore(current.expiresAt())) {
            return current.token();
        }
        // never wait past the call's own max-call-duration, even when lockWait is longer than what is left of it
        Duration left = budget.max().minus(budget.elapsed());
        boolean budgetBound = left.compareTo(lockWait) < 0;
        Duration wait = budgetBound ? left : lockWait;
        boolean acquired;
        try {
            acquired = lock.tryLock(Math.max(wait.toNanos(), 0L), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GraphException(
                    "Interrupted while waiting for the access token of Microsoft Graph account '" + account + "'", e);
        }
        if (!acquired && budgetBound) {
            throw new GraphException("Microsoft Graph account '" + account
                    + "': waiting for the token request of another job would exceed max-call-duration "
                    + budget.max() + "; the job fails and the engine's retry cycle takes over");
        }
        if (!acquired) {
            throw new GraphException("Gave up after " + lockWait + " waiting for another job to get the access token"
                    + " of Microsoft Graph account '" + account + "': the token endpoint is slow or throttled");
        }
        try {
            current = cached.get();
            if (current != null && clock.instant().isBefore(current.expiresAt())) {
                return current.token();
            }
            return request(budget);
        } finally {
            lock.unlock();
        }
    }

    /** Drops {@code rejected} (a token Graph answered 401 to), unless a newer one was fetched meanwhile. */
    void invalidate(String rejected) {
        Cached current = cached.get();
        if (rejected != null && current != null && rejected.equals(current.token())) {
            cached.compareAndSet(current, null);
        }
    }

    /** Called with the lock held. */
    private String request(CallBudget budget) {
        if (config.delegated() && !refreshTokenLoaded) {
            loadRefreshToken();
            refreshTokenLoaded = true;
        }
        HttpCaller.Raw raw = tokenRequest(budget);
        if (!raw.successful()
                && refreshToken != null
                && "invalid_grant".equals(errorCode(raw))
                && !refreshToken.equals(config.getRefreshToken())) {
            LOG.warn(
                    "The stored refresh token of Microsoft Graph account '{}' was rejected (invalid_grant);"
                            + " trying the configured refresh-token",
                    account);
            refreshToken = config.getRefreshToken();
            store.save(account, new StoredRefreshToken(refreshToken, fingerprint()));
            raw = tokenRequest(budget);
        }
        String text = new String(raw.body(), StandardCharsets.UTF_8);
        if (!raw.successful()) {
            String code = errorCode(raw);
            if (refreshToken != null && "invalid_grant".equals(code)) {
                throw new GraphException("The refresh token of Microsoft Graph account '" + account
                        + "' was rejected by Entra ID (invalid_grant): it expired, was revoked, the user's"
                        + " sessions were reset, or a Conditional Access / MFA policy requires an interactive sign-in. Obtain a new refresh token for the user, set it as the account's"
                        + " refresh-token and, if a RefreshTokenStore keeps rotated tokens, remove the stored entry"
                        + " of this account");
            }
            throw new GraphException("Cannot get an access token for Microsoft Graph account '" + account
                    + "' (tenant " + config.getTenantId() + ", client " + config.getClientId() + "): HTTP "
                    + raw.status() + (code == null ? "" : ": " + code));
        }
        Map<String, Object> json;
        try {
            json = Json.readObject(text);
        } catch (GraphException e) {
            throw new GraphException(
                    "The token endpoint answered account '" + account + "' with a body that is not a JSON object", e);
        }
        // the rotated refresh token is saved before anything else can fail: the old one may now be dead
        if (refreshToken != null && json.get("refresh_token") instanceof String rotated && !rotated.isBlank()) {
            refreshToken = rotated;
            store.save(account, new StoredRefreshToken(rotated, fingerprint()));
        }
        Object token = json.get("access_token");
        if (!(token instanceof String value) || value.isBlank()) {
            throw new GraphException(
                    "The token response for Microsoft Graph account '" + account + "' has no access_token");
        }
        if (!(json.get("expires_in") instanceof Number n) || n.longValue() <= 0) {
            throw new GraphException(
                    "The token response for Microsoft Graph account '" + account + "' has no positive expires_in");
        }
        long seconds = n.longValue();
        // renew early, but never so early that a short-lived token is not cached at all
        Duration lifetime = Duration.ofSeconds(seconds);
        Duration early = lifetime.dividedBy(2).compareTo(EARLY_RENEWAL) < 0 ? lifetime.dividedBy(2) : EARLY_RENEWAL;
        cached.set(new Cached(value, clock.instant().plus(lifetime).minus(early)));
        return value;
    }

    private String fingerprint() {
        return StoredRefreshToken.fingerprint(config.getRefreshToken());
    }

    /** Picks the refresh token to start with: the stored one while it derives from the configured one. */
    private void loadRefreshToken() {
        Optional<StoredRefreshToken> stored = store.load(account);
        if (stored.isPresent() && fingerprint().equals(stored.get().sourceFingerprint())) {
            refreshToken = stored.get().token();
            LOG.info("Microsoft Graph account '{}': using the refresh token from the RefreshTokenStore", account);
            return;
        }
        refreshToken = config.getRefreshToken();
        if (stored.isPresent()) {
            LOG.info(
                    "Microsoft Graph account '{}': the configured refresh-token changed since the store entry was"
                            + " written; using the configured token and replacing the stored entry",
                    account);
            store.save(account, new StoredRefreshToken(refreshToken, fingerprint()));
        } else {
            LOG.info("Microsoft Graph account '{}': using the configured refresh-token (nothing stored)", account);
        }
    }

    private HttpCaller.Raw tokenRequest(CallBudget budget) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", config.getClientId());
        form.put("scope", config.getScope());
        if (refreshToken != null) {
            form.put("grant_type", "refresh_token");
            form.put("refresh_token", refreshToken);
        } else {
            form.put("grant_type", "client_credentials");
        }
        if (certificate != null) {
            form.put("client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer");
            form.put("client_assertion", certificate.assertion(tokenEndpoint.toString(), config.getClientId(), clock));
        } else if (config.getClientSecret() != null && !config.getClientSecret().isBlank()) {
            form.put("client_secret", config.getClientSecret());
        }
        StringBuilder body = new StringBuilder();
        form.forEach((k, v) -> {
            if (body.length() > 0) {
                body.append('&');
            }
            body.append(encode(k)).append('=').append(encode(v));
        });
        HttpRequest request = HttpRequest.newBuilder(tokenEndpoint)
                .timeout(config.getRequestTimeout())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        Duration wait = config.getMaxRetryWait().compareTo(TOKEN_MAX_RETRY_WAIT) < 0
                ? config.getMaxRetryWait()
                : TOKEN_MAX_RETRY_WAIT;
        return http.send(
                request, true, MAX_TOKEN_RESPONSE, Math.min(config.getMaxRetries(), TOKEN_MAX_RETRIES), wait, budget);
    }

    /** The OAuth error code of a failed token answer (a short identifier such as {@code invalid_client}), or null. */
    private String errorCode(HttpCaller.Raw raw) {
        if (raw.successful()) {
            return null;
        }
        try {
            Map<String, Object> json = Json.readObject(new String(raw.body(), StandardCharsets.UTF_8));
            return json.get("error") instanceof String s ? Codes.identifier(s) : null;
        } catch (GraphException notJson) {
            LOG.debug("The token error answer of account '{}' is not a JSON object", account);
            return null;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** The RSA key and certificate of the app registration, and the signing of the client assertion. */
    private static final class CertificateCredential {

        private final PrivateKey key;
        private final String x5tS256;
        private final String x5t;

        private CertificateCredential(PrivateKey key, X509Certificate certificate) throws GeneralSecurityException {
            this.key = key;
            byte[] der = certificate.getEncoded();
            Base64.Encoder url = Base64.getUrlEncoder().withoutPadding();
            this.x5tS256 =
                    url.encodeToString(MessageDigest.getInstance("SHA-256").digest(der));
            this.x5t = url.encodeToString(MessageDigest.getInstance("SHA-1").digest(der));
        }

        static CertificateCredential load(String account, GraphAccountConfig config) {
            String where = "Microsoft Graph account '" + account + "': certificate-keystore '"
                    + config.getCertificateKeystore() + "'";
            try (InputStream in = Files.newInputStream(Path.of(config.getCertificateKeystore()))) {
                KeyStore store = KeyStore.getInstance(config.getCertificateKeystoreType());
                char[] password = config.getCertificateKeystorePassword().toCharArray();
                store.load(in, password);
                String alias = config.getCertificateAlias();
                if (alias == null || alias.isBlank()) {
                    List<String> keys = Collections.list(store.aliases()).stream()
                            .filter(a -> {
                                try {
                                    return store.isKeyEntry(a);
                                } catch (java.security.KeyStoreException e) {
                                    throw new GraphException(
                                            where + " cannot be read ("
                                                    + e.getClass().getSimpleName() + ")",
                                            e);
                                }
                            })
                            .toList();
                    if (keys.size() != 1) {
                        throw new GraphException(where + " holds " + keys.size()
                                + " key entries; set certificate-alias to one of " + keys);
                    }
                    alias = keys.get(0);
                }
                if (!store.isKeyEntry(alias)) {
                    throw new GraphException(where + " has no key entry '" + alias + "'");
                }
                Certificate[] chain = store.getCertificateChain(alias);
                java.security.Key key = store.getKey(alias, password);
                if (chain == null || chain.length == 0 || !(chain[0] instanceof X509Certificate x509)) {
                    throw new GraphException(where + " entry '" + alias + "' has no X.509 certificate");
                }
                if (!(key instanceof PrivateKey privateKey) || !"RSA".equals(key.getAlgorithm())) {
                    throw new GraphException(where + " entry '" + alias + "' is not an RSA private key");
                }
                return new CertificateCredential(privateKey, x509);
            } catch (IOException | GeneralSecurityException e) {
                throw new GraphException(
                        where + " cannot be loaded (" + e.getClass().getSimpleName() + ")", e);
            }
        }

        /** A JWT bearer assertion signed with RS256, valid for ten minutes. */
        String assertion(String audience, String clientId, Clock clock) {
            Base64.Encoder url = Base64.getUrlEncoder().withoutPadding();
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", "RS256");
            header.put("typ", "JWT");
            header.put("x5t#S256", x5tS256);
            header.put("x5t", x5t);
            long now = clock.instant().getEpochSecond();
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("aud", audience);
            claims.put("iss", clientId);
            claims.put("sub", clientId);
            claims.put("jti", UUID.randomUUID().toString());
            claims.put("nbf", now);
            claims.put("exp", now + 600);
            String signingInput = url.encodeToString(Json.write(header).getBytes(StandardCharsets.UTF_8)) + "."
                    + url.encodeToString(Json.write(claims).getBytes(StandardCharsets.UTF_8));
            try {
                Signature signature = Signature.getInstance("SHA256withRSA");
                signature.initSign(key);
                signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
                return signingInput + "." + url.encodeToString(signature.sign());
            } catch (GeneralSecurityException e) {
                throw new GraphException(
                        "Cannot sign the client assertion (" + e.getClass().getSimpleName() + ")", e);
            }
        }
    }
}
