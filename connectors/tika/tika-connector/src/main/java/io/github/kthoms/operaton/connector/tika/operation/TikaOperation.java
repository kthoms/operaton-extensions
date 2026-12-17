/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.operation;

import io.github.kthoms.operaton.connector.tika.document.TikaOperationException;
import java.util.Arrays;
import java.util.Locale;

/** The operations of the connector, the value of the {@code operation} parameter. */
public enum TikaOperation {
    /** Detects the media type of a document. */
    DETECT,
    /** Extracts the plain text of a document. */
    EXTRACT_TEXT,
    /** Extracts the metadata of a document into a map. */
    EXTRACT_METADATA,
    /** Detects the language of a text or of a document's text. */
    DETECT_LANGUAGE;

    /**
     * Parses an operation name, case-insensitively, with {@code -} accepted for {@code _}.
     *
     * @throws TikaOperationException for an unknown name
     */
    public static TikaOperation parse(String name) {
        String normalized = name.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        for (TikaOperation operation : values()) {
            if (operation.name().equals(normalized)) {
                return operation;
            }
        }
        throw new TikaOperationException("Unknown operation; known: %s".formatted(Arrays.toString(values())));
    }
}
