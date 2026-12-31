/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.Algorithm;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWSAlgorithm;
import io.github.kthoms.operaton.connector.jwt.JwtConnectorException;
import io.github.kthoms.operaton.connector.jwt.JwtKeyConfig;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One named key after validation: its key material or JWK set, the allowed algorithms and the claims
 * checks. Built once at startup, so a bad configuration stops the engine; immutable afterwards (the JWK
 * set cache is thread-safe).
 */
public final class ResolvedKey {

    private static final Logger LOG = LoggerFactory.getLogger(ResolvedKey.class);
    private static final String PREFIX = "operaton.extensions.connector.jwt.keys.";

    private final String name;
    private final KeyMaterial material;
    private final JwksSource jwks;
    private final String keyId;
    private final Set<JWSAlgorithm> jwsAlgorithms;
    private final Set<JWEAlgorithm> jweAlgorithms;
    private final Set<EncryptionMethod> encryptionMethods;
    private final String issuer;
    private final Set<String> audience;
    private final boolean allowAnyAudience;
    private final Set<String> allowedTypes;
    private final boolean requireExpiration;
    private final Duration clockSkew;
    private final Duration tokenLifetime;
    private final Duration maxTokenLifetime;

    private ResolvedKey(String name, JwtKeyConfig config, KeyMaterial material, JwksSource jwks, Algs algs) {
        this.name = name;
        this.material = material;
        this.jwks = jwks;
        this.keyId = config.getKeyId() != null ? config.getKeyId() : material == null ? null : material.keyId();
        this.jwsAlgorithms = Collections.unmodifiableSet(algs.jws);
        this.jweAlgorithms = Collections.unmodifiableSet(algs.jwe);
        this.encryptionMethods = Collections.unmodifiableSet(algs.enc);
        this.issuer = config.getIssuer();
        this.audience = Collections.unmodifiableSet(new LinkedHashSet<>(trimmed(config.getAudience())));
        this.allowAnyAudience = config.isAllowAnyAudience();
        this.allowedTypes = Collections.unmodifiableSet(new LinkedHashSet<>(trimmed(config.getAllowedTypes())));
        this.requireExpiration = config.isRequireExpiration();
        this.clockSkew = config.getClockSkew();
        this.tokenLifetime = config.getTokenLifetime();
        this.maxTokenLifetime = config.getMaxTokenLifetime();
    }

    /**
     * Validates {@code config} (a snapshot the caller does not change afterwards) and parses its key.
     *
     * @throws JwtConnectorException naming the property and the expected form; never the key material
     */
    public static ResolvedKey of(String name, JwtKeyConfig config, Clock clock) {
        String at = PREFIX + name + ".";
        int sources = (config.getJwk() != null ? 1 : 0)
                + (config.getPem() != null ? 1 : 0)
                + (config.getSecret() != null ? 1 : 0)
                + (config.getJwksUrl() != null ? 1 : 0);
        if (sources != 1) {
            throw new JwtConnectorException("JWT key '" + name + "' needs exactly one of " + at + "jwk, " + at + "pem, "
                    + at + "secret and " + at + "jwks-url; " + sources + " are set");
        }
        requireBetween(at + "clock-skew", config.getClockSkew(), Duration.ZERO, JwtKeyConfig.MAX_CLOCK_SKEW);
        requireBetween(
                at + "max-token-lifetime",
                config.getMaxTokenLifetime(),
                Duration.ofSeconds(1),
                JwtKeyConfig.LIMIT_MAX_TOKEN_LIFETIME);
        requireBetween(
                at + "token-lifetime", config.getTokenLifetime(), Duration.ofSeconds(1), config.getMaxTokenLifetime());
        requireBetween(
                at + "request-timeout",
                config.getRequestTimeout(),
                Duration.ofSeconds(1),
                JwtKeyConfig.MAX_REQUEST_TIMEOUT);
        requireBetween(
                at + "jwks-cache-ttl",
                config.getJwksCacheTtl(),
                Duration.ofSeconds(1),
                JwtKeyConfig.MAX_JWKS_CACHE_TTL);
        requireBetween(
                at + "jwks-refresh-min-interval",
                config.getJwksRefreshMinInterval(),
                Duration.ofSeconds(1),
                config.getJwksCacheTtl());
        if (config.getIssuer() != null && config.getIssuer().length() > 2048) {
            throw new JwtConnectorException(at + "issuer is longer than 2048 characters");
        }
        Algs algs = Algs.parse(at, config);

        if (config.getJwksUrl() != null) {
            for (Algorithm alg : algs.all()) {
                if (Algorithms.SYMMETRIC.contains(alg)) {
                    throw new JwtConnectorException(at + "algorithms: " + alg.getName()
                            + " is symmetric and cannot be used with a JWK set, whose keys are public");
                }
            }
            URI uri = jwksUri(at, config);
            requireIssuerAndAudience(name, at, config, algs);
            JwksSource source = new JwksSource(
                    name,
                    uri,
                    config.getRequestTimeout(),
                    config.getJwksCacheTtl(),
                    config.getJwksRefreshMinInterval(),
                    clock);
            return new ResolvedKey(name, config, null, source, algs);
        }

        if (config.isAllowAnyAudience() && !trimmed(config.getAudience()).isEmpty()) {
            throw new JwtConnectorException(at + "allow-any-audience is set together with " + at + "audience");
        }
        if (config.isAllowAnyAudience()) {
            LOG.warn("{}allow-any-audience is set: key '{}' accepts a token for any audience", PREFIX, name);
        }
        KeyMaterial material;
        try {
            material = config.getJwk() != null
                    ? KeyMaterial.fromJwk(config.getJwk())
                    : config.getPem() != null
                            ? KeyMaterial.fromPem(config.getPem(), clock.instant())
                            : KeyMaterial.fromSecret(config.getSecret());
        } catch (IllegalArgumentException e) {
            throw new JwtConnectorException("JWT key '" + name + "': " + e.getMessage(), e);
        }
        for (Algorithm alg : algs.all()) {
            String reason = Algorithms.incompatibility(alg, material.facts(), algs.enc);
            if (reason != null) {
                throw new JwtConnectorException(at + "algorithms: " + reason + "; the key is "
                        + material.facts().describe());
            }
        }
        return new ResolvedKey(name, config, material, null, algs);
    }

    /**
     * A JWK set is often the set of a whole identity provider, shared by all its applications: a token
     * issued for another application verifies against it. A key that verifies therefore needs the issuer
     * and the audience, or an explicit opt-out for each.
     */
    private static void requireIssuerAndAudience(String name, String at, JwtKeyConfig config, Algs algs) {
        if (algs.jws.isEmpty()) {
            return; // encryption only: no token is verified with this key
        }
        if (config.isAllowAnyIssuer() && config.getIssuer() != null) {
            throw new JwtConnectorException(at + "allow-any-issuer is set together with " + at + "issuer");
        }
        if (config.isAllowAnyAudience() && !trimmed(config.getAudience()).isEmpty()) {
            throw new JwtConnectorException(at + "allow-any-audience is set together with " + at + "audience");
        }
        if (config.getIssuer() == null) {
            if (!config.isAllowAnyIssuer()) {
                throw new JwtConnectorException(at + "issuer is required with jwks-url: a JWK set is often shared by"
                        + " every application of an identity provider, and without it a token issued for another"
                        + " party passes. Set it, or set " + at + "allow-any-issuer=true to accept any issuer");
            }
            LOG.warn("{}allow-any-issuer is set: key '{}' accepts a token of any issuer", PREFIX, name);
        }
        if (trimmed(config.getAudience()).isEmpty()) {
            if (!config.isAllowAnyAudience()) {
                throw new JwtConnectorException(at + "audience is required with jwks-url: a JWK set is often shared"
                        + " by every application of an identity provider, and without it a token issued for another"
                        + " application passes. Set it, or set " + at
                        + "allow-any-audience=true to accept any audience");
            }
            LOG.warn("{}allow-any-audience is set: key '{}' accepts a token for any audience", PREFIX, name);
        }
    }

    private static URI jwksUri(String at, JwtKeyConfig config) {
        URI uri;
        try {
            uri = new URI(config.getJwksUrl());
        } catch (URISyntaxException e) {
            throw new JwtConnectorException(at + "jwks-url is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!uri.isAbsolute() || uri.getHost() == null) {
            throw new JwtConnectorException(at + "jwks-url must be an absolute https URL with a host");
        }
        if (uri.getRawUserInfo() != null) {
            throw new JwtConnectorException(at + "jwks-url must not contain user info");
        }
        if (uri.getRawFragment() != null) {
            throw new JwtConnectorException(at + "jwks-url must not contain a fragment");
        }
        if (scheme.equals("http")) {
            if (!config.isAllowInsecureHttp()) {
                throw new JwtConnectorException(at + "jwks-url must be https; http is accepted only with " + at
                        + "allow-insecure-http=true (for tests: keys fetched without TLS can be replaced in transit)");
            }
            LOG.warn(
                    "{}allow-insecure-http is set: the JWK set of key '{}' is fetched over plain http; use it only in tests",
                    PREFIX,
                    at.substring(PREFIX.length(), at.length() - 1));
        } else if (!scheme.equals("https")) {
            throw new JwtConnectorException(at + "jwks-url must be an https URL");
        }
        return uri;
    }

    private static void requireBetween(String property, Duration value, Duration min, Duration max) {
        if (value == null) {
            throw new JwtConnectorException(property + " is required");
        }
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new JwtConnectorException(property + " must be between " + min + " and " + max + ", was " + value);
        }
    }

    private static List<String> trimmed(List<String> values) {
        return values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(String::trim)
                .toList();
    }

    public String name() {
        return name;
    }

    KeyMaterial material() {
        return material;
    }

    JwksSource jwks() {
        return jwks;
    }

    String keyId() {
        return keyId;
    }

    Set<JWSAlgorithm> jwsAlgorithms() {
        return jwsAlgorithms;
    }

    Set<JWEAlgorithm> jweAlgorithms() {
        return jweAlgorithms;
    }

    Set<EncryptionMethod> encryptionMethods() {
        return encryptionMethods;
    }

    String issuer() {
        return issuer;
    }

    Set<String> audience() {
        return audience;
    }

    boolean allowAnyAudience() {
        return allowAnyAudience;
    }

    Set<String> allowedTypes() {
        return allowedTypes;
    }

    boolean requireExpiration() {
        return requireExpiration;
    }

    Duration clockSkew() {
        return clockSkew;
    }

    Duration tokenLifetime() {
        return tokenLifetime;
    }

    Duration maxTokenLifetime() {
        return maxTokenLifetime;
    }

    /** The parsed algorithm lists of one key. */
    private record Algs(Set<JWSAlgorithm> jws, Set<JWEAlgorithm> jwe, Set<EncryptionMethod> enc) {

        Set<Algorithm> all() {
            Set<Algorithm> all = new LinkedHashSet<>(jws);
            all.addAll(jwe);
            return all;
        }

        static Algs parse(String at, JwtKeyConfig config) {
            Set<JWSAlgorithm> jws = new LinkedHashSet<>();
            Set<JWEAlgorithm> jwe = new LinkedHashSet<>();
            Set<EncryptionMethod> enc = new LinkedHashSet<>();
            for (String raw : config.getAlgorithms()) {
                String alg = raw == null ? "" : raw.trim();
                String refused = Algorithms.REFUSED.get(alg);
                if (refused == null && alg.equalsIgnoreCase("none")) {
                    refused = Algorithms.REFUSED.get("none");
                }
                if (refused != null) {
                    throw new JwtConnectorException(at + "algorithms: " + alg + " is refused: " + refused);
                }
                if (Algorithms.JWS.containsKey(alg)) {
                    jws.add(Algorithms.JWS.get(alg));
                } else if (Algorithms.JWE.containsKey(alg)) {
                    jwe.add(Algorithms.JWE.get(alg));
                } else {
                    throw new JwtConnectorException(at + "algorithms: unknown algorithm '" + alg + "'; supported: "
                            + Algorithms.JWS.keySet() + " (JWS) and " + Algorithms.JWE.keySet() + " (JWE)");
                }
            }
            if (jws.isEmpty() && jwe.isEmpty()) {
                throw new JwtConnectorException(at + "algorithms is required: list the JWS and JWE algorithms the key"
                        + " may be used with (for example RS256)");
            }
            for (String raw : config.getEncryptionMethods()) {
                String method = raw == null ? "" : raw.trim();
                String refused = Algorithms.REFUSED.get(method);
                if (refused != null) {
                    throw new JwtConnectorException(at + "encryption-methods: " + method + " is refused: " + refused);
                }
                EncryptionMethod parsed = Algorithms.ENC.get(method);
                if (parsed == null) {
                    throw new JwtConnectorException(at + "encryption-methods: unknown method '" + method
                            + "'; supported: " + Algorithms.ENC.keySet());
                }
                enc.add(parsed);
            }
            if (!jwe.isEmpty() && enc.isEmpty()) {
                throw new JwtConnectorException(at + "encryption-methods is required with the JWE algorithms " + jwe
                        + " (for example A256GCM)");
            }
            if (jwe.isEmpty() && !enc.isEmpty()) {
                throw new JwtConnectorException(
                        at + "encryption-methods is set, but algorithms lists no JWE algorithm to use them with");
            }
            return new Algs(jws, jwe, enc);
        }
    }
}
