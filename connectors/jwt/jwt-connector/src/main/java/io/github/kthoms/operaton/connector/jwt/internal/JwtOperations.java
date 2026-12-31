/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEDecrypter;
import com.nimbusds.jose.JWEEncrypter;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.KeyLengthException;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.AESDecrypter;
import com.nimbusds.jose.crypto.AESEncrypter;
import com.nimbusds.jose.crypto.DirectDecrypter;
import com.nimbusds.jose.crypto.DirectEncrypter;
import com.nimbusds.jose.crypto.ECDHDecrypter;
import com.nimbusds.jose.crypto.ECDHEncrypter;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jose.crypto.RSADecrypter;
import com.nimbusds.jose.crypto.RSAEncrypter;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.EncryptedJWT;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import io.github.kthoms.operaton.connector.jwt.JwtConnectorException;
import io.github.kthoms.operaton.connector.jwt.JwtErrors;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The five operations. A token that fails a check is the BPMN error {@value JwtErrors#INVALID_TOKEN}
 * whose message starts with the reason; everything else that goes wrong (configuration, parameters,
 * the JWK set endpoint) is a {@link JwtConnectorException}. Messages never contain a token, a claim
 * value or key material. Stateless apart from the clock; thread-safe.
 */
public final class JwtOperations {

    private static final Logger LOG = LoggerFactory.getLogger(JwtOperations.class);

    /** The longest token accepted as input. */
    public static final int MAX_TOKEN_CHARS = 64 * 1024;

    /** The operation ids, as used in the connector ids {@code jwt-<operation>}. */
    public static final List<String> OPERATIONS = List.of("sign", "verify", "encrypt", "decrypt", "decode");

    static final Set<String> SIGN_PARAMS = Set.of("key", "claims", "algorithm", "expiresIn");
    static final Set<String> VERIFY_PARAMS = Set.of("key", "jwt", "issuer", "audience", "requiredClaims");
    static final Set<String> ENCRYPT_PARAMS =
            Set.of("key", "claims", "jwt", "algorithm", "encryptionMethod", "expiresIn");
    static final Set<String> DECRYPT_PARAMS = Set.of("key", "jwt", "issuer", "audience", "requiredClaims");
    static final Set<String> DECODE_PARAMS = Set.of("jwt");

    private final Clock clock;

    public JwtOperations(Clock clock) {
        this.clock = clock;
    }

    /** Whether the operation selects a key ({@code decode} does not). */
    public static boolean needsKey(String operation) {
        return !"decode".equals(operation);
    }

    /** The parameter names of an operation. */
    public static Set<String> parameters(String operation) {
        return switch (operation) {
            case "sign" -> SIGN_PARAMS;
            case "verify" -> VERIFY_PARAMS;
            case "encrypt" -> ENCRYPT_PARAMS;
            case "decrypt" -> DECRYPT_PARAMS;
            case "decode" -> DECODE_PARAMS;
            default ->
                throw new JwtConnectorException("Unknown JWT operation '" + operation + "'; known: " + OPERATIONS);
        };
    }

    /**
     * Runs one operation.
     *
     * @param key the key the call selected; {@code null} for {@code decode}
     * @param strict whether unknown parameters fail the call (connector) or are left alone (delegate)
     * @throws BpmnError {@value JwtErrors#INVALID_TOKEN} for a rejected token
     * @throws JwtConnectorException for everything else
     */
    public Map<String, Object> execute(String operation, ResolvedKey key, Map<String, Object> values, boolean strict) {
        Params params = new Params(values, "jwt-" + operation);
        if (strict) {
            params.requireKnown(parameters(operation));
        } else {
            parameters(operation);
            params.rejectCredentials();
        }
        return switch (operation) {
            case "sign" -> sign(key, params);
            case "verify" -> verify(key, params);
            case "encrypt" -> encrypt(key, params);
            case "decrypt" -> decrypt(key, params);
            case "decode" -> decode(params);
            default ->
                throw new JwtConnectorException("Unknown JWT operation '" + operation + "'; known: " + OPERATIONS);
        };
    }

    // ---------------------------------------------------------------- sign

    private Map<String, Object> sign(ResolvedKey key, Params params) {
        localMaterial(key, params.operation(), "sign");
        JWSAlgorithm alg = chooseJws(key, params);
        JWSSigner signer = signer(key, alg, params.operation());
        JWTClaimsSet claims = claims(key, params, params.object("claims"));
        JWSHeader header = new JWSHeader.Builder(alg)
                .type(JOSEObjectType.JWT)
                .keyID(key.keyId())
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException e) {
            throw new JwtConnectorException(
                    params.operation() + " with key '" + key.name() + "' and " + alg + " failed: "
                            + e.getClass().getSimpleName(),
                    e);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", jwt.serialize());
        result.put("algorithm", alg.getName());
        result.put("keyId", key.keyId());
        result.put("expiresAt", claims.getExpirationTime().toInstant().getEpochSecond());
        result.put("jwtId", claims.getJWTID());
        return result;
    }

    private JWSAlgorithm chooseJws(ResolvedKey key, Params params) {
        Set<JWSAlgorithm> allowed = key.jwsAlgorithms();
        if (allowed.isEmpty()) {
            throw new JwtConnectorException(params.operation() + ": key '" + key.name()
                    + "' allows no JWS algorithm (operaton.extensions.connector.jwt.keys." + key.name()
                    + ".algorithms)");
        }
        String requested = params.string("algorithm");
        if (requested == null) {
            if (allowed.size() == 1) {
                return allowed.iterator().next();
            }
            throw new JwtConnectorException(params.operation() + ": parameter 'algorithm' is required, key '"
                    + key.name() + "' allows " + names(allowed));
        }
        for (JWSAlgorithm alg : allowed) {
            if (alg.getName().equals(requested)) {
                return alg;
            }
        }
        throw new JwtConnectorException(params.operation() + ": parameter 'algorithm' names an algorithm key '"
                + key.name() + "' does not allow; allowed: " + names(allowed));
    }

    private static JWSSigner signer(ResolvedKey key, JWSAlgorithm alg, String operation) {
        KeyMaterial material = localMaterial(key, operation, "sign");
        try {
            if (alg.getName().startsWith("HS")) {
                return new MACSigner(material.secret());
            }
            PrivateKey privateKey = material.privateKey();
            if (privateKey == null) {
                throw new JwtConnectorException(operation + ": key '" + key.name()
                        + "' has no private key and cannot sign; configure a private key (jwk with \"d\", or a pem"
                        + " PRIVATE KEY)");
            }
            if (alg.getName().startsWith("ES")) {
                return new ECDSASigner((ECPrivateKey) privateKey);
            }
            if (Ed25519Jdk.ALGORITHMS.contains(alg)) {
                return Ed25519Jdk.signer(privateKey);
            }
            return new RSASSASigner(privateKey);
        } catch (JOSEException e) {
            throw new JwtConnectorException(
                    operation + ": key '" + key.name() + "' cannot sign with " + alg + ": "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    /** The claims of a token to issue: the given ones plus {@code iat}, {@code exp}, {@code jti} and the key's {@code iss}/{@code aud}. */
    private JWTClaimsSet claims(ResolvedKey key, Params params, Map<String, Object> given) {
        if (given == null) {
            throw new JwtConnectorException(params.operation() + ": parameter 'claims' is required");
        }
        Instant now = clock.instant();
        long nowSeconds = now.getEpochSecond();
        Duration expiresIn = params.duration("expiresIn");
        Map<String, Object> claims = new LinkedHashMap<>(given);
        claims.putIfAbsent("iat", nowSeconds);
        if (claims.containsKey("exp")) {
            if (expiresIn != null) {
                throw new JwtConnectorException(
                        params.operation() + ": give either the claim 'exp' or the parameter 'expiresIn', not both");
            }
        } else {
            Duration lifetime = expiresIn != null ? expiresIn : key.tokenLifetime();
            if (lifetime.compareTo(key.maxTokenLifetime()) > 0) {
                throw new JwtConnectorException(
                        params.operation() + ": parameter 'expiresIn' exceeds max-token-lifetime "
                                + key.maxTokenLifetime() + " of key '" + key.name() + "'");
            }
            claims.put("exp", nowSeconds + lifetime.getSeconds());
        }
        if (key.issuer() != null) {
            Object iss = claims.get("iss");
            if (iss == null) {
                claims.put("iss", key.issuer());
            } else if (!key.issuer().equals(iss)) {
                throw new JwtConnectorException(params.operation() + ": the claim 'iss' differs from the issuer"
                        + " configured for key '" + key.name() + "'; a key issues tokens only in its own name");
            }
        }
        if (!key.audience().isEmpty()) {
            if (!claims.containsKey("aud")) {
                claims.put(
                        "aud",
                        key.audience().size() == 1
                                ? key.audience().iterator().next()
                                : new ArrayList<>(key.audience()));
            } else {
                requireAudienceWithin(key, params, claims.get("aud"));
            }
        }
        claims.putIfAbsent("jti", UUID.randomUUID().toString());
        JWTClaimsSet set;
        try {
            set = JWTClaimsSet.parse(claims);
        } catch (ParseException e) {
            throw new JwtConnectorException(params.operation() + ": a registered claim has the wrong type"
                    + " (exp, nbf and iat are numbers of seconds since the epoch; iss, sub and jti are text; aud is"
                    + " text or a list of texts)");
        }
        Date exp = set.getExpirationTime();
        if (!exp.toInstant().isAfter(now)) {
            throw new JwtConnectorException(params.operation() + ": the claim 'exp' is not in the future");
        }
        if (Duration.between(now, exp.toInstant()).compareTo(key.maxTokenLifetime()) > 0) {
            throw new JwtConnectorException(params.operation() + ": the claim 'exp' is further away than"
                    + " max-token-lifetime " + key.maxTokenLifetime() + " of key '" + key.name() + "'");
        }
        return set;
    }

    /** Like {@code iss}, a call may narrow the configured audiences but never widen them. */
    private static void requireAudienceWithin(ResolvedKey key, Params params, Object given) {
        List<String> audiences = new ArrayList<>();
        if (given instanceof String single) {
            audiences.add(single);
        } else if (given instanceof Iterable<?> list) {
            for (Object entry : list) {
                if (!(entry instanceof String text)) {
                    throw new JwtConnectorException(
                            params.operation() + ": the claim 'aud' must be text or a list of" + " texts");
                }
                audiences.add(text);
            }
        } else {
            throw new JwtConnectorException(params.operation() + ": the claim 'aud' must be text or a list of texts");
        }
        if (audiences.isEmpty() || !key.audience().containsAll(audiences)) {
            throw new JwtConnectorException(params.operation() + ": the claim 'aud' names an audience that is not"
                    + " configured for key '" + key.name() + "'; a key issues tokens only for its own audiences "
                    + key.audience());
        }
    }

    // ---------------------------------------------------------------- verify

    private Map<String, Object> verify(ResolvedKey key, Params params) {
        String token = token(params);
        JWT parsed = parse(token);
        if (parsed instanceof PlainJWT) {
            throw invalid(JwtErrors.UNSECURED, "the token is unsecured (alg none)");
        }
        if (parsed instanceof EncryptedJWT) {
            throw invalid(JwtErrors.WRONG_FORM, "the token is encrypted (JWE); decrypt it with jwt-decrypt first");
        }
        SignedJWT signed = (SignedJWT) parsed;
        JWSHeader header = signed.getHeader();
        JWSAlgorithm alg = header.getAlgorithm();
        if (!key.jwsAlgorithms().contains(alg)) {
            throw invalid(
                    JwtErrors.ALGORITHM_NOT_ALLOWED,
                    "the token's algorithm is not allowed for key '" + key.name() + "'; allowed: "
                            + names(key.jwsAlgorithms()));
        }
        requireType(key, header.getType());
        if (header.getCriticalParams() != null && !header.getCriticalParams().isEmpty()) {
            throw invalid(JwtErrors.UNSUPPORTED_HEADER, "the header has critical parameters (crit), none is supported");
        }
        List<JWSVerifier> verifiers = verifiers(key, header, params.operation());
        boolean verified = false;
        for (JWSVerifier verifier : verifiers) {
            try {
                if (signed.verify(verifier)) {
                    verified = true;
                    break;
                }
            } catch (JOSEException e) {
                throw new JwtConnectorException(
                        params.operation() + " with key '" + key.name() + "' failed: "
                                + e.getClass().getSimpleName(),
                        e);
            }
        }
        if (!verified) {
            throw invalid(JwtErrors.BAD_SIGNATURE, "the signature does not verify with key '" + key.name() + "'");
        }
        JWTClaimsSet claims = claimsOf(signed);
        checkClaims(key, claims, params);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("verified", true);
        result.put("algorithm", alg.getName());
        result.put("keyId", header.getKeyID());
        describeClaims(claims, result);
        result.put("headerJson", JSONObjectUtils.toJSONString(header.toJSONObject()));
        return result;
    }

    private List<JWSVerifier> verifiers(ResolvedKey key, JWSHeader header, String operation) {
        JWSAlgorithm alg = header.getAlgorithm();
        String kid = header.getKeyID();
        if (key.material() != null) {
            if (key.keyId() != null && kid != null && !key.keyId().equals(kid)) {
                throw invalid(JwtErrors.UNKNOWN_KEY, "the token's kid does not match key '" + key.name() + "'");
            }
            try {
                if (alg.getName().startsWith("HS")) {
                    return List.of(new MACVerifier(key.material().secret()));
                }
            } catch (JOSEException e) {
                throw new JwtConnectorException(
                        operation + ": key '" + key.name() + "' cannot verify " + alg + ": "
                                + e.getClass().getSimpleName(),
                        e);
            }
            PublicKey publicKey = key.material().publicKey();
            if (publicKey == null) {
                throw new JwtConnectorException(operation + ": key '" + key.name() + "' has no public key and cannot"
                        + " verify; add the PUBLIC KEY or CERTIFICATE block to its pem");
            }
            return List.of(verifier(alg, publicKey, key, operation));
        }
        JWKSet set = key.jwks().get();
        List<String> skipped = new ArrayList<>();
        List<JWSVerifier> verifiers = matching(set, alg, kid, KeyUse.SIGNATURE, skipped).stream()
                .map(publicKey -> verifier(alg, publicKey, key, operation))
                .toList();
        if (verifiers.isEmpty() && kid != null && skipped.isEmpty()) {
            JWKSet fresh = key.jwks().refreshForUnknownKey();
            if (fresh != null) {
                verifiers = matching(fresh, alg, kid, KeyUse.SIGNATURE, skipped).stream()
                        .map(publicKey -> verifier(alg, publicKey, key, operation))
                        .toList();
            }
        }
        if (verifiers.isEmpty()) {
            // the kid and the reasons come from the remote set or the token: debug log only
            LOG.debug("JWK set of key '{}': no key for the token; skipped: {}", key.name(), skipped);
            throw invalid(
                    JwtErrors.UNKNOWN_KEY,
                    "the JWK set of key '" + key.name() + "' has no key for the token's "
                            + (kid == null ? "algorithm" : "kid and algorithm"));
        }
        return verifiers;
    }

    private static JWSVerifier verifier(JWSAlgorithm alg, PublicKey publicKey, ResolvedKey key, String operation) {
        try {
            if (alg.getName().startsWith("ES")) {
                return new ECDSAVerifier((ECPublicKey) publicKey);
            }
            if (Ed25519Jdk.ALGORITHMS.contains(alg)) {
                return Ed25519Jdk.verifier(publicKey);
            }
            return new RSASSAVerifier((RSAPublicKey) publicKey);
        } catch (JOSEException | ClassCastException e) {
            throw new JwtConnectorException(
                    operation + ": key '" + key.name() + "' cannot verify " + alg + ": "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    /**
     * The public keys of a JWK set that fit the algorithm, {@code kid} (when given) and use. A key that
     * has the requested {@code kid} but does not fit is named in {@code skipped}.
     */
    private static List<PublicKey> matching(
            JWKSet set, com.nimbusds.jose.Algorithm alg, String kid, KeyUse use, List<String> skipped) {
        List<PublicKey> keys = new ArrayList<>();
        for (JWK jwk : set.getKeys()) {
            if (kid != null && !kid.equals(jwk.getKeyID())) {
                continue;
            }
            String label = "key " + (jwk.getKeyID() == null ? "without kid" : "'" + jwk.getKeyID() + "'");
            if (jwk.getKeyUse() != null && !use.equals(jwk.getKeyUse())) {
                if (kid != null) {
                    skipped.add(label + " has use '" + jwk.getKeyUse().getValue() + "'");
                }
                continue;
            }
            if (jwk.getAlgorithm() != null && !jwk.getAlgorithm().getName().equals(alg.getName())) {
                if (kid != null) {
                    skipped.add(label + " is for another algorithm");
                }
                continue;
            }
            PublicKey publicKey;
            try {
                publicKey = publicKey(jwk);
            } catch (JOSEException | GeneralSecurityException | IllegalArgumentException e) {
                skipped.add(label + " cannot be used: " + e.getMessage());
                continue;
            }
            KeyFacts facts;
            try {
                facts = KeyFacts.of(publicKey);
            } catch (IllegalArgumentException e) {
                // a key type or curve the connector does not support: skipped like any other unusable key
                skipped.add(label + " cannot be used: " + e.getMessage());
                continue;
            }
            String reason = Algorithms.incompatibility(alg, facts, Set.of());
            if (reason != null) {
                if (kid != null) {
                    skipped.add(label + ": " + reason);
                }
                continue;
            }
            keys.add(publicKey);
        }
        return keys;
    }

    private static PublicKey publicKey(JWK jwk) throws JOSEException, GeneralSecurityException {
        if (jwk instanceof RSAKey rsa) {
            return rsa.toRSAPublicKey();
        }
        if (jwk instanceof ECKey ec) {
            return ec.toECPublicKey();
        }
        if (jwk instanceof OctetKeyPair okp && com.nimbusds.jose.jwk.Curve.Ed25519.equals(okp.getCurve())) {
            return Ed25519Jdk.publicKey(okp.getDecodedX());
        }
        throw new IllegalArgumentException("unsupported key type " + jwk.getKeyType());
    }

    // ---------------------------------------------------------------- encrypt

    private Map<String, Object> encrypt(ResolvedKey key, Params params) {
        JWEAlgorithm alg = chooseJwe(key, params);
        EncryptionMethod enc = chooseEnc(key, params);
        boolean nested = params.has("jwt");
        if (nested == params.has("claims")) {
            throw new JwtConnectorException(params.operation()
                    + ": give exactly one of the parameters 'claims' and 'jwt' (a signed JWT to nest)");
        }
        Recipient recipient = recipient(key, alg, params.operation());
        JWEHeader.Builder header = new JWEHeader.Builder(alg, enc).keyID(recipient.keyId());
        JWEObject jwe;
        JWTClaimsSet claims = null;
        if (nested) {
            if (params.has("expiresIn")) {
                throw new JwtConnectorException(params.operation()
                        + ": parameter 'expiresIn' applies to 'claims' only; a nested JWT keeps its own exp");
            }
            SignedJWT inner;
            try {
                inner = SignedJWT.parse(token(params));
            } catch (ParseException e) {
                throw new JwtConnectorException(
                        params.operation() + ": parameter 'jwt' is not a signed JWT (compact JWS)");
            }
            jwe = new JWEObject(header.contentType("JWT").build(), new Payload(inner));
        } else {
            claims = claims(key, params, params.object("claims"));
            jwe = new EncryptedJWT(header.type(JOSEObjectType.JWT).build(), claims);
        }
        try {
            jwe.encrypt(recipient.encrypter());
        } catch (JOSEException e) {
            throw new JwtConnectorException(
                    params.operation() + " with key '" + key.name() + "', " + alg + " and " + enc + " failed: "
                            + e.getClass().getSimpleName(),
                    e);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", jwe.serialize());
        result.put("algorithm", alg.getName());
        result.put("encryptionMethod", enc.getName());
        result.put("keyId", recipient.keyId());
        result.put(
                "expiresAt",
                claims == null ? null : claims.getExpirationTime().toInstant().getEpochSecond());
        result.put("jwtId", claims == null ? null : claims.getJWTID());
        return result;
    }

    private record Recipient(JWEEncrypter encrypter, String keyId) {}

    private static Recipient recipient(ResolvedKey key, JWEAlgorithm alg, String operation) {
        String name = alg.getName();
        try {
            if (key.material() != null) {
                if (name.equals("dir")) {
                    return new Recipient(new DirectEncrypter(key.material().secret()), key.keyId());
                }
                if (name.startsWith("A")) {
                    return new Recipient(new AESEncrypter(key.material().secret()), key.keyId());
                }
                PublicKey publicKey = key.material().publicKey();
                if (publicKey == null) {
                    throw new JwtConnectorException(
                            operation + ": key '" + key.name()
                                    + "' has no public key and cannot encrypt; add the PUBLIC KEY or CERTIFICATE block to its pem");
                }
                return new Recipient(encrypter(alg, publicKey), key.keyId());
            }
            List<String> skipped = new ArrayList<>();
            List<PublicKey> keys = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (JWK jwk : key.jwks().get().getKeys()) {
                if (key.keyId() != null && !key.keyId().equals(jwk.getKeyID())) {
                    continue;
                }
                JWKSet single = new JWKSet(jwk);
                List<PublicKey> fitting = matching(single, alg, jwk.getKeyID(), KeyUse.ENCRYPTION, skipped);
                if (!fitting.isEmpty()) {
                    keys.add(fitting.get(0));
                    ids.add(jwk.getKeyID());
                }
            }
            if (keys.size() != 1) {
                LOG.debug("JWK set of key '{}': keys not used for {}: {}", key.name(), alg, skipped);
                throw new JwtConnectorException(operation + ": the JWK set of key '" + key.name() + "' has "
                        + keys.size() + " keys for " + alg
                        + (key.keyId() == null ? "" : " with kid '" + key.keyId() + "'")
                        + ", exactly one is needed"
                        + (keys.size() > 1 ? "; set key-id to choose one" : ""));
            }
            return new Recipient(encrypter(alg, keys.get(0)), ids.get(0));
        } catch (KeyLengthException e) {
            throw new JwtConnectorException(
                    operation + ": key '" + key.name() + "' has the wrong length for " + alg, e);
        }
    }

    private static JWEEncrypter encrypter(JWEAlgorithm alg, PublicKey publicKey) {
        try {
            if (alg.getName().startsWith("ECDH-ES")) {
                return new ECDHEncrypter((ECPublicKey) publicKey);
            }
            return new RSAEncrypter((RSAPublicKey) publicKey);
        } catch (JOSEException e) {
            throw new JwtConnectorException(
                    "The key cannot encrypt with " + alg + ": " + e.getClass().getSimpleName(), e);
        }
    }

    private JWEAlgorithm chooseJwe(ResolvedKey key, Params params) {
        Set<JWEAlgorithm> allowed = key.jweAlgorithms();
        if (allowed.isEmpty()) {
            throw new JwtConnectorException(params.operation() + ": key '" + key.name()
                    + "' allows no JWE algorithm (operaton.extensions.connector.jwt.keys." + key.name()
                    + ".algorithms)");
        }
        return choose(allowed, params.string("algorithm"), "algorithm", key, params);
    }

    private EncryptionMethod chooseEnc(ResolvedKey key, Params params) {
        return choose(key.encryptionMethods(), params.string("encryptionMethod"), "encryptionMethod", key, params);
    }

    private static <A extends com.nimbusds.jose.Algorithm> A choose(
            Set<A> allowed, String requested, String parameter, ResolvedKey key, Params params) {
        if (requested == null) {
            if (allowed.size() == 1) {
                return allowed.iterator().next();
            }
            throw new JwtConnectorException(params.operation() + ": parameter '" + parameter + "' is required, key '"
                    + key.name() + "' allows " + names(allowed));
        }
        for (A candidate : allowed) {
            if (candidate.getName().equals(requested)) {
                return candidate;
            }
        }
        throw new JwtConnectorException(params.operation() + ": parameter '" + parameter + "' names a value key '"
                + key.name() + "' does not allow; allowed: " + names(allowed));
    }

    // ---------------------------------------------------------------- decrypt

    private Map<String, Object> decrypt(ResolvedKey key, Params params) {
        String token = token(params);
        JWT parsed = parse(token);
        if (!(parsed instanceof EncryptedJWT encrypted)) {
            throw invalid(
                    JwtErrors.WRONG_FORM, "the token is not encrypted (JWE); verify a signed token with jwt-verify");
        }
        JWEHeader header = encrypted.getHeader();
        if (!key.jweAlgorithms().contains(header.getAlgorithm())) {
            throw invalid(
                    JwtErrors.ALGORITHM_NOT_ALLOWED,
                    "the token's algorithm is not allowed for key '" + key.name() + "'; allowed: "
                            + names(key.jweAlgorithms()));
        }
        if (!key.encryptionMethods().contains(header.getEncryptionMethod())) {
            throw invalid(
                    JwtErrors.ALGORITHM_NOT_ALLOWED,
                    "the token's encryption method is not allowed for key '" + key.name() + "'; allowed: "
                            + names(key.encryptionMethods()));
        }
        requireType(key, header.getType());
        if (header.getCompressionAlgorithm() != null) {
            throw invalid(JwtErrors.UNSUPPORTED_HEADER, "the token is compressed (zip), which is not supported");
        }
        if (header.getCriticalParams() != null && !header.getCriticalParams().isEmpty()) {
            throw invalid(JwtErrors.UNSUPPORTED_HEADER, "the header has critical parameters (crit), none is supported");
        }
        KeyMaterial material = localMaterial(key, params.operation(), "decrypt");
        if (key.keyId() != null && header.getKeyID() != null && !key.keyId().equals(header.getKeyID())) {
            throw invalid(JwtErrors.UNKNOWN_KEY, "the token's kid does not match key '" + key.name() + "'");
        }
        try {
            encrypted.decrypt(decrypter(key, material, header.getAlgorithm(), params.operation()));
        } catch (JOSEException e) {
            // the cause names the failing step (padding, tag, key unwrap): kept for the stack trace only
            throw invalid(
                    JwtErrors.DECRYPTION_FAILED, "the token cannot be decrypted with key '" + key.name() + "'", e);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("algorithm", header.getAlgorithm().getName());
        result.put("encryptionMethod", header.getEncryptionMethod().getName());
        result.put("keyId", header.getKeyID());
        if ("JWT".equalsIgnoreCase(header.getContentType())) {
            SignedJWT inner = encrypted.getPayload().toSignedJWT();
            if (inner == null) {
                throw invalid(JwtErrors.MALFORMED, "the header says cty JWT, but the payload is not a signed JWT");
            }
            for (String claimCheck : List.of("issuer", "audience", "requiredClaims")) {
                if (params.has(claimCheck)) {
                    // the claims of a nested token are checked by jwt-verify of the inner token, never skipped here;
                    // the sender controls the cty header, so this is a token rejection, not a configuration error
                    throw invalid(
                            JwtErrors.WRONG_FORM,
                            "the token is a nested JWT: parameter '" + claimCheck
                                    + "' cannot be checked on it, verify the nestedToken with jwt-verify");
                }
            }
            result.put("nested", true);
            result.put("nestedToken", inner.serialize());
        } else {
            JWTClaimsSet claims = claimsOf(encrypted);
            checkClaims(key, claims, params);
            result.put("nested", false);
            describeClaims(claims, result);
        }
        result.put("headerJson", JSONObjectUtils.toJSONString(header.toJSONObject()));
        return result;
    }

    private static JWEDecrypter decrypter(ResolvedKey key, KeyMaterial material, JWEAlgorithm alg, String operation)
            throws KeyLengthException {
        String name = alg.getName();
        if (name.equals("dir")) {
            return new DirectDecrypter(material.secret());
        }
        if (name.startsWith("A")) {
            return new AESDecrypter(material.secret());
        }
        PrivateKey privateKey = material.privateKey();
        if (privateKey == null) {
            throw new JwtConnectorException(operation + ": key '" + key.name()
                    + "' has no private key and cannot decrypt; configure a private key (jwk with \"d\", or a pem"
                    + " PRIVATE KEY)");
        }
        try {
            if (name.startsWith("ECDH-ES")) {
                return new ECDHDecrypter((ECPrivateKey) privateKey);
            }
            return new RSADecrypter(privateKey);
        } catch (JOSEException e) {
            throw new JwtConnectorException(
                    operation + ": key '" + key.name() + "' cannot decrypt " + alg + ": "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    // ---------------------------------------------------------------- decode

    private Map<String, Object> decode(Params params) {
        String token = token(params);
        JWT parsed = parse(token);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("verified", false);
        result.put("encrypted", parsed instanceof EncryptedJWT);
        result.put("algorithm", parsed.getHeader().getAlgorithm().getName());
        if (parsed instanceof EncryptedJWT encrypted) {
            result.put(
                    "encryptionMethod",
                    encrypted.getHeader().getEncryptionMethod().getName());
            result.put("keyId", encrypted.getHeader().getKeyID());
        } else {
            result.put(
                    "keyId",
                    parsed instanceof SignedJWT signed ? signed.getHeader().getKeyID() : null);
            describeClaims(claimsOf(parsed), result);
        }
        result.put("headerJson", JSONObjectUtils.toJSONString(parsed.getHeader().toJSONObject()));
        return result;
    }

    // ---------------------------------------------------------------- shared

    private static String token(Params params) {
        String token = params.required("jwt");
        if (token.length() > MAX_TOKEN_CHARS) {
            throw invalid(JwtErrors.TOO_LONG, "the token is longer than " + MAX_TOKEN_CHARS + " characters");
        }
        return token;
    }

    private static JWT parse(String token) {
        try {
            return JWTParser.parse(token);
        } catch (ParseException e) {
            throw invalid(JwtErrors.MALFORMED, "the token is not a compact JWS or JWE with a valid JSON header");
        }
    }

    private static JWTClaimsSet claimsOf(JWT jwt) {
        try {
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (claims == null) {
                throw invalid(JwtErrors.MALFORMED, "the token has no claims");
            }
            new Params(Map.of(), "jwt").requireDepth(claims.toJSONObject(), "claims", 1);
            return claims;
        } catch (ParseException e) {
            throw invalid(
                    JwtErrors.MALFORMED, "the payload is not a JSON object of claims with valid registered claims");
        } catch (JwtConnectorException e) {
            throw invalid(JwtErrors.MALFORMED, "the claims are nested deeper than " + Params.MAX_DEPTH + " levels");
        }
    }

    private void requireType(ResolvedKey key, JOSEObjectType type) {
        if (key.allowedTypes().isEmpty()) {
            if (type != null && !"JWT".equalsIgnoreCase(type.getType())) {
                throw invalid(
                        JwtErrors.TYPE_NOT_ALLOWED,
                        "the token's typ is not JWT; set allowed-types of key '" + key.name()
                                + "' to accept another type");
            }
            return;
        }
        String actual = type == null ? null : type.getType();
        for (String allowed : key.allowedTypes()) {
            if (allowed.equalsIgnoreCase(actual)) {
                return;
            }
        }
        throw invalid(JwtErrors.TYPE_NOT_ALLOWED, "the token's typ is not one of " + key.allowedTypes());
    }

    /** exp, nbf, iss, aud and the required claims. */
    private void checkClaims(ResolvedKey key, JWTClaimsSet claims, Params params) {
        String issuer = params.string("issuer");
        if (issuer != null && key.issuer() != null && !issuer.equals(key.issuer())) {
            throw new JwtConnectorException(params.operation() + ": parameter 'issuer' differs from the issuer"
                    + " configured for key '" + key.name() + "'");
        }
        String expectedIssuer = issuer != null ? issuer : key.issuer();
        List<String> audience = params.strings("audience");
        for (String accepted : audience) {
            if (!key.audience().isEmpty() && !key.audience().contains(accepted)) {
                throw new JwtConnectorException(params.operation() + ": parameter 'audience' names an audience that"
                        + " is not configured for key '" + key.name() + "'; configured: " + key.audience());
            }
        }
        Set<String> accepted = audience.isEmpty() ? key.audience() : new LinkedHashSet<>(audience);
        Set<String> required = new LinkedHashSet<>(params.strings("requiredClaims"));
        if (key.requireExpiration()) {
            required.add("exp");
        }
        for (String claim : required) {
            if (claims.getClaim(claim) == null) {
                throw invalid(JwtErrors.MISSING_CLAIM, "the required claim '" + claim + "' is absent");
            }
        }
        Instant now = clock.instant();
        Duration skew = key.clockSkew();
        Date exp = claims.getExpirationTime();
        if (exp != null && now.isAfter(exp.toInstant().plus(skew))) {
            throw invalid(JwtErrors.EXPIRED, "the token expired (exp), beyond the clock skew of " + skew);
        }
        Date nbf = claims.getNotBeforeTime();
        if (nbf != null && now.plus(skew).isBefore(nbf.toInstant())) {
            throw invalid(
                    JwtErrors.NOT_YET_VALID, "the token is not valid yet (nbf), beyond the clock skew of " + skew);
        }
        Date iat = claims.getIssueTime();
        if (iat != null && now.plus(skew).isBefore(iat.toInstant())) {
            throw invalid(
                    JwtErrors.NOT_YET_VALID,
                    "the token was issued in the future (iat), beyond the clock skew of " + skew);
        }
        if (expectedIssuer != null && !expectedIssuer.equals(claims.getIssuer())) {
            throw invalid(
                    JwtErrors.ISSUER_MISMATCH, "the token's iss is not the expected issuer '" + expectedIssuer + "'");
        }
        List<String> aud = claims.getAudience();
        if (!accepted.isEmpty()) {
            if (aud == null || Collections.disjoint(aud, accepted)) {
                throw invalid(JwtErrors.AUDIENCE_MISMATCH, "the token's aud contains none of " + accepted);
            }
        } else if (!key.allowAnyAudience() && aud != null && !aud.isEmpty()) {
            // RFC 7519 4.1.3: a token naming an audience is for those recipients; without a configured identity
            // this key cannot show it is one of them, so the safe answer is to refuse (allow-any-audience opts out)
            throw invalid(
                    JwtErrors.AUDIENCE_MISMATCH,
                    "the token names an audience (aud) but key '" + key.name()
                            + "' has no audience configured, so it cannot be one of its recipients");
        }
    }

    private static void describeClaims(JWTClaimsSet claims, Map<String, Object> result) {
        Map<String, Object> json = claims.toJSONObject();
        result.put("issuer", claims.getIssuer());
        result.put("subject", claims.getSubject());
        result.put("jwtId", claims.getJWTID());
        result.put(
                "expiresAt",
                claims.getExpirationTime() == null
                        ? null
                        : claims.getExpirationTime().toInstant().getEpochSecond());
        result.put("claims", json);
        result.put("claimsJson", JSONObjectUtils.toJSONString(json));
    }

    private static KeyMaterial localMaterial(ResolvedKey key, String operation, String verb) {
        if (key.material() == null) {
            throw new JwtConnectorException(
                    operation + ": key '" + key.name() + "' is a JWK set (jwks-url) of public keys and cannot " + verb);
        }
        return key.material();
    }

    private static String names(Set<? extends com.nimbusds.jose.Algorithm> algorithms) {
        List<String> names = new ArrayList<>();
        for (com.nimbusds.jose.Algorithm alg : algorithms) {
            names.add(alg.getName());
        }
        return names.toString();
    }

    static BpmnError invalid(String reason, String detail) {
        return new BpmnError(JwtErrors.INVALID_TOKEN, reason + ": " + detail);
    }

    static BpmnError invalid(String reason, String detail, Throwable cause) {
        return new BpmnError(JwtErrors.INVALID_TOKEN, reason + ": " + detail, cause);
    }
}
