/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.RSAKey;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The key material of one local key, parsed from a JWK, PEM text or a shared secret: a private key, a
 * public key, both, or a secret. Immutable; the secret is copied on every read. Parser messages never
 * contain the key material (a parser exception that might quote it is not chained).
 */
final class KeyMaterial {

    private static final Pattern PEM_BLOCK =
            Pattern.compile("-----BEGIN ([A-Z0-9 ]+)-----([A-Za-z0-9+/=\\s]*?)-----END \\1-----");

    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final byte[] secret;
    private final String keyId;
    private final KeyFacts facts;

    private KeyMaterial(PrivateKey privateKey, PublicKey publicKey, byte[] secret, String keyId) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
        this.secret = secret;
        this.keyId = keyId;
        this.facts = secret != null
                ? KeyFacts.secret(secret.length)
                : KeyFacts.of(publicKey != null ? publicKey : privateKey);
        if (privateKey != null && publicKey != null) {
            KeyFacts other = KeyFacts.of(privateKey);
            if (!other.equals(facts)) {
                throw new IllegalArgumentException("the private key (" + other.describe() + ") and the public key ("
                        + facts.describe() + ") are of different types");
            }
            requireMatchingPair(privateKey, publicKey, facts);
        }
    }

    /** The private key, or {@code null}. */
    PrivateKey privateKey() {
        return privateKey;
    }

    /** The public key, or {@code null}. */
    PublicKey publicKey() {
        return publicKey;
    }

    boolean hasSecret() {
        return secret != null;
    }

    /** A copy of the secret. */
    byte[] secret() {
        return secret.clone();
    }

    /** The {@code kid} of the JWK, or {@code null}. */
    String keyId() {
        return keyId;
    }

    KeyFacts facts() {
        return facts;
    }

    static KeyMaterial fromSecret(String secret) {
        return new KeyMaterial(null, null, secret.getBytes(StandardCharsets.UTF_8), null);
    }

    /**
     * Parses a JSON Web Key.
     *
     * @throws IllegalArgumentException naming what is wrong, never quoting the key
     */
    static KeyMaterial fromJwk(String json) {
        JWK jwk;
        try {
            jwk = JWK.parse(json);
        } catch (ParseException e) {
            // the parser's message can quote the key: not chained
            throw new IllegalArgumentException("jwk is not a valid JSON Web Key (RFC 7517)");
        }
        try {
            if (jwk instanceof RSAKey rsa) {
                return new KeyMaterial(
                        rsa.isPrivate() ? rsa.toRSAPrivateKey() : null, rsa.toRSAPublicKey(), null, rsa.getKeyID());
            }
            if (jwk instanceof ECKey ec) {
                if (!Curve.P_256.equals(ec.getCurve())
                        && !Curve.P_384.equals(ec.getCurve())
                        && !Curve.P_521.equals(ec.getCurve())) {
                    throw new IllegalArgumentException(
                            "jwk is an EC key on " + ec.getCurve() + "; supported curves: P-256, P-384, P-521");
                }
                return new KeyMaterial(
                        ec.isPrivate() ? ec.toECPrivateKey() : null, ec.toECPublicKey(), null, ec.getKeyID());
            }
            if (jwk instanceof OctetSequenceKey oct) {
                return new KeyMaterial(null, null, oct.toByteArray(), oct.getKeyID());
            }
            if (jwk instanceof OctetKeyPair okp) {
                if (!Curve.Ed25519.equals(okp.getCurve())) {
                    throw new IllegalArgumentException(
                            "jwk is an OKP key on " + okp.getCurve() + "; only Ed25519 is supported");
                }
                return new KeyMaterial(
                        okp.isPrivate() ? Ed25519Jdk.privateKey(okp.getDecodedD()) : null,
                        Ed25519Jdk.publicKey(okp.getDecodedX()),
                        null,
                        okp.getKeyID());
            }
        } catch (JOSEException | GeneralSecurityException e) {
            throw new IllegalArgumentException(
                    "jwk cannot be converted to a Java key: " + e.getClass().getSimpleName(), e);
        }
        throw new IllegalArgumentException("jwk has the unsupported key type " + jwk.getKeyType());
    }

    /**
     * Parses PEM text: at most one private key ({@code PRIVATE KEY}, PKCS#8) and at most one public key
     * ({@code PUBLIC KEY} or {@code CERTIFICATE}). The public key of an RSA private key is derived from
     * it. A certificate that is expired or not yet valid at {@code now} is refused: its key has outlived
     * the trust its issuer gave it.
     *
     * @throws IllegalArgumentException naming what is wrong, never quoting the key
     */
    static KeyMaterial fromPem(String pem, Instant now) {
        Matcher matcher = PEM_BLOCK.matcher(pem);
        PrivateKey privateKey = null;
        PublicKey publicKey = null;
        int end = 0;
        int blocks = 0;
        while (matcher.find()) {
            if (!pem.substring(end, matcher.start()).isBlank()) {
                throw new IllegalArgumentException("pem has text outside of the PEM blocks");
            }
            end = matcher.end();
            blocks++;
            String type = matcher.group(1);
            byte[] der;
            try {
                der = Base64.getMimeDecoder().decode(matcher.group(2));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("pem block " + type + " is not valid Base64");
            }
            switch (type) {
                case "PRIVATE KEY" -> {
                    if (privateKey != null) {
                        throw new IllegalArgumentException("pem has more than one private key");
                    }
                    privateKey = privateKey(der);
                }
                case "PUBLIC KEY", "CERTIFICATE" -> {
                    if (publicKey != null) {
                        throw new IllegalArgumentException("pem has more than one public key or certificate");
                    }
                    publicKey = type.equals("PUBLIC KEY") ? publicKey(der) : certificateKey(der, now);
                }
                case "RSA PRIVATE KEY", "EC PRIVATE KEY" ->
                    throw new IllegalArgumentException("pem block " + type
                            + " is not supported; convert it to PKCS#8 with: openssl pkcs8 -topk8 -nocrypt");
                case "ENCRYPTED PRIVATE KEY" ->
                    throw new IllegalArgumentException(
                            "pem holds an encrypted private key, which is not supported; give the key unencrypted"
                                    + " (PKCS#8) from a secret store");
                default ->
                    throw new IllegalArgumentException(
                            "pem block " + type + " is not supported; expected PRIVATE KEY, PUBLIC KEY or CERTIFICATE");
            }
        }
        if (blocks == 0) {
            throw new IllegalArgumentException("pem has no PEM block (-----BEGIN ...-----)");
        }
        if (!pem.substring(end).isBlank()) {
            throw new IllegalArgumentException("pem has text outside of the PEM blocks");
        }
        if (publicKey == null && privateKey instanceof RSAPrivateCrtKey crt) {
            try {
                publicKey = KeyFactory.getInstance("RSA")
                        .generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
            } catch (GeneralSecurityException e) {
                throw new IllegalArgumentException(
                        "the public key of the RSA private key cannot be derived: "
                                + e.getClass().getSimpleName(),
                        e);
            }
        }
        return new KeyMaterial(privateKey, publicKey, null, null);
    }

    private static PrivateKey privateKey(byte[] der) {
        for (String algorithm : new String[] {"RSA", "EC", "Ed25519"}) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(der));
            } catch (InvalidKeySpecException e) {
                // not a key of this algorithm: the next one is tried, and none fitting fails below
                continue;
            } catch (GeneralSecurityException e) {
                throw new IllegalArgumentException(
                        "pem private key cannot be read: " + e.getClass().getSimpleName(), e);
            }
        }
        throw new IllegalArgumentException("pem PRIVATE KEY is not an RSA, EC or Ed25519 key in PKCS#8 form");
    }

    private static PublicKey publicKey(byte[] der) {
        for (String algorithm : new String[] {"RSA", "EC", "Ed25519"}) {
            try {
                return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(der));
            } catch (InvalidKeySpecException e) {
                // not a key of this algorithm: the next one is tried, and none fitting fails below
                continue;
            } catch (GeneralSecurityException e) {
                throw new IllegalArgumentException(
                        "pem public key cannot be read: " + e.getClass().getSimpleName(), e);
            }
        }
        throw new IllegalArgumentException("pem PUBLIC KEY is not an RSA, EC or Ed25519 key");
    }

    private static PublicKey certificateKey(byte[] der, Instant now) {
        try {
            Certificate certificate =
                    CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
            if (certificate instanceof X509Certificate x509) {
                try {
                    x509.checkValidity(Date.from(now));
                } catch (CertificateExpiredException e) {
                    throw new IllegalArgumentException(
                            "pem CERTIFICATE expired on " + x509.getNotAfter().toInstant()
                                    + "; configure a current certificate or the PUBLIC KEY block");
                } catch (CertificateNotYetValidException e) {
                    throw new IllegalArgumentException("pem CERTIFICATE is not valid before "
                            + x509.getNotBefore().toInstant());
                }
            }
            return certificate.getPublicKey();
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(
                    "pem CERTIFICATE cannot be read: " + e.getClass().getSimpleName(), e);
        }
    }

    /** Signs a random probe with the private key and verifies it with the public key: a mismatched pair fails the start. */
    private static void requireMatchingPair(PrivateKey privateKey, PublicKey publicKey, KeyFacts facts) {
        String algorithm = switch (facts.kind()) {
            case RSA -> "SHA256withRSA";
            case EC -> "SHA256withECDSA";
            case ED25519 -> "Ed25519";
            case OCT -> throw new IllegalStateException("a secret has no key pair");
        };
        byte[] probe = new byte[32];
        new SecureRandom().nextBytes(probe);
        try {
            Signature signer = Signature.getInstance(algorithm);
            signer.initSign(privateKey);
            signer.update(probe);
            byte[] signature = signer.sign();
            Signature verifier = Signature.getInstance(algorithm);
            verifier.initVerify(publicKey);
            verifier.update(probe);
            if (!verifier.verify(signature)) {
                throw new IllegalArgumentException("the private key and the public key do not belong together");
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(
                    "the key pair cannot be checked: " + e.getClass().getSimpleName(), e);
        }
    }
}
