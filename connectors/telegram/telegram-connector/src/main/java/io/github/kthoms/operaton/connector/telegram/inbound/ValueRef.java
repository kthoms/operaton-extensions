/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import io.github.kthoms.operaton.connector.telegram.TelegramException;
import java.util.regex.Matcher;

/**
 * A reference to a value of an update, used in a route's {@code businessKey}, {@code correlationKeys} and {@code
 * variables}: {@code chatId}, {@code userId}, {@code messageId} and {@code updateId} (numbers), {@code username}, {@code
 * firstName}, {@code text}, {@code data}, {@code callbackQueryId} (text), or {@code group:<name>} for a named group of
 * the route's pattern.
 */
final class ValueRef {

    private enum Kind {
        CHAT_ID("chatId"),
        USER_ID("userId"),
        MESSAGE_ID("messageId"),
        UPDATE_ID("updateId"),
        USERNAME("username"),
        FIRST_NAME("firstName"),
        TEXT("text"),
        DATA("data"),
        CALLBACK_QUERY_ID("callbackQueryId"),
        GROUP("group");

        private final String name;

        Kind(String name) {
            this.name = name;
        }
    }

    private final Kind kind;
    private final String group;
    private final String source;

    private ValueRef(Kind kind, String group, String source) {
        this.kind = kind;
        this.group = group;
        this.source = source;
    }

    /**
     * Parses a reference and checks that it can exist for the route's update type.
     *
     * @throws TelegramException for an unknown reference, one the update type never carries, or a group the pattern
     *     does not define
     */
    static ValueRef parse(String text, UpdateType type, java.util.Set<String> groups) {
        String ref = text == null ? "" : text.trim();
        if (ref.startsWith("group:")) {
            String name = ref.substring("group:".length());
            if (!groups.contains(name)) {
                throw new TelegramException("'" + ref + "' names a group the route's "
                        + (type.isTextual() ? "text-pattern" : "data-pattern") + " does not define; defined: "
                        + groups);
            }
            return new ValueRef(Kind.GROUP, name, ref);
        }
        for (Kind kind : Kind.values()) {
            if (kind != Kind.GROUP && kind.name.equals(ref)) {
                boolean fits = switch (kind) {
                    case TEXT -> type.isTextual();
                    case DATA, CALLBACK_QUERY_ID -> type == UpdateType.CALLBACK_QUERY;
                    default -> true;
                };
                if (!fits) {
                    throw new TelegramException("'" + ref + "' is not available in " + type.field() + " updates");
                }
                return new ValueRef(kind, null, ref);
            }
        }
        throw new TelegramException(
                "Unknown value reference '" + ref
                        + "'; use chatId, userId, messageId, updateId, username, firstName, text, data, callbackQueryId or group:<name>");
    }

    /**
     * Reads the value, unchanged: text is never cut. Whether it fits where it goes (a variable, the business key, a
     * correlation key) is the {@link UpdateDispatcher}'s decision.
     *
     * @throws UpdateRejectedException when the update does not carry the value
     */
    Object eval(TelegramUpdate update, Matcher matcher, String routeId) {
        Object value = switch (kind) {
            case CHAT_ID -> update.chatId();
            case USER_ID -> update.userId();
            case MESSAGE_ID -> update.messageId();
            case UPDATE_ID -> update.updateId();
            case USERNAME -> update.username();
            case FIRST_NAME -> update.firstName();
            case TEXT -> update.text();
            case DATA -> update.data();
            case CALLBACK_QUERY_ID -> update.callbackQueryId();
            case GROUP -> matcher == null ? null : matcher.group(group);
        };
        if (value == null) {
            throw new UpdateRejectedException("Route '" + routeId + "' maps '" + source + "', but update "
                    + update.updateId() + " does not carry it");
        }
        return value;
    }

    /** The reference as configured, for messages. */
    String source() {
        return source;
    }
}
