/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.util.Locale;

/** How the message text is interpreted. */
public enum TextFormat {
    /** Shown as typed; characters with a meaning to the chat system are escaped where it allows. */
    PLAIN,
    /** Common Markdown ({@code **bold**}, {@code [label](url)}, lists), translated to the provider's dialect. */
    MARKDOWN;

    /**
     * Parses {@code plain}, {@code text}, {@code markdown} or {@code md}, ignoring case.
     *
     * @throws ChatException for anything else
     */
    public static TextFormat parse(String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "plain", "text", "plaintext" -> PLAIN;
            case "markdown", "md" -> MARKDOWN;
            default -> throw new ChatException("Unknown text format '" + value + "'; use plain or markdown");
        };
    }
}
