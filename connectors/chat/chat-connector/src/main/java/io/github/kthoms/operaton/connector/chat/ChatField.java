/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

/**
 * One key/value pair of a message, shown as a table-like row.
 *
 * @param title the key
 * @param value the value
 * @param shortField a hint that the value is short enough to sit beside the next field (Mattermost);
 *     other providers ignore it
 */
public record ChatField(String title, String value, boolean shortField) {

    /** Validates both parts. */
    public ChatField {
        if (title == null || title.isBlank()) {
            throw new ChatException("A field needs a non-blank title");
        }
        if (value == null) {
            throw new ChatException("The field '" + title + "' has no value");
        }
    }

    /** A field that is not marked short. */
    public ChatField(String title, String value) {
        this(title, value, false);
    }
}
