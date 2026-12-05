/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.internal;

import io.github.kthoms.operaton.connector.chat.ChatException;
import io.github.kthoms.operaton.connector.chat.ChatField;
import io.github.kthoms.operaton.connector.chat.ChatLink;
import io.github.kthoms.operaton.connector.chat.ChatMessage;
import io.github.kthoms.operaton.connector.chat.ChatResult;
import io.github.kthoms.operaton.connector.chat.Severity;
import io.github.kthoms.operaton.connector.chat.TextFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Turns the parameters of one {@code chat-send} call into a {@link ChatMessage}, failing loudly on
 * wrong types, unknown names and on anything that looks like a secret or an endpoint: those are
 * configuration, never call input. Not API.
 */
public final class ChatParams {

    /** The parameters a call may carry. */
    public static final Set<String> KNOWN = Set.of(
            "config",
            "channel",
            "text",
            "format",
            "title",
            "severity",
            "color",
            "links",
            "fields",
            "mentions",
            "threadId",
            "broadcast");

    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "webhookurl",
            "webhook-url",
            "webhook_url",
            "url",
            "baseurl",
            "base-url",
            "base_url",
            "headers",
            "secret",
            "apikey",
            "api-key",
            "api_key",
            "password",
            "authorization");

    private ChatParams() {}

    /**
     * Builds the message of a connector call.
     *
     * @param parameters the request parameters
     * @param strict whether names outside {@link #KNOWN} (and {@code extra}) fail the call; the
     *     connector is strict, a delegate reads from all local variables and is not
     * @param extra additional names that are allowed in strict mode
     */
    public static ChatMessage message(Map<String, Object> parameters, boolean strict, Set<String> extra) {
        if (strict) {
            for (String name : parameters.keySet()) {
                if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                    throw new ChatException("chat-send: parameter '" + name
                            + "' is not accepted: tokens, webhook URLs and endpoints are configuration"
                            + " (operaton.extensions.connector.chat.channels.<name>.*), never call input;"
                            + " select the configuration with 'config'");
                }
                if (!KNOWN.contains(name) && !extra.contains(name)) {
                    throw new ChatException(
                            "chat-send: unknown parameter '" + name + "'; known parameters: " + new TreeSet<>(KNOWN));
                }
            }
        }
        ChatMessage.Builder builder = ChatMessage.builder()
                .config(string(parameters, "config"))
                .channel(string(parameters, "channel"))
                .text(string(parameters, "text"))
                .title(string(parameters, "title"))
                .color(string(parameters, "color"))
                .threadId(string(parameters, "threadId"))
                .broadcast(bool(parameters, "broadcast"));
        String format = string(parameters, "format");
        if (format != null) {
            builder.format(TextFormat.parse(format));
        }
        String severity = string(parameters, "severity");
        if (severity != null) {
            builder.severity(Severity.parse(severity));
        }
        links(parameters.get("links")).forEach(builder::link);
        fields(parameters.get("fields")).forEach(builder::field);
        mentions(parameters.get("mentions")).forEach(builder::mention);
        return builder.build();
    }

    private static String string(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Iterable) {
            throw new ChatException("chat-send: parameter '" + name + "' must be text, was "
                    + value.getClass().getSimpleName());
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    private static boolean bool(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.isEmpty() || text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new ChatException("chat-send: parameter '" + name + "' must be a boolean, was '" + value + "'");
    }

    private static List<ChatLink> links(Object raw) {
        List<ChatLink> links = new ArrayList<>();
        Object value = structured("links", raw);
        if (value == null) {
            return links;
        }
        if (value instanceof Map<?, ?> map) {
            if (isRecord(map, "label", "text", "title") && map.containsKey("url")) {
                links.add(link(map));
            } else {
                map.forEach((label, url) ->
                        links.add(new ChatLink(String.valueOf(label), url == null ? null : url.toString())));
            }
            return links;
        }
        for (Object element : iterable("links", value)) {
            if (!(element instanceof Map<?, ?> map)) {
                throw new ChatException("chat-send: each entry of 'links' must be an object with label and url, was "
                        + typeName(element));
            }
            links.add(link(map));
        }
        return links;
    }

    private static ChatLink link(Map<?, ?> map) {
        Object label = first(map, "label", "text", "title");
        Object url = map.get("url");
        return new ChatLink(label == null ? null : label.toString(), url == null ? null : url.toString());
    }

    private static List<ChatField> fields(Object raw) {
        List<ChatField> fields = new ArrayList<>();
        Object value = structured("fields", raw);
        if (value == null) {
            return fields;
        }
        if (value instanceof Map<?, ?> map) {
            if (isRecord(map, "title", "key", "name") && map.containsKey("value")) {
                fields.add(field(map));
            } else {
                map.forEach(
                        (key, v) -> fields.add(new ChatField(String.valueOf(key), v == null ? null : v.toString())));
            }
            return fields;
        }
        for (Object element : iterable("fields", value)) {
            if (!(element instanceof Map<?, ?> map)) {
                throw new ChatException("chat-send: each entry of 'fields' must be an object with title and value, was "
                        + typeName(element));
            }
            fields.add(field(map));
        }
        return fields;
    }

    private static ChatField field(Map<?, ?> map) {
        Object title = first(map, "title", "key", "name");
        Object value = map.get("value");
        Object shortField = map.get("short");
        return new ChatField(
                title == null ? null : title.toString(),
                value == null ? null : value.toString(),
                shortField != null && Boolean.parseBoolean(shortField.toString()));
    }

    private static List<String> mentions(Object raw) {
        List<String> mentions = new ArrayList<>();
        if (raw == null) {
            return mentions;
        }
        if (raw instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.isEmpty()) {
                return mentions;
            }
            if (trimmed.startsWith("[")) {
                for (Object element : iterable("mentions", Json.read(trimmed))) {
                    mentions.add(String.valueOf(element));
                }
            } else {
                for (String part : trimmed.split(",")) {
                    if (!part.isBlank()) {
                        mentions.add(part.trim());
                    }
                }
            }
            return mentions;
        }
        for (Object element : iterable("mentions", raw)) {
            if (element != null && !element.toString().isBlank()) {
                mentions.add(element.toString());
            }
        }
        return mentions;
    }

    /** A JSON text becomes its parsed structure; maps and iterables stay as they are; blank is absent. */
    private static Object structured(String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Map || raw instanceof Iterable) {
            return raw;
        }
        String text = raw.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Json.read(text);
        } catch (ChatException e) {
            throw new ChatException(
                    "chat-send: parameter '" + name + "' must be a list, a map or a JSON text: " + e.getMessage(), e);
        }
    }

    private static Iterable<?> iterable(String name, Object value) {
        if (value instanceof Iterable<?> iterable) {
            return iterable;
        }
        throw new ChatException("chat-send: parameter '" + name + "' must be a list, was " + typeName(value));
    }

    private static boolean isRecord(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            if (map.containsKey(key)) {
                return true;
            }
        }
        return false;
    }

    private static Object first(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            if (map.get(key) != null) {
                return map.get(key);
            }
        }
        return null;
    }

    private static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    /** The result of a call as the parameters or variables it produces; see the README. */
    public static Map<String, Object> resultMap(ChatResult result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", result.ok());
        out.put("messageId", result.messageId());
        out.put("threadId", result.threadId());
        out.put("channel", result.channel());
        out.put("status", result.status());
        out.put("provider", result.provider());
        out.put("responseBody", result.responseBody());
        return out;
    }
}
