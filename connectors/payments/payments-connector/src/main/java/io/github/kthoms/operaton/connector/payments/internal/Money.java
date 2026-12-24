/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.math.BigDecimal;
import java.util.Currency;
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

        /** The amount in minor units ({@code 1000} for 10.00 EUR). */
        public long minorUnits() {
            return value.movePointRight(value.scale()).longValueExact();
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
        int digits = fractionDigits(context, currency);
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
        if (decimal.signum() <= 0) {
            throw new PaymentsException(context + ": parameter 'amount' must be greater than zero");
        }
        if (decimal.stripTrailingZeros().scale() > digits) {
            throw new PaymentsException(context + ": parameter 'amount' has more than the " + digits
                    + " decimal(s) that " + currency + " has; amounts are never rounded");
        }
        return new Amount(currency, decimal.setScale(digits));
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
            if (Math.abs((long) decimal.scale()) > MAX_SCALE) {
                throw new PaymentsException(context + ": the provider reported an amount with an absurd exponent");
            }
            return decimal.toPlainString();
        } catch (NumberFormatException e) {
            throw new PaymentsException(context + ": the provider reported an amount that is no decimal number");
        }
    }

    /** An amount a provider reported in minor units ({@code 1000} for 10.00 EUR), as a plain decimal string. */
    public static String fromMinorUnits(String context, Object minor, String currency) {
        if (minor == null || minor.toString().isBlank()) {
            throw new PaymentsException(context + ": the provider reported no amount");
        }
        int digits = fractionDigits(context, currency);
        try {
            return new BigDecimal(minor.toString().trim()).movePointLeft(digits).toPlainString();
        } catch (NumberFormatException e) {
            throw new PaymentsException(context + ": the provider reported an amount that is no number");
        }
    }
}
