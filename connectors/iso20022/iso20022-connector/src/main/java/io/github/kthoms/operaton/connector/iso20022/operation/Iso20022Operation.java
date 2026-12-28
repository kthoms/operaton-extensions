/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.operation;

import io.github.kthoms.operaton.connector.iso20022.message.Iso20022OperationException;
import java.util.Arrays;
import java.util.Locale;

/** The operations of the connector. */
public enum Iso20022Operation {
    /** Generate a SEPA credit transfer, pain.001.001.09. */
    GENERATE_PAIN001,
    /** Generate a SEPA direct debit, pain.008.001.08. */
    GENERATE_PAIN008,
    /** Parse a bank statement, camt.053.001.08. */
    PARSE_CAMT053,
    /** Parse a debit/credit notification, camt.054.001.08. */
    PARSE_CAMT054;

    /**
     * @throws Iso20022OperationException for an unknown operation
     */
    public static Iso20022Operation parse(String text) {
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Iso20022OperationException(
                    "Unknown operation '%s'; known: %s".formatted(text, Arrays.toString(values())), e);
        }
    }

    boolean generates() {
        return this == GENERATE_PAIN001 || this == GENERATE_PAIN008;
    }
}
