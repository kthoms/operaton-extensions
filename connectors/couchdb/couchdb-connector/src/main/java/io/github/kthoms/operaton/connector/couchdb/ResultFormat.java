/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import java.util.Arrays;
import java.util.Locale;

/** Shape of the {@code result} of {@code couchdb-find}. */
public enum ResultFormat {
    /** A list of the documents, each a map. An empty result is an empty list. */
    DOCUMENTS,
    /**
     * The single document as a map. No match fails unless {@code allowEmpty} permits it (result null); more than one
     * matching document always fails.
     */
    SINGLE_DOCUMENT;

    public static ResultFormat parse(Object value) {
        if (value instanceof ResultFormat f) {
            return f;
        }
        String text = String.valueOf(value).trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            return valueOf(text);
        } catch (IllegalArgumentException e) {
            throw new CouchDbConnectorException(
                    "Unknown resultFormat '" + value + "'; supported: " + Arrays.toString(values()), e);
        }
    }
}
