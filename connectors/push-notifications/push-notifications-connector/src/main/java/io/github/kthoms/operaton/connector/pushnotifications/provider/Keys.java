/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.provider;

import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import io.github.kthoms.operaton.connector.pushnotifications.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Map;

/** Reads PKCS #8 PEM private keys and signs JSON Web Tokens with them. Messages never contain key material. */
final class Keys {

    private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();

    private Keys() {}

    /**
     * The private key of a PKCS #8 PEM text ({@code -----BEGIN PRIVATE KEY-----}); a literal {@code \n} (a PEM text in
     * one line of an environment variable) counts as a line break.
     *
     * @param what names the property in error messages
     */
    static PrivateKey privateKey(String pem, String algorithm, String what) {
        String text = pem.replace("\\n", "\n");
        if (text.contains("BEGIN RSA PRIVATE KEY") || text.contains("BEGIN EC PRIVATE KEY")) {
            throw new PushNotificationsException(
                    what + " is a PKCS #1/SEC1 key; a PKCS #8 key" + " ('-----BEGIN PRIVATE KEY-----') is required");
        }
        if (!text.contains("-----BEGIN PRIVATE KEY-----") || !text.contains("-----END PRIVATE KEY-----")) {
            throw new PushNotificationsException(what + " is not a PEM private key ('-----BEGIN PRIVATE KEY-----')");
        }
        String base64 = text.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s+", "");
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new PushNotificationsException(what + " is not a valid " + algorithm + " private key: "
                    + e.getClass().getSimpleName());
        }
    }

    /** A signed JWT: {@code RS256} (RSASSA-PKCS1-v1_5 with SHA-256) or {@code ES256} (ECDSA P-256 with SHA-256). */
    static String jwt(String alg, PrivateKey key, Map<String, Object> header, Map<String, Object> claims) {
        String signingInput = URL.encodeToString(Json.write(header).getBytes(StandardCharsets.UTF_8))
                + "."
                + URL.encodeToString(Json.write(claims).getBytes(StandardCharsets.UTF_8));
        try {
            // ECDSAinP1363Format is the raw r||s signature a JWS needs, not the DER form
            Signature signature =
                    Signature.getInstance("ES256".equals(alg) ? "SHA256withECDSAinP1363Format" : "SHA256withRSA");
            signature.initSign(key);
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            return signingInput + "." + URL.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new PushNotificationsException(
                    "Cannot sign the " + alg + " token: " + e.getClass().getSimpleName(), e);
        }
    }
}
