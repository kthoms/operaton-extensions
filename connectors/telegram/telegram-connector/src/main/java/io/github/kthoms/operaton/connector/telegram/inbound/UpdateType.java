/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

/** The kinds of update a route can handle: the field of the Bot API's {@code Update} object that carries them. */
public enum UpdateType {
    /** A new message in a chat with the bot. */
    MESSAGE("message", true),
    /** A message that was edited. */
    EDITED_MESSAGE("edited_message", true),
    /** A post in a channel the bot is an administrator of. */
    CHANNEL_POST("channel_post", true),
    /** A press on an inline keyboard button that carries callback data. */
    CALLBACK_QUERY("callback_query", false);

    private final String field;
    private final boolean text;

    UpdateType(String field, boolean text) {
        this.field = field;
        this.text = text;
    }

    /** The name in the Bot API's {@code allowed_updates} and in the {@code Update} object. */
    public String field() {
        return field;
    }

    /** Whether the update carries message text (a {@code textPattern} applies) rather than callback data. */
    public boolean isTextual() {
        return text;
    }
}
