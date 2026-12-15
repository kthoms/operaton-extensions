/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.util.Locale;

/** The type an XPath expression is evaluated to. */
public enum XPathResultType {

    /** The string value of the result; for a node set, of its first node (XPath 1.0 {@code string()}). */
    STRING,

    /** The result as a number; an expression that is not a number fails the call instead of returning NaN. */
    NUMBER,

    /** The result as a boolean (XPath 1.0 {@code boolean()}). */
    BOOLEAN,

    /** A node set as a list of the string values of its nodes, in document order; may be empty. */
    NODESET;

    /**
     * @throws DataTransformException when the name is not a result type
     */
    public static XPathResultType parse(String name) {
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new DataTransformException(
                    "Parameter 'resultType' must be STRING, NUMBER, BOOLEAN or NODESET, got '%s'".formatted(name), e);
        }
    }
}
