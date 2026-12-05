/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.auth;

import java.util.Locale;

/** The HMAC algorithms webhook senders use. */
public enum HmacAlgorithm {
    /** HMAC-SHA1, used by older senders (for example {@code X-Hub-Signature}). */
    SHA1("HmacSHA1"),
    /** HMAC-SHA256, the default of GitHub, Stripe, Shopify and most others. */
    SHA256("HmacSHA256"),
    /** HMAC-SHA512. */
    SHA512("HmacSHA512");

    private final String jcaName;

    HmacAlgorithm(String jcaName) {
        this.jcaName = jcaName;
    }

    /** The name for {@link javax.crypto.Mac#getInstance(String)}. */
    public String jcaName() {
        return jcaName;
    }

    /**
     * Parses {@code HmacSHA256}, {@code SHA256}, {@code sha-256}, {@code hmac-sha256} and the like.
     *
     * @throws IllegalArgumentException for anything else
     */
    public static HmacAlgorithm parse(String text) {
        String normalized =
                text.trim().toUpperCase(Locale.ROOT).replace("-", "").replace("_", "");
        if (normalized.startsWith("HMAC")) {
            normalized = normalized.substring(4);
        }
        for (HmacAlgorithm algorithm : values()) {
            if (algorithm.name().equals(normalized)) {
                return algorithm;
            }
        }
        throw new IllegalArgumentException(
                "unsupported HMAC algorithm '%s', expected HmacSHA1, HmacSHA256 or HmacSHA512".formatted(text));
    }
}
