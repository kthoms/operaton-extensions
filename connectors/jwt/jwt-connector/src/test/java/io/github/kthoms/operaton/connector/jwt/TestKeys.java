/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.Base64URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * Throwaway key pairs and secrets, generated when the test JVM starts: nothing here is a real
 * credential and nothing is stored in the repository. Factory methods for the key configurations of
 * {@code operaton.cfg.xml}.
 */
public final class TestKeys {

    public static final KeyPair RSA = generate("RSA", 2048);
    public static final KeyPair RSA_OTHER = generate("RSA", 2048);
    public static final KeyPair EC_P256 = generateEc("secp256r1");
    public static final KeyPair EC_P384 = generateEc("secp384r1");
    public static final KeyPair ED25519 = generate("Ed25519", 0);
    /** A throwaway HMAC secret of 32 bytes. */
    public static final String SECRET = "throwaway-test-secret-0123456789";
    /** A throwaway AES key of exactly 32 bytes (dir with A256GCM, A256KW). */
    public static final String AES_256 = "throwaway-aes256-key-0123456789x";

    private TestKeys() {}

    private static KeyPair generate(String algorithm, int size) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(algorithm);
            if (size > 0) {
                generator.initialize(size);
            }
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A fresh P-256 key pair that belongs to nobody the tests configure. */
    public static KeyPair generateEc() {
        return generateEc("secp256r1");
    }

    private static KeyPair generateEc(String curve) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec(curve));
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** PEM text of a key: PKCS#8 for a private key, SubjectPublicKeyInfo for a public key. */
    public static String pem(Key key) {
        String type = key instanceof PrivateKey ? "PRIVATE KEY" : "PUBLIC KEY";
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(key.getEncoded())
                + "\n-----END " + type + "-----\n";
    }

    public static String pem(KeyPair pair) {
        return pem(pair.getPrivate()) + pem(pair.getPublic());
    }

    public static RSAKey rsaJwk(KeyPair pair, String kid, boolean withPrivate) {
        RSAKey.Builder builder = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).keyID(kid);
        if (withPrivate) {
            builder.privateKey((RSAPrivateKey) pair.getPrivate());
        }
        return builder.build();
    }

    public static ECKey ecJwk(KeyPair pair, Curve curve, String kid, boolean withPrivate) {
        ECKey.Builder builder = new ECKey.Builder(curve, (ECPublicKey) pair.getPublic()).keyID(kid);
        if (withPrivate) {
            builder.privateKey((ECPrivateKey) pair.getPrivate());
        }
        return builder.build();
    }

    /** The raw 32-byte Ed25519 public key: the end of its SubjectPublicKeyInfo. */
    public static byte[] rawEd25519(PublicKey key) {
        byte[] encoded = key.getEncoded();
        return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
    }

    /** The raw 32-byte Ed25519 private key: the end of its PKCS#8 form (version 0, as the JDK writes it). */
    public static byte[] rawEd25519(PrivateKey key) {
        byte[] encoded = key.getEncoded();
        return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
    }

    public static OctetKeyPair edJwk(KeyPair pair, String kid, boolean withPrivate) {
        OctetKeyPair.Builder builder =
                new OctetKeyPair.Builder(Curve.Ed25519, Base64URL.encode(rawEd25519(pair.getPublic()))).keyID(kid);
        if (withPrivate) {
            builder.d(Base64URL.encode(rawEd25519(pair.getPrivate())));
        }
        return builder.build();
    }

    public static OctetSequenceKey octJwk(String secret, String kid) {
        return new OctetSequenceKey.Builder(secret.getBytes(StandardCharsets.UTF_8))
                .keyID(kid)
                .keyUse(KeyUse.SIGNATURE)
                .build();
    }

    public static JwtKeyConfig config(String algorithms) {
        JwtKeyConfig config = new JwtKeyConfig();
        config.setAlgorithms(List.of(algorithms.split(",")));
        return config;
    }

    // ---- factory methods for operaton.cfg.xml

    /** RSA private key as PEM (the public key is derived), RS256, issuer and audience. */
    public static JwtKeyConfig rsa() {
        JwtKeyConfig config = config("RS256");
        config.setPem(pem(RSA.getPrivate()));
        config.setKeyId("rsa-1");
        config.setIssuer("https://issuer.example");
        config.setAudience(List.of("partner"));
        return config;
    }

    /** A shared secret for HS256. */
    public static JwtKeyConfig hmac() {
        JwtKeyConfig config = config("HS256");
        config.setSecret(SECRET);
        return config;
    }

    /** The partner's JWK set, served by the HTTP server of {@code AbstractEngineTest} (plain http, test only). */
    public static JwtKeyConfig partner() {
        JwtKeyConfig config = config("ES256");
        config.setJwksUrl(System.getProperty("jwt.test.jwks"));
        config.setAllowInsecureHttp(true);
        config.setIssuer("https://partner.example");
        config.setAudience(List.of("operaton"));
        return config;
    }

    /** An RSA JWK for encryption with RSA-OAEP-256 and A256GCM. */
    public static JwtKeyConfig encryption() {
        JwtKeyConfig config = config("RSA-OAEP-256");
        config.setEncryptionMethods(List.of("A256GCM"));
        config.setJwk(rsaJwk(RSA_OTHER, "enc-1", true).toJSONString());
        return config;
    }
}
