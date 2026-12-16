/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.operation;

import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformException;
import java.util.Locale;

/** The operations of the connector: the kind of expression a call evaluates. */
public enum TransformOperation {

    /** A JSONata expression on JSON. */
    JSONATA,

    /** An XSLT 1.0 stylesheet on XML. */
    XSLT,

    /** An XPath 1.0 expression on XML. */
    XPATH,

    /** A JSON Pointer (RFC 6901) on JSON. */
    JSON_POINTER;

    /**
     * @throws DataTransformException when the name is not an operation
     */
    public static TransformOperation parse(String name) {
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new DataTransformException(
                    "Unknown operation '%s'; known: JSONATA, XSLT, XPATH, JSON_POINTER".formatted(name), e);
        }
    }

    /** Whether the operation works on XML. */
    public boolean isXml() {
        return this == XSLT || this == XPATH;
    }
}
