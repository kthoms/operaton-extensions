/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Amounts as exact decimal strings: every amount a provider reports is parsed as {@link BigDecimal} and written
 * as a plain string ({@code -1300.50}), never through a floating point number. Not API.
 */
public final class Money {

    private static final int MAX_DIGITS = 40;
    private static final int MAX_SCALE = 30;

    private Money() {}

    /** An amount reported as a decimal string ({@code "328.18"}), as a plain decimal string. */
    public static String plain(String context, Object amount) {
        if (amount == null || amount.toString().isBlank()) {
            throw new OpenBankingException(context + ": the provider reported no amount");
        }
        String text = amount.toString().trim();
        if (text.length() > MAX_DIGITS) {
            throw new OpenBankingException(context + ": the provider reported an amount that is too long");
        }
        try {
            BigDecimal decimal = new BigDecimal(text);
            if (Math.abs((long) decimal.scale()) > MAX_SCALE) {
                throw new OpenBankingException(context + ": the provider reported an amount with an absurd exponent");
            }
            return decimal.toPlainString();
        } catch (NumberFormatException e) {
            throw new OpenBankingException(context + ": the provider reported an amount that is no decimal number");
        }
    }

    /**
     * An amount reported as an exact number ({@code unscaledValue} and {@code scale}, as Tink does): {@code
     * unscaledValue * 10^-scale}, so {@code 1300} with scale {@code 1} is {@code 130.0} and {@code 19} with scale
     * {@code -3} is {@code 19000}.
     */
    public static String exact(String context, Object unscaledValue, Object scale) {
        if (unscaledValue == null || scale == null) {
            throw new OpenBankingException(
                    context + ": the provider reported an amount without unscaledValue or scale");
        }
        try {
            int exponent = Integer.parseInt(scale.toString().trim());
            if (Math.abs(exponent) > MAX_SCALE) {
                throw new OpenBankingException(context + ": the provider reported an amount with an absurd scale");
            }
            String digits = unscaledValue.toString().trim();
            if (digits.length() > MAX_DIGITS) {
                throw new OpenBankingException(context + ": the provider reported an amount that is too long");
            }
            return new BigDecimal(new BigInteger(digits), exponent).toPlainString();
        } catch (NumberFormatException e) {
            throw new OpenBankingException(context + ": the provider reported an amount that is no exact number");
        }
    }
}
