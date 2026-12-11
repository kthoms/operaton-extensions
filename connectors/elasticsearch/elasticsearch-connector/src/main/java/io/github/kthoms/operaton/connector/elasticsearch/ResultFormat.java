/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import java.util.Arrays;
import java.util.Locale;

/** Shape of the {@code result} of {@code elasticsearch-search}. */
public enum ResultFormat {
    /** A list of the documents (their {@code _source}), each a map. An empty result is an empty list. */
    DOCUMENTS,
    /** A list of the hits, each a map with {@code id}, {@code index}, {@code score} and {@code source}. */
    HITS,
    /**
     * The single document as a map. Zero hits fail unless {@code allowEmpty} permits them (result null); more than one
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
            throw new ElasticsearchConnectorException(
                    "Unknown resultFormat '" + value + "'; supported: " + Arrays.toString(values()), e);
        }
    }
}
