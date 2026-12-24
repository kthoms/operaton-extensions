/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * Amounts as exact decimals: an amount is parsed as {@link BigDecimal} and written as a plain string, never through a
 * floating point number, and is never rounded (more decimals than the currency has fail). Not API.
 */
public final class Money {

    private static final int MAX_DIGITS = 40;
    private static final int MAX_SCALE = 30;
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    private Money() {}

    /**
     * A positive amount in a currency.
     *
     * @param currency the ISO 4217 code
     * @param value the amount, with exactly the currency's number of decimals
     */
    public record Amount(String currency, BigDecimal value) {

        /** The amount as a plain decimal string with the currency's decimals ({@code 10.00}, {@code 1500} for JPY). */
        public String plain() {
            return value.toPlainString();
        }

        /**
         * The amount in minor units of a provider that counts {@code digits} decimals for the currency ({@code 1000} for
         * 10.00 EUR with 2 digits).
         *
         * @param context names the operation in messages
         * @param digits the provider's number of decimals of the currency
         * @throws PaymentsException when the amount has more decimals than {@code digits} (it is never rounded) or is
         *     beyond what a 64 bit number holds; the message names the parameter, never its value
         */
        public long minorUnits(String context, int digits) {
            BigDecimal scaled = value.movePointRight(digits);
            if (scaled.stripTrailingZeros().scale() > 0) {
                throw new PaymentsException(context + ": parameter 'amount' has more than the " + digits
                        + " decimal(s) that the provider counts for " + currency + "; amounts are never rounded");
            }
            try {
                return scaled.longValueExact();
            } catch (ArithmeticException e) {
                throw new PaymentsException(
                        context + ": parameter 'amount' is too large for the provider's minor units", e);
            }
        }
    }

    /**
     * Parses the amount of a call: a decimal string and an ISO 4217 currency code.
     *
     * @param context names the operation in messages
     * @throws PaymentsException when the currency is no ISO 4217 code with decimals, or the amount is no positive
     *     decimal number with at most the currency's number of decimals
     */
    public static Amount parse(String context, String amount, String currency) {
        return parse(context, amount, currency, Money::fractionDigits);
    }

    /**
     * As {@link #parse(String, String, String)} with the provider's own number of decimals for the currency.
     *
     * @param decimals the provider's decimals of a currency, for example {@link #paypalFractionDigits}
     */
    public static Amount parse(
            String context, String amount, String currency, BiFunction<String, String, Integer> decimals) {
        int digits = decimals.apply(context, currency);
        if (amount == null || amount.isBlank()) {
            throw new PaymentsException(context + ": parameter 'amount' is required");
        }
        String text = amount.trim();
        if (text.length() > MAX_DIGITS) {
            throw new PaymentsException(context + ": parameter 'amount' is too long");
        }
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new PaymentsException(context + ": parameter 'amount' must be a decimal number such as 10.00");
        }
        if (absurdExponent(decimal)) {
            // before any scale arithmetic: setScale of 1e600000000 would build a number of 600 million digits
            throw new PaymentsException(context + ": parameter 'amount' has an absurd exponent");
        }
        if (decimal.signum() <= 0) {
            throw new PaymentsException(context + ": parameter 'amount' must be greater than zero");
        }
        if (decimal.stripTrailingZeros().scale() > digits) {
            throw new PaymentsException(context + ": parameter 'amount' has more than the " + digits
                    + " decimal(s) that " + currency + " has; amounts are never rounded");
        }
        return new Amount(currency, decimal.setScale(digits));
    }

    /**
     * Whether the decimal carries an exponent that no amount needs. {@code BigDecimal} accepts {@code 1E+999999999}
     * in 12 characters, and every operation that aligns scales or prints it in plain notation then allocates a
     * number of that many digits. The single check of every amount that is parsed from text.
     */
    private static boolean absurdExponent(BigDecimal decimal) {
        return Math.abs((long) decimal.scale()) > MAX_SCALE;
    }

    /** The number of decimals of the ISO 4217 currency. */
    public static int fractionDigits(String context, String currency) {
        if (currency == null || !CURRENCY.matcher(currency).matches()) {
            throw new PaymentsException(
                    context + ": parameter 'currency' must be an ISO 4217 code of three upper case letters");
        }
        try {
            int digits = Currency.getInstance(currency).getDefaultFractionDigits();
            if (digits < 0) {
                throw new PaymentsException(context + ": the currency has no decimals defined by ISO 4217");
            }
            return digits;
        } catch (IllegalArgumentException e) {
            throw new PaymentsException(context + ": parameter 'currency' is no ISO 4217 currency");
        }
    }

    /** An amount a provider reported as a decimal string ({@code "328.18"}), as a plain decimal string. */
    public static String plain(String context, Object amount) {
        if (amount == null || amount.toString().isBlank()) {
            throw new PaymentsException(context + ": the provider reported no amount");
        }
        String text = amount.toString().trim();
        if (text.length() > MAX_DIGITS) {
            throw new PaymentsException(context + ": the provider reported an amount that is too long");
        }
        try {
            BigDecimal decimal = new BigDecimal(text);
            if (absurdExponent(decimal)) {
                throw new PaymentsException(context + ": the provider reported an amount with an absurd exponent");
            }
            return decimal.toPlainString();
        } catch (NumberFormatException e) {
            throw new PaymentsException(context + ": the provider reported an amount that is no decimal number");
        }
    }

    /**
     * The number of decimals Adyen counts for the currency. It is the ISO 4217 number except for the currencies in
     * Adyen's table (https://docs.adyen.com/development-resources/currency-codes) that differ from it: CLP and ISK
     * have 2, CVE and IDR have 0.
     */
    public static int adyenFractionDigits(String context, String currency) {
        int iso = fractionDigits(context, currency);
        return switch (currency) {
            case "CLP", "ISK" -> 2;
            case "CVE", "IDR" -> 0;
            default -> iso;
        };
    }

    /**
     * The number of decimals PayPal accepts for the currency: the ISO 4217 number except for HUF, TWD and JPY, which
     * PayPal takes without decimals (https://developer.paypal.com/api/rest/reference/currency-codes/).
     */
    public static int paypalFractionDigits(String context, String currency) {
        int iso = fractionDigits(context, currency);
        return switch (currency) {
            case "HUF", "TWD", "JPY" -> 0;
            default -> iso;
        };
    }

    /**
     * An amount Adyen reported in minor units ({@code 1000} for 10.00 EUR), as a plain decimal string with the
     * decimals the call's amount has (those of ISO 4217: {@code 1500} for 150000 CLP, {@code 10000.00} for 10000 IDR),
     * or with as many as it needs when it has finer ones.
     */
    public static String fromAdyenMinorUnits(String context, Object minor, String currency) {
        if (minor == null || minor.toString().isBlank()) {
            throw new PaymentsException(context + ": the provider reported no amount");
        }
        String text = minor.toString().trim();
        if (text.length() > MAX_DIGITS) {
            throw new PaymentsException(context + ": the provider reported an amount that is too long");
        }
        int adyenDigits = adyenFractionDigits(context, currency);
        try {
            BigDecimal decimal = new BigDecimal(text);
            if (absurdExponent(decimal)) {
                throw new PaymentsException(context + ": the provider reported an amount with an absurd exponent");
            }
            decimal = decimal.movePointLeft(adyenDigits);
            int iso = fractionDigits(context, currency);
            if (decimal.stripTrailingZeros().scale() <= iso) {
                decimal = decimal.setScale(iso); // exact: the amount has no finer decimals than ISO 4217's
            }
            return decimal.toPlainString();
        } catch (NumberFormatException e) {
            throw new PaymentsException(context + ": the provider reported an amount that is no number");
        }
    }
}
