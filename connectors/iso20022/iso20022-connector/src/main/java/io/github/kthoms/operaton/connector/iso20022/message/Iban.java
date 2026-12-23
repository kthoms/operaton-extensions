/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import java.util.Map;
import java.util.regex.Pattern;

/** IBAN validation: the country's length and the ISO 7064 mod 97-10 checksum. Only SEPA countries are accepted. */
final class Iban {

    /** The SEPA countries and the length of their IBANs. */
    private static final Map<String, Integer> SEPA_LENGTHS = Map.ofEntries(
            Map.entry("AD", 24),
            Map.entry("AT", 20),
            Map.entry("BE", 16),
            Map.entry("BG", 22),
            Map.entry("CH", 21),
            Map.entry("CY", 28),
            Map.entry("CZ", 24),
            Map.entry("DE", 22),
            Map.entry("DK", 18),
            Map.entry("EE", 20),
            Map.entry("ES", 24),
            Map.entry("FI", 18),
            Map.entry("FR", 27),
            Map.entry("GB", 22),
            Map.entry("GI", 23),
            Map.entry("GR", 27),
            Map.entry("HR", 21),
            Map.entry("HU", 28),
            Map.entry("IE", 22),
            Map.entry("IS", 26),
            Map.entry("IT", 27),
            Map.entry("LI", 21),
            Map.entry("LT", 20),
            Map.entry("LU", 20),
            Map.entry("LV", 21),
            Map.entry("MC", 27),
            Map.entry("ME", 22),
            Map.entry("MK", 19),
            Map.entry("MT", 31),
            Map.entry("NL", 18),
            Map.entry("NO", 15),
            Map.entry("PL", 28),
            Map.entry("PT", 25),
            Map.entry("RO", 24),
            Map.entry("RS", 22),
            Map.entry("SE", 24),
            Map.entry("SI", 19),
            Map.entry("SK", 24),
            Map.entry("SM", 27),
            Map.entry("VA", 22));

    private static final Pattern SHAPE = Pattern.compile("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}");

    private Iban() {}

    /** The IBAN without spaces, in upper case. */
    static String normalize(String value) {
        return value.replaceAll("\\s", "").toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * Checks a normalized IBAN.
     *
     * @return {@code null} when valid, otherwise the reason, which never contains the IBAN
     */
    static String problem(String iban) {
        if (!SHAPE.matcher(iban).matches()) {
            return "is not an IBAN (two letters, two digits, then letters and digits)";
        }
        Integer length = SEPA_LENGTHS.get(iban.substring(0, 2));
        if (length == null) {
            return "has a country code that is not a SEPA country";
        }
        if (iban.length() != length) {
            return "has the wrong length for its country";
        }
        if (mod97(iban.substring(4) + iban.substring(0, 4)) != 1) {
            return "has an invalid checksum";
        }
        return null;
    }

    /** The mod 97 of the string read as a number with A=10 ... Z=35. */
    static int mod97(String text) {
        int remainder = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int digit = Character.digit(c, 36);
            if (digit < 0) {
                throw new IllegalArgumentException("not alphanumeric");
            }
            remainder = (digit < 10 ? remainder * 10 + digit : remainder * 100 + digit) % 97;
        }
        return remainder;
    }
}
