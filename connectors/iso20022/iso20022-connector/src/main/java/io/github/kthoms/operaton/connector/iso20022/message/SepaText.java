/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import java.text.Normalizer;
import java.util.Map;

/**
 * Text fields of SEPA messages: the restricted character set of the EPC implementation guidelines (letters a-z A-Z,
 * digits, {@code / - ? : ( ) . , ' +} and the space), and the maximum lengths of the schema. Text over a length is
 * rejected, never truncated; a character outside the set is rejected, or transliterated when the caller asks for it.
 */
final class SepaText {

    private static final Map<Character, String> REPLACEMENTS = Map.ofEntries(
            Map.entry('\u00e4', "ae"),
            Map.entry('\u00f6', "oe"),
            Map.entry('\u00fc', "ue"),
            Map.entry('\u00c4', "Ae"),
            Map.entry('\u00d6', "Oe"),
            Map.entry('\u00dc', "Ue"),
            Map.entry('\u00df', "ss"),
            Map.entry('\u00e6', "ae"),
            Map.entry('\u00c6', "AE"),
            Map.entry('\u00f8', "o"),
            Map.entry('\u00d8', "O"),
            Map.entry('\u0142', "l"),
            Map.entry('\u0141', "L"),
            Map.entry('&', "+"),
            Map.entry('_', "-"),
            Map.entry('"', "'"),
            Map.entry('\u2019', "'"),
            Map.entry('\u2013', "-"),
            Map.entry('@', "(at)"),
            Map.entry(';', ","),
            Map.entry('\u20ac', "EUR"));

    private SepaText() {}

    private static boolean allowed(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || "/-?:().,'+ ".indexOf(c) >= 0;
    }

    /**
     * A text field value.
     *
     * @param path the name of the field for messages
     * @param max the maximum length of the schema type
     * @param transliterate replace common characters outside the set (umlauts, accents, {@code &}) instead of rejecting
     * @param identifier whether the value is a reference (message, payment, end-to-end, mandate id), which must not
     *     start or end with a slash or contain two slashes
     */
    static String check(String value, String path, int max, boolean transliterate, boolean identifier) {
        String text = transliterate ? transliterate(value, path) : value;
        text = text.strip();
        if (text.isEmpty()) {
            throw new Iso20022DataException("%s must not be blank".formatted(path));
        }
        for (int i = 0; i < text.length(); i++) {
            if (!allowed(text.charAt(i))) {
                throw new Iso20022DataException(
                        "%s contains a character outside the SEPA character set (position %d); set 'transliterate' to replace common ones"
                                .formatted(path, i + 1));
            }
        }
        if (text.length() > max) {
            throw new Iso20022DataException("%s is longer than %d characters (%d)".formatted(path, max, text.length()));
        }
        if (identifier && (text.startsWith("/") || text.endsWith("/") || text.contains("//"))) {
            throw new Iso20022DataException("%s must not start or end with '/' or contain '//'".formatted(path));
        }
        return text;
    }

    private static String transliterate(String value, String path) {
        StringBuilder replaced = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            String replacement = REPLACEMENTS.get(c);
            if (replacement != null) {
                replaced.append(replacement);
            } else if (allowed(c)) {
                replaced.append(c);
            } else {
                // a base letter with an accent: decompose and drop the combining marks (\u00e9 -> e)
                String decomposed = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
                for (int j = 0; j < decomposed.length(); j++) {
                    char base = decomposed.charAt(j);
                    if (Character.getType(base) == Character.NON_SPACING_MARK) {
                        continue;
                    }
                    if (!allowed(base)) {
                        throw new Iso20022DataException(
                                "%s contains a character that cannot be transliterated to the SEPA character set (position %d)"
                                        .formatted(path, i + 1));
                    }
                    replaced.append(base);
                }
            }
        }
        return replaced.toString();
    }
}
