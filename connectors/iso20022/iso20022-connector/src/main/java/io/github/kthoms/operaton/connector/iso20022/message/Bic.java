/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import java.util.Locale;
import java.util.regex.Pattern;

/** BIC validation with the pattern of the ISO 20022 schema (BICFIDec2014Identifier). */
final class Bic {

    private static final Pattern PATTERN = Pattern.compile("[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?");

    private Bic() {}

    /** The BIC in upper case, without spaces. */
    static String normalize(String value) {
        return value.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
    }

    /** Whether a normalized BIC has 8 or 11 characters of the BIC layout. */
    static boolean isValid(String bic) {
        return PATTERN.matcher(bic).matches();
    }
}
