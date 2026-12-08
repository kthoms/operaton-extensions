/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Validation and masking of phone numbers and sender ids. Stateless. */
public final class PhoneNumbers {

    /** E.164: '+', a country code not starting with 0, 7 to 15 digits in total. */
    private static final Pattern E164 = Pattern.compile("\\+[1-9][0-9]{6,14}");

    /** An alphanumeric sender id: 1 to 11 letters, digits or spaces, at least one letter. */
    private static final Pattern ALPHANUMERIC_SENDER = Pattern.compile("(?=.*[A-Za-z])[A-Za-z0-9 ]{1,11}");

    /** Digit runs that look like a phone number inside free text (provider error messages). */
    private static final Pattern NUMBER_IN_TEXT = Pattern.compile("\\+?[0-9][0-9 ()-]{5,18}[0-9]");

    private PhoneNumbers() {}

    /** Whether {@code number} is an E.164 number. */
    public static boolean isE164(String number) {
        return number != null && E164.matcher(number).matches();
    }

    /**
     * Returns {@code number} when it is an E.164 number.
     *
     * @throws SmsException naming {@code field} (never the full number) otherwise
     */
    public static String requireE164(String number, String field) {
        if (number == null || number.isBlank()) {
            throw new SmsException("The SMS parameter '" + field + "' is missing");
        }
        if (!isE164(number)) {
            throw new SmsException("The SMS parameter '" + field + "' (" + mask(number)
                    + ") is not an E.164 number such as +12025550123: '+', country code, 7 to 15 digits,"
                    + " no spaces");
        }
        return number;
    }

    /**
     * Returns {@code sender} when it is an E.164 number or an alphanumeric sender id (1 to 11 letters,
     * digits or spaces with at least one letter).
     */
    public static String requireSender(String sender, String field) {
        if (sender == null || sender.isBlank()) {
            throw new SmsException("The SMS parameter '" + field + "' is missing");
        }
        if (!isE164(sender) && !ALPHANUMERIC_SENDER.matcher(sender).matches()) {
            throw new SmsException("The SMS parameter '" + field + "' (" + mask(sender)
                    + ") is neither an E.164 number nor an alphanumeric sender id of 1 to 11 characters");
        }
        return sender;
    }

    /**
     * Masks a phone number for logs and error messages: the first three and the last two characters stay
     * ({@code +49*********78} for {@code +4915112345678}). Text of five characters or less is masked completely.
     */
    public static String mask(String number) {
        if (number == null) {
            return "null";
        }
        if (number.length() <= 5) {
            return "*".repeat(number.length());
        }
        return number.substring(0, 3) + "*".repeat(number.length() - 5) + number.substring(number.length() - 2);
    }

    /** Masks everything in {@code text} that looks like a phone number. */
    public static String maskAll(String text) {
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
