/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.auth;

import java.util.Base64;
import java.util.HexFormat;

/** How the signature bytes are written in the header. */
public enum SignatureEncoding {
    /** Hexadecimal, upper or lower case (GitHub, Stripe). */
    HEX,
    /** Standard Base64 (Shopify). */
    BASE64;

    /**
     * Decodes a signature.
     *
     * @throws IllegalArgumentException when the text is not valid in this encoding
     */
    byte[] decode(String text) {
        return switch (this) {
            case HEX -> HexFormat.of().parseHex(text);
            case BASE64 -> Base64.getDecoder().decode(text);
        };
    }
}
