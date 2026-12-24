/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.operation;

import io.github.kthoms.operaton.connector.edi.message.EdiOperationException;
import java.util.Arrays;
import java.util.Locale;

/** The operations of the connector. */
public enum EdiOperation {
    /** Read a document into the interchange map model; fails for a document that is not valid. */
    PARSE,
    /** Write an interchange from the map model; envelope trailers are computed. */
    WRITE,
    /** Check syntax, envelope and optionally a schema; the result says what was found. */
    VALIDATE,
    /** Generate the acknowledgement of a received interchange: 997 for X12, CONTRL for EDIFACT. */
    ACKNOWLEDGE;

    /**
     * @throws EdiOperationException for an unknown operation
     */
    public static EdiOperation parse(String text) {
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new EdiOperationException(
                    "Unknown operation '%s'; known: %s".formatted(text, Arrays.toString(values())), e);
        }
    }
}
