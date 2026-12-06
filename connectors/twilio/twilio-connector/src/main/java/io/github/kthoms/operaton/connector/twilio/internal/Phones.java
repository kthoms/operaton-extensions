/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.internal;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validation and masking of phone numbers. A phone number is personal data: it is never written to a log
 * or an exception message in full. Not API.
 */
public final class Phones {

    /** The prefix that makes a Twilio address a WhatsApp address. */
    public static final String WHATSAPP = "whatsapp:";

    private static final Pattern E164 = Pattern.compile("\\+[1-9][0-9]{6,14}");
    private static final Pattern ALPHANUMERIC_SENDER = Pattern.compile("(?=.*[A-Za-z])[A-Za-z0-9 ]{1,11}");
    /** At least seven digits, optionally separated by single spaces, dots, dashes or brackets. */
    private static final Pattern NUMBER_IN_TEXT = Pattern.compile(
            "(?<![A-Za-z0-9])(whatsapp:)?(\\+)?[0-9](?:[ ().-]{0,2}[0-9]){6,}(?![A-Za-z0-9])",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EMAIL_IN_TEXT = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+");

    private Phones() {}

    /** Whether {@code value} is an E.164 number, optionally with the {@code whatsapp:} prefix. */
    public static boolean isAddress(String value) {
        return E164.matcher(stripWhatsapp(value)).matches();
    }

    public static boolean isE164(String value) {
        return E164.matcher(value).matches();
    }

    /** Whether {@code value} is an alphanumeric sender id (1 to 11 characters with at least one letter). */
    public static boolean isAlphanumericSender(String value) {
        return ALPHANUMERIC_SENDER.matcher(value).matches();
    }

    public static boolean isWhatsapp(String value) {
        return value.regionMatches(true, 0, WHATSAPP, 0, WHATSAPP.length());
    }

    /** {@code value} without the {@code whatsapp:} prefix. */
    public static String stripWhatsapp(String value) {
        return isWhatsapp(value) ? value.substring(WHATSAPP.length()) : value;
    }

    /** The plus sign and the last two digits only, for example {@code +***********78}. */
    public static String mask(String number) {
        if (number == null) {
            return null;
        }
        String prefix = isWhatsapp(number) ? WHATSAPP : "";
        String rest = stripWhatsapp(number);
        boolean plus = rest.startsWith("+");
        String digits = rest.replaceAll("[^0-9A-Za-z]", "");
        if (digits.length() <= 2) {
            return prefix + (plus ? "+" : "") + "**";
        }
        return prefix + (plus ? "+" : "") + "*".repeat(digits.length() - 2) + digits.substring(digits.length() - 2);
    }

    /** {@code text} with every email address replaced by {@code ***@***}, for quoting what Twilio answered. */
    public static String maskEmailsIn(String text) {
        return text == null ? null : EMAIL_IN_TEXT.matcher(text).replaceAll("***@***");
    }

    /**
     * {@code text} with every phone-number-like run of digits masked, for quoting what Twilio answered. Digit runs
     * that are part of a longer alphanumeric token (a SID) are left alone.
     */
    public static String maskIn(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = NUMBER_IN_TEXT.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(mask(matcher.group())));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
