/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import java.util.Locale;

/** Shape of the {@code result} of {@code solr-query}. */
public enum ResultFormat {
    /** A list of the documents, each a map of its fields. An empty result is an empty list. */
    DOCUMENTS,
    /**
     * The single matching document as a map. No match fails unless {@code allowEmpty} permits it (result
     * {@code null}); more than one match always fails.
     */
    SINGLE_DOCUMENT;

    /**
     * The format for an input value: {@code documents} or {@code singleDocument} (also {@code single-document},
     * {@code single_document}; case ignored).
     *
     * @throws SolrConnectorException for any other value
     */
    public static ResultFormat parse(Object value) {
        if (value instanceof ResultFormat f) {
            return f;
        }
        String text = String.valueOf(value)
                .trim()
                .toLowerCase(Locale.ROOT)
                .replace("-", "")
                .replace("_", "");
        return switch (text) {
            case "documents" -> DOCUMENTS;
            case "singledocument" -> SINGLE_DOCUMENT;
            default ->
                throw new SolrConnectorException(
                        "Unknown resultFormat '" + value + "'; supported: documents, singleDocument");
        };
    }
}
