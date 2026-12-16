/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.util.Locale;

/** How a JSON result is returned. */
public enum ResultFormat {

    /** JSON objects, arrays and scalars as Java maps, lists, strings, numbers and booleans. */
    VALUE,

    /** The JSON text of the result, as a string. */
    JSON;

    /**
     * @throws DataTransformException when the name is not a format
     */
    public static ResultFormat parse(String name) {
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new DataTransformException(
                    "Parameter 'resultFormat' must be VALUE or JSON, got '%s'".formatted(name), e);
        }
    }
}
