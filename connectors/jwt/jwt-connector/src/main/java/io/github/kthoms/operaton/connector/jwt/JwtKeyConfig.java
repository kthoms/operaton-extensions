/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Configuration of one named key: where the key material comes from (exactly one of {@code jwk},
 * {@code pem}, {@code secret} and {@code jwks-url}), which algorithms it may be used with, and the
 * claims checks applied when a token is verified or decrypted with it. A plain mutable bean so it
 * binds from Spring Boot properties, XML or code; {@link JwtKeyRegistry} validates a copy at startup
 * and never reads the bean again.
 *
 * <p>Key material is only ever read from configuration, never from a process variable, and it does
 * not appear in {@link #toString()}, logs or exception messages.
 */
public class JwtKeyConfig {

    /** Default for {@link #getClockSkew()}. */
    public static final Duration DEFAULT_CLOCK_SKEW = Duration.ofSeconds(60);
    /** Largest accepted {@link #getClockSkew()}. */
    public static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(10);
    /** Default for {@link #getTokenLifetime()}. */
    public static final Duration DEFAULT_TOKEN_LIFETIME = Duration.ofMinutes(5);
    /** Default for {@link #getMaxTokenLifetime()}. */
    public static final Duration DEFAULT_MAX_TOKEN_LIFETIME = Duration.ofHours(24);
    /** Largest accepted {@link #getMaxTokenLifetime()}. */
    public static final Duration LIMIT_MAX_TOKEN_LIFETIME = Duration.ofDays(366);
    /** Default for {@link #getRequestTimeout()}. */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** Largest accepted {@link #getRequestTimeout()}. */
    public static final Duration MAX_REQUEST_TIMEOUT = Duration.ofMinutes(2);
    /** Default for {@link #getJwksCacheTtl()}. */
    public static final Duration DEFAULT_JWKS_CACHE_TTL = Duration.ofMinutes(5);
    /** Largest accepted {@link #getJwksCacheTtl()}. */
    public static final Duration MAX_JWKS_CACHE_TTL = Duration.ofHours(24);
    /** Default for {@link #getJwksRefreshMinInterval()}. */
    public static final Duration DEFAULT_JWKS_REFRESH_MIN_INTERVAL = Duration.ofSeconds(30);

    private String jwk;
    private String pem;
    private String secret;
    private String jwksUrl;
    private String keyId;
    private List<String> algorithms = new ArrayList<>();
    private List<String> encryptionMethods = new ArrayList<>();
    private String issuer;
    private List<String> audience = new ArrayList<>();
    private List<String> allowedTypes = new ArrayList<>();
    private boolean requireExpiration = true;
    private Duration clockSkew = DEFAULT_CLOCK_SKEW;
    private Duration tokenLifetime = DEFAULT_TOKEN_LIFETIME;
    private Duration maxTokenLifetime = DEFAULT_MAX_TOKEN_LIFETIME;
    private Duration requestTimeout = DEFAULT_REQUEST_TIMEOUT;
    private Duration jwksCacheTtl = DEFAULT_JWKS_CACHE_TTL;
    private Duration jwksRefreshMinInterval = DEFAULT_JWKS_REFRESH_MIN_INTERVAL;
    private boolean allowInsecureHttp;
    private boolean allowAnyIssuer;
    private boolean allowAnyAudience;

    /** A JSON Web Key (RFC 7517) as JSON text: RSA, EC (P-256, P-384, P-521), oct or OKP Ed25519; a secret when private. */
    public String getJwk() {
        return jwk;
    }

    public void setJwk(String jwk) {
        this.jwk = blankToNull(jwk);
    }

    /**
     * PEM text with a PKCS#8 private key ({@code PRIVATE KEY}), an X.509 public key ({@code PUBLIC KEY})
     * or certificate ({@code CERTIFICATE}), or a private key followed by its public key or certificate;
     * RSA, EC or Ed25519. A secret when it holds a private key.
     */
    public String getPem() {
        return pem;
    }

    public void setPem(String pem) {
        this.pem = blankToNull(pem);
    }

    /** A shared secret (UTF-8 text) for HMAC signatures and symmetric encryption; a secret. */
    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret == null || secret.isBlank()
                ? null
                : secret; // used exactly as configured: whitespace is part of a secret
    }

    /** The {@code https} URL of a JWK set (verification and encryption only). */
    public String getJwksUrl() {
        return jwksUrl;
    }

    public void setJwksUrl(String jwksUrl) {
        this.jwksUrl = blankToNull(jwksUrl);
    }

    /**
     * The key id: written as {@code kid} into the header of tokens signed or encrypted with a local key,
     * required to match a token's {@code kid} on verification when the token has one, and selecting the
     * recipient key of a JWK set for encryption. Default: the {@code kid} of the JWK, if any.
     */
    public String getKeyId() {
        return keyId;
    }

    public void setKeyId(String keyId) {
        this.keyId = blankToNull(keyId);
    }

    /** The JWS and JWE algorithms the key may be used with; required, {@code none} is refused. */
    public List<String> getAlgorithms() {
        return algorithms;
    }

    public void setAlgorithms(List<String> algorithms) {
        this.algorithms = algorithms == null ? new ArrayList<>() : new ArrayList<>(algorithms);
    }

    /** The JWE content encryption methods ({@code enc}); required when {@link #getAlgorithms()} has a JWE algorithm. */
    public List<String> getEncryptionMethods() {
        return encryptionMethods;
    }

    public void setEncryptionMethods(List<String> encryptionMethods) {
        this.encryptionMethods = encryptionMethods == null ? new ArrayList<>() : new ArrayList<>(encryptionMethods);
    }

    /**
     * The issuer: required {@code iss} on verification and decryption, default {@code iss} when signing.
     * Required for a {@code jwks-url} key that verifies (unless {@code allow-any-issuer}); recommended for
     * every other key.
     */
    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = blankToNull(issuer);
    }

    /**
     * The accepted audiences on verification (one must be in {@code aud}), the only audiences a signed
     * token may name, and the default {@code aud} when signing. Required for a {@code jwks-url} key that
     * verifies (unless {@code allow-any-audience}); recommended for every other key.
     */
    public List<String> getAudience() {
        return audience;
    }

    public void setAudience(List<String> audience) {
        this.audience = audience == null ? new ArrayList<>() : new ArrayList<>(audience);
    }

    /** The accepted header {@code typ} values on verification; default: absent or {@code JWT}. */
    public List<String> getAllowedTypes() {
        return allowedTypes;
    }

    public void setAllowedTypes(List<String> allowedTypes) {
        this.allowedTypes = allowedTypes == null ? new ArrayList<>() : new ArrayList<>(allowedTypes);
    }

    /** Whether a verified or decrypted token must carry {@code exp}; default {@code true}. */
    public boolean isRequireExpiration() {
        return requireExpiration;
    }

    public void setRequireExpiration(boolean requireExpiration) {
        this.requireExpiration = requireExpiration;
    }

    /** Tolerance for {@code exp} and {@code nbf}; default 60 s, 0 to 10 minutes. */
    public Duration getClockSkew() {
        return clockSkew;
    }

    public void setClockSkew(Duration clockSkew) {
        this.clockSkew = clockSkew;
    }

    /** {@code exp} of a token signed or encrypted without {@code exp} and {@code expiresIn}; default 5 minutes. */
    public Duration getTokenLifetime() {
        return tokenLifetime;
    }

    public void setTokenLifetime(Duration tokenLifetime) {
        this.tokenLifetime = tokenLifetime;
    }

    /** The longest lifetime of a token this key signs or encrypts; default 24 hours, at most 366 days. */
    public Duration getMaxTokenLifetime() {
        return maxTokenLifetime;
    }

    public void setMaxTokenLifetime(Duration maxTokenLifetime) {
        this.maxTokenLifetime = maxTokenLifetime;
    }

    /** Deadline of one JWKS request, connect and complete answer included; default 10 s, at most 2 minutes. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** How long a fetched JWK set is used before it is fetched again; default 5 minutes, 1 s to 24 hours. */
    public Duration getJwksCacheTtl() {
        return jwksCacheTtl;
    }

    public void setJwksCacheTtl(Duration jwksCacheTtl) {
        this.jwksCacheTtl = jwksCacheTtl;
    }

    /**
     * The shortest time between two fetches when a token names a {@code kid} the cached set does not
     * have (key rotation), counted from the last fetch attempt whether it succeeded or not; default 30 s,
     * 1 s to {@code jwks-cache-ttl}.
     */
    public Duration getJwksRefreshMinInterval() {
        return jwksRefreshMinInterval;
    }

    public void setJwksRefreshMinInterval(Duration jwksRefreshMinInterval) {
        this.jwksRefreshMinInterval = jwksRefreshMinInterval;
    }

    /** Whether {@code jwks-url} may be {@code http}; default {@code false}. Only for tests: keys fetched without TLS can be replaced in transit. */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /**
     * Whether a {@code jwks-url} key that verifies may go without {@link #getIssuer()}; default {@code
     * false}. A JWK set is often shared by every application of an identity provider: without an issuer
     * check a token the provider issued for another party passes. Ignored for other key sources.
     */
    public boolean isAllowAnyIssuer() {
        return allowAnyIssuer;
    }

    public void setAllowAnyIssuer(boolean allowAnyIssuer) {
        this.allowAnyIssuer = allowAnyIssuer;
    }

    /**
     * Whether a {@code jwks-url} key that verifies may go without {@link #getAudience()}; default {@code
     * false}. Without an audience check a token the identity provider issued for another application
     * passes. Ignored for other key sources.
     */
    public boolean isAllowAnyAudience() {
        return allowAnyAudience;
    }

    public void setAllowAnyAudience(boolean allowAnyAudience) {
        this.allowAnyAudience = allowAnyAudience;
    }

    /** A copy, so that a later change of this bean cannot bypass the startup validation. */
    public JwtKeyConfig copy() {
        JwtKeyConfig copy = new JwtKeyConfig();
        copy.jwk = jwk;
        copy.pem = pem;
        copy.secret = secret;
        copy.jwksUrl = jwksUrl;
        copy.keyId = keyId;
        copy.algorithms = new ArrayList<>(algorithms);
        copy.encryptionMethods = new ArrayList<>(encryptionMethods);
        copy.issuer = issuer;
        copy.audience = new ArrayList<>(audience);
        copy.allowedTypes = new ArrayList<>(allowedTypes);
        copy.requireExpiration = requireExpiration;
        copy.clockSkew = clockSkew;
        copy.tokenLifetime = tokenLifetime;
        copy.maxTokenLifetime = maxTokenLifetime;
        copy.requestTimeout = requestTimeout;
        copy.jwksCacheTtl = jwksCacheTtl;
        copy.jwksRefreshMinInterval = jwksRefreshMinInterval;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.allowAnyIssuer = allowAnyIssuer;
        copy.allowAnyAudience = allowAnyAudience;
        return copy;
    }

    /** Names the kind of key source and the algorithms; never the key material or the URL (its query may carry a secret). */
    @Override
    public String toString() {
        String source = jwksUrl != null
                ? "jwks-url=***"
                : jwk != null ? "jwk=***" : pem != null ? "pem=***" : secret != null ? "secret=***" : "no key";
        return "JwtKeyConfig{" + source + ", keyId=" + keyId + ", algorithms=" + algorithms + ", encryptionMethods="
                + encryptionMethods + ", issuer=" + issuer + ", audience=" + audience + "}";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
