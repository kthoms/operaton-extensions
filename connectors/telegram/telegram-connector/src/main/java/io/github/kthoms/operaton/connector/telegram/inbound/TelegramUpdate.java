/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import java.util.Map;

/**
 * A read-only view on one Bot API {@code Update} object (https://core.telegram.org/bots/api#update): the values a route
 * can match on and map. Values the update does not carry are {@code null}.
 */
public final class TelegramUpdate {

    private final long updateId;
    private final UpdateType type;
    private final Long chatId;
    private final Long userId;
    private final String username;
    private final String firstName;
    private final String text;
    private final String data;
    private final Long messageId;
    private final String callbackQueryId;

    private TelegramUpdate(
            long updateId,
            UpdateType type,
            Long chatId,
            Long userId,
            String username,
            String firstName,
            String text,
            String data,
            Long messageId,
            String callbackQueryId) {
        this.updateId = updateId;
        this.type = type;
        this.chatId = chatId;
        this.userId = userId;
        this.username = username;
        this.firstName = firstName;
        this.text = text;
        this.data = data;
        this.messageId = messageId;
        this.callbackQueryId = callbackQueryId;
    }

    /**
     * Reads an update.
     *
     * @throws UpdateRejectedException when the object has no numeric {@code update_id}
     */
    public static TelegramUpdate of(Map<String, Object> update) {
        if (!(update.get("update_id") instanceof Number id)) {
            throw new UpdateRejectedException("The update has no numeric update_id");
        }
        for (UpdateType type : UpdateType.values()) {
            if (!(update.get(type.field()) instanceof Map<?, ?> body)) {
                continue;
            }
            if (type == UpdateType.CALLBACK_QUERY) {
                Map<?, ?> message = map(body.get("message"));
                Map<?, ?> from = map(body.get("from"));
                return new TelegramUpdate(
                        id.longValue(),
                        type,
                        number(map(message == null ? null : message.get("chat")), "id"),
                        number(from, "id"),
                        string(from, "username"),
                        string(from, "first_name"),
                        null,
                        string(body, "data"),
                        number(message, "message_id"),
                        string(body, "id"));
            }
            Map<?, ?> from = map(body.get("from"));
            String text = string(body, "text");
            return new TelegramUpdate(
                    id.longValue(),
                    type,
                    number(map(body.get("chat")), "id"),
                    number(from, "id"),
                    string(from, "username"),
                    string(from, "first_name"),
                    text != null ? text : string(body, "caption"),
                    null,
                    number(body, "message_id"),
                    null);
        }
        return new TelegramUpdate(id.longValue(), null, null, null, null, null, null, null, null, null);
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : null;
    }

    private static Long number(Map<?, ?> map, String key) {
        return map != null && map.get(key) instanceof Number number ? number.longValue() : null;
    }

    private static String string(Map<?, ?> map, String key) {
        return map != null && map.get(key) instanceof String text ? text : null;
    }

    public long updateId() {
        return updateId;
    }

    /** The update's kind, {@code null} for a kind no route can handle (the bot was not asked to receive it). */
    public UpdateType type() {
        return type;
    }

    public Long chatId() {
        return chatId;
    }

    public Long userId() {
        return userId;
    }

    public String username() {
        return username;
    }

    public String firstName() {
        return firstName;
    }

    /** The text of a message, or its caption. */
    public String text() {
        return text;
    }

    /** The callback data of a button press. */
    public String data() {
        return data;
    }

    public Long messageId() {
        return messageId;
    }

    public String callbackQueryId() {
        return callbackQueryId;
    }
}
