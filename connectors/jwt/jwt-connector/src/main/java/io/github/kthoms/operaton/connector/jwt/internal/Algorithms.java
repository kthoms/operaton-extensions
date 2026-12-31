/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.Algorithm;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The algorithms the connector accepts, and which key each of them needs. This table is what keeps
 * {@code alg=none} and algorithm confusion (an HMAC verified with an RSA public key, for example)
 * out: an algorithm is only ever used with a key whose type it was validated against. Stateless.
 */
final class Algorithms {

    static final Map<String, JWSAlgorithm> JWS;
    static final Map<String, JWEAlgorithm> JWE;
    static final Map<String, EncryptionMethod> ENC;
    /** Known names that are refused, with the reason. */
    static final Map<String, String> REFUSED;

    // filled in declaration order, then wrapped: the tables are read-only after class initialisation
    static {
        Map<String, JWSAlgorithm> jws = new LinkedHashMap<>();
        Map<String, JWEAlgorithm> jwe = new LinkedHashMap<>();
        Map<String, EncryptionMethod> encs = new LinkedHashMap<>();
        Map<String, String> refused = new LinkedHashMap<>();
        for (JWSAlgorithm alg : new JWSAlgorithm[] {
            JWSAlgorithm.HS256,
            JWSAlgorithm.HS384,
            JWSAlgorithm.HS512,
            JWSAlgorithm.RS256,
            JWSAlgorithm.RS384,
            JWSAlgorithm.RS512,
            JWSAlgorithm.PS256,
            JWSAlgorithm.PS384,
            JWSAlgorithm.PS512,
            JWSAlgorithm.ES256,
            JWSAlgorithm.ES384,
            JWSAlgorithm.ES512,
            JWSAlgorithm.EdDSA,
            JWSAlgorithm.Ed25519
        }) {
            jws.put(alg.getName(), alg);
        }
        for (JWEAlgorithm alg : new JWEAlgorithm[] {
            JWEAlgorithm.RSA_OAEP,
            JWEAlgorithm.RSA_OAEP_256,
            JWEAlgorithm.RSA_OAEP_384,
            JWEAlgorithm.RSA_OAEP_512,
            JWEAlgorithm.ECDH_ES,
            JWEAlgorithm.ECDH_ES_A128KW,
            JWEAlgorithm.ECDH_ES_A192KW,
            JWEAlgorithm.ECDH_ES_A256KW,
            JWEAlgorithm.DIR,
            JWEAlgorithm.A128KW,
            JWEAlgorithm.A192KW,
            JWEAlgorithm.A256KW,
            JWEAlgorithm.A128GCMKW,
            JWEAlgorithm.A192GCMKW,
            JWEAlgorithm.A256GCMKW
        }) {
            jwe.put(alg.getName(), alg);
        }
        for (EncryptionMethod enc : new EncryptionMethod[] {
            EncryptionMethod.A128GCM,
            EncryptionMethod.A192GCM,
            EncryptionMethod.A256GCM,
            EncryptionMethod.A128CBC_HS256,
            EncryptionMethod.A192CBC_HS384,
            EncryptionMethod.A256CBC_HS512
        }) {
            encs.put(enc.getName(), enc);
        }
        refused.put("none", "unsecured tokens are never produced or accepted");
        refused.put("RSA1_5", "RSAES-PKCS1-v1_5 is open to padding-oracle attacks (RFC 8725 3.2); use RSA-OAEP-256");
        refused.put("PBES2-HS256+A128KW", "password-based encryption is not supported");
        refused.put("PBES2-HS384+A192KW", "password-based encryption is not supported");
        refused.put("PBES2-HS512+A256KW", "password-based encryption is not supported");
        refused.put("ES256K", "the curve secp256k1 is not supported by Java 17");
        refused.put("Ed448", "Ed448 is not supported");
        refused.put("XC20P", "XChaCha20-Poly1305 is not supported");
        JWS = Collections.unmodifiableMap(jws);
        JWE = Collections.unmodifiableMap(jwe);
        ENC = Collections.unmodifiableMap(encs);
        REFUSED = Collections.unmodifiableMap(refused);
    }

    /** Symmetric algorithms: never with a JWK set, whose keys are public. */
    static final Set<Algorithm> SYMMETRIC = Set.of(
            JWSAlgorithm.HS256,
            JWSAlgorithm.HS384,
            JWSAlgorithm.HS512,
            JWEAlgorithm.DIR,
            JWEAlgorithm.A128KW,
            JWEAlgorithm.A192KW,
            JWEAlgorithm.A256KW,
            JWEAlgorithm.A128GCMKW,
            JWEAlgorithm.A192GCMKW,
            JWEAlgorithm.A256GCMKW);

    private Algorithms() {}

    /**
     * Why {@code alg} cannot be used with the key, or {@code null} when it can.
     *
     * @param encryptionMethods the allowed {@code enc} values (for {@code dir}, whose key is the content
     *     encryption key)
     */
    static String incompatibility(Algorithm alg, KeyFacts key, Set<EncryptionMethod> encryptionMethods) {
        String name = alg.getName();
        if (name.startsWith("HS")) {
            int needed = Integer.parseInt(name.substring(2)) / 8;
            return key.kind() != KeyFacts.Kind.OCT
                    ? name + " needs a shared secret, not " + key.kind().label()
                    : key.secretBytes() < needed
                            ? name + " needs a secret of at least " + needed + " bytes, the secret has "
                                    + key.secretBytes()
                            : null;
        }
        if (name.startsWith("RS") || name.startsWith("PS") || name.startsWith("RSA-OAEP")) {
            return key.kind() != KeyFacts.Kind.RSA
                    ? name + " needs an RSA key, not " + key.kind().label()
                    : key.rsaBits() < 2048
                            ? name + " needs an RSA key of at least 2048 bits, not " + key.rsaBits()
                            : null;
        }
        if (name.startsWith("ES")) {
            Curve curve = switch (name) {
                case "ES256" -> Curve.P_256;
                case "ES384" -> Curve.P_384;
                default -> Curve.P_521;
            };
            return key.kind() != KeyFacts.Kind.EC || !curve.equals(key.curve())
                    ? name + " needs an EC key on " + curve.getName() + ", not " + key.describe()
                    : null;
        }
        if (name.equals("EdDSA") || name.equals("Ed25519")) {
            return key.kind() != KeyFacts.Kind.ED25519 ? name + " needs an Ed25519 key, not " + key.describe() : null;
        }
        if (name.startsWith("ECDH-ES")) {
            return key.kind() != KeyFacts.Kind.EC ? name + " needs an EC key, not " + key.describe() : null;
        }
        if (name.equals("dir")) {
            if (key.kind() != KeyFacts.Kind.OCT) {
                return "dir needs a shared secret, not " + key.kind().label();
            }
            for (EncryptionMethod enc : encryptionMethods) {
                if (enc.cekBitLength() / 8 != key.secretBytes()) {
                    return "dir with " + enc.getName() + " needs a secret of exactly " + enc.cekBitLength() / 8
                            + " bytes, the secret has " + key.secretBytes();
                }
            }
            return null;
        }
        // A128KW, A192KW, A256KW and the GCMKW variants: the secret is the key-wrapping key
        int needed = Integer.parseInt(name.substring(1, 4)) / 8;
        return key.kind() != KeyFacts.Kind.OCT
                ? name + " needs a shared secret, not " + key.kind().label()
                : key.secretBytes() != needed
                        ? name + " needs a secret of exactly " + needed + " bytes, the secret has " + key.secretBytes()
                        : null;
    }
}
