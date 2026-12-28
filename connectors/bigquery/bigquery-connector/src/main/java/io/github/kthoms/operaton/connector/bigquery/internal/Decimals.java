/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import java.math.BigDecimal;

/**
 * Guards against decimals whose exponent is huge: {@code new BigDecimal("1e500000000")} is cheap to create, but its
 * plain text, its integer value or a {@code setScale} computes ten to that power (CPU and memory exhaustion). BigQuery
 * itself stores at most 76 integer digits and 38 fractional digits (BIGNUMERIC). Not API.
 */
public final class Decimals {

    /** The most integer digits a BigQuery decimal has (BIGNUMERIC: 76). */
    private static final int MAX_INTEGER_DIGITS = 76;

    /** The most fractional digits a BigQuery decimal has (BIGNUMERIC: 38). */
    private static final int MAX_SCALE = 38;

    private Decimals() {}

    /** Parses a decimal; fails for a malformed text or one beyond BigQuery's range. */
    public static BigDecimal parse(String text) {
        return check(new BigDecimal(text));
    }

    /**
     * @return {@code value}
     * @throws BigqueryConnectorException when its magnitude or scale is beyond what BigQuery stores
     */
    public static BigDecimal check(BigDecimal value) {
        long integerDigits = (long) value.precision() - value.scale();
        if (integerDigits > MAX_INTEGER_DIGITS || value.scale() > MAX_SCALE) {
            throw new BigqueryConnectorException("The decimal " + abbreviated(value)
                    + " is beyond what BigQuery stores (at most " + MAX_INTEGER_DIGITS + " integer and " + MAX_SCALE
                    + " fractional digits)");
        }
        return value;
    }

    private static String abbreviated(BigDecimal value) {
        // toString is scientific for a large exponent and never expands it
        String text = value.toString();
        return text.length() > 60 ? text.substring(0, 60) + "..." : text;
    }
}
