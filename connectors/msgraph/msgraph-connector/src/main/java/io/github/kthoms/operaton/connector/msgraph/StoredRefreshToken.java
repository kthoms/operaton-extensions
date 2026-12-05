/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * A refresh token as kept by a {@link RefreshTokenStore}, with the fingerprint of the configured
 * {@code refresh-token} the chain of rotated tokens started from. When the configured token changes,
 * its fingerprint no longer matches and the configured token wins over the stored one.
 *
 * @param token the refresh token to use next
 * @param sourceFingerprint {@link #fingerprint(String)} of the configured refresh token; never the token
 */
public record StoredRefreshToken(String token, String sourceFingerprint) {

    /** The SHA-256 of {@code configuredToken} in hex: identifies a token without revealing it. */
    public static String fingerprint(String configuredToken) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(configuredToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new GraphException("SHA-256 is not available in this JVM", e);
        }
    }

    @Override
    public String toString() {
        return "StoredRefreshToken[sourceFingerprint=" + sourceFingerprint + "]";
    }
}
