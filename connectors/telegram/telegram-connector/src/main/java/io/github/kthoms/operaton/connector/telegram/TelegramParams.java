/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import io.github.kthoms.operaton.connector.telegram.internal.Json;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Turns the parameters of a service task (connector input parameters or the local variables of a delegate task)
 * into a validated {@link TelegramCall}. Nothing is defaulted silently: a missing required parameter, a parameter that
 * does not apply to the method, an unknown parameter (strict mode) and an invalid value are errors that name the
 * parameter.
 */
public final class TelegramParams {

    private static final Set<String> COMMON = Set.of("config", "method", "bpmnErrorOn");

    private static final Map<TelegramOperation, Set<String>> BY_OPERATION = Map.of(
            TelegramOperation.SEND_MESSAGE,
            Set.of(
                    "chatId",
                    "messageThreadId",
                    "disableNotification",
                    "replyToMessageId",
                    "text",
                    "parseMode",
                    "inlineKeyboard",
                    "disableLinkPreview"),
            TelegramOperation.SEND_DOCUMENT,
            Set.of(
                    "chatId",
                    "messageThreadId",
                    "disableNotification",
                    "replyToMessageId",
                    "document",
                    "fileName",
                    "contentType",
                    "caption",
                    "parseMode",
                    "inlineKeyboard"),
            TelegramOperation.SEND_PHOTO,
            Set.of(
                    "chatId",
                    "messageThreadId",
                    "disableNotification",
                    "replyToMessageId",
                    "photo",
                    "fileName",
                    "contentType",
                    "caption",
                    "parseMode",
                    "inlineKeyboard"),
            TelegramOperation.EDIT_MESSAGE_TEXT,
            Set.of("chatId", "messageId", "text", "parseMode", "inlineKeyboard", "disableLinkPreview"),
            TelegramOperation.DELETE_MESSAGE,
            Set.of("chatId", "messageId"),
            TelegramOperation.ANSWER_CALLBACK_QUERY,
            Set.of("callbackQueryId", "text", "showAlert"));

    private static final int MAX_CALLBACK_DATA_BYTES = 64;

    private final Map<String, Object> values;

    private TelegramParams(Map<String, Object> values) {
        this.values = values;
    }

    /**
     * Parses the parameters.
     *
     * @param raw the parameters; entries with a {@code null} value count as absent
     * @param strict whether a parameter that no method knows is an error (the connector) or ignored (the delegate,
     *     which reads all local variables)
     * @param extra names that are accepted although the method does not use them (delegate-only parameters)
     * @param bots the configured bots, for the defaults of the chosen one
     * @throws TelegramException for any invalid input
     */
    public static TelegramCall parse(
            Map<String, Object> raw, boolean strict, Set<String> extra, TelegramBotRegistry bots) {
        Map<String, Object> values = new LinkedHashMap<>();
        raw.forEach((name, value) -> {
            if (value != null) {
                values.put(name, value);
            }
        });
        TelegramParams p = new TelegramParams(values);
        TelegramOperation operation = TelegramOperation.of(p.requiredString("method"));
        Set<String> allowed = new LinkedHashSet<>(COMMON);
        allowed.addAll(BY_OPERATION.get(operation));
        allowed.addAll(extra);
        if (strict) {
            Set<String> every = new LinkedHashSet<>(COMMON);
            BY_OPERATION.values().forEach(every::addAll);
            for (String name : values.keySet()) {
                if (!allowed.contains(name)) {
                    throw new TelegramException(
                            every.contains(name)
                                    ? "Parameter '" + name + "' does not apply to " + operation.method()
                                    : "Unknown parameter '" + name + "' for " + operation.method());
                }
            }
        }
        String bot = p.optionalString("config");
        TelegramBotConfig config = bots.bot(bot).config();
        Set<TelegramErrorKind> bpmnErrorOn = p.bpmnErrorOn();

        Map<String, Object> fields = new LinkedHashMap<>();
        TelegramCall.Upload upload = null;
        switch (operation) {
            case SEND_MESSAGE -> {
                chat(p, config, fields);
                sendOptions(p, fields);
                fields.put("text", p.requiredText("text"));
                parseMode(p, config, fields);
                linkPreview(p, fields);
                keyboard(p, fields);
            }
            case SEND_DOCUMENT, SEND_PHOTO -> {
                chat(p, config, fields);
                sendOptions(p, fields);
                String field = operation == TelegramOperation.SEND_DOCUMENT ? "document" : "photo";
                upload = file(p, field, config, fields);
                if (p.has("caption")) {
                    fields.put("caption", p.requiredText("caption"));
                    parseMode(p, config, fields);
                }
                keyboard(p, fields);
            }
            case EDIT_MESSAGE_TEXT -> {
                chat(p, config, fields);
                fields.put("message_id", p.requiredPositiveLong("messageId"));
                fields.put("text", p.requiredText("text"));
                parseMode(p, config, fields);
                linkPreview(p, fields);
                keyboard(p, fields);
            }
            case DELETE_MESSAGE -> {
                chat(p, config, fields);
                fields.put("message_id", p.requiredPositiveLong("messageId"));
            }
            case ANSWER_CALLBACK_QUERY -> {
                fields.put("callback_query_id", p.requiredText("callbackQueryId"));
                if (p.has("text")) {
                    fields.put("text", p.requiredText("text"));
                }
                if (p.has("showAlert")) {
                    fields.put("show_alert", p.bool("showAlert"));
                }
            }
        }
        return new TelegramCall(operation, bot, fields, upload, bpmnErrorOn);
    }

    private static void chat(TelegramParams p, TelegramBotConfig config, Map<String, Object> fields) {
        Object chatId = p.has("chatId") ? p.chatId("chatId", p.values.get("chatId")) : null;
        if (chatId == null
                && config.getDefaultChatId() != null
                && !config.getDefaultChatId().isBlank()) {
            chatId = p.chatId("default-chat-id", config.getDefaultChatId());
        }
        if (chatId == null) {
            throw new TelegramException(
                    "Parameter 'chatId' is required: the call names none and the bot has no" + " default-chat-id");
        }
        fields.put("chat_id", chatId);
    }

    private static void sendOptions(TelegramParams p, Map<String, Object> fields) {
        if (p.has("messageThreadId")) {
            fields.put("message_thread_id", p.requiredPositiveLong("messageThreadId"));
        }
        if (p.has("disableNotification")) {
            fields.put("disable_notification", p.bool("disableNotification"));
        }
        if (p.has("replyToMessageId")) {
            Map<String, Object> reply = new LinkedHashMap<>();
            reply.put("message_id", p.requiredPositiveLong("replyToMessageId"));
            fields.put("reply_parameters", reply);
        }
    }

    private static void parseMode(TelegramParams p, TelegramBotConfig config, Map<String, Object> fields) {
        String mode = p.optionalString("parseMode");
        if (mode == null
                && config.getDefaultParseMode() != null
                && !config.getDefaultParseMode().isBlank()) {
            mode = config.getDefaultParseMode();
        }
        if (mode != null) {
            fields.put("parse_mode", parseMode(mode));
        }
    }

    /** The canonical spelling of a parse mode. */
    static String parseMode(String mode) {
        return switch (mode.trim().toLowerCase(Locale.ROOT)) {
            case "html" -> "HTML";
            case "markdownv2" -> "MarkdownV2";
            case "markdown" -> "Markdown";
            default ->
                throw new TelegramException("Invalid parse mode '" + mode
                        + "'; use HTML, MarkdownV2 or Markdown (or leave it out for plain text)");
        };
    }

    private static void linkPreview(TelegramParams p, Map<String, Object> fields) {
        if (p.has("disableLinkPreview") && p.bool("disableLinkPreview")) {
            Map<String, Object> options = new LinkedHashMap<>();
            options.put("is_disabled", true);
            fields.put("link_preview_options", options);
        }
    }

    private static void keyboard(TelegramParams p, Map<String, Object> fields) {
        if (p.has("inlineKeyboard")) {
            fields.put("reply_markup", inlineKeyboard(p.values.get("inlineKeyboard")));
        }
    }

    /**
     * Builds the Bot API's {@code InlineKeyboardMarkup}. {@code raw} is a list of rows, each a list of buttons; a list of
     * buttons alone is one row; a text is parsed as JSON of that shape. A button is a map with {@code text} and either
     * {@code callbackData} (1 to 64 bytes) or {@code url}.
     */
    static Map<String, Object> inlineKeyboard(Object raw) {
        Object value = raw;
        if (value instanceof CharSequence text) {
            value = Json.read(text.toString());
        }
        if (!(value instanceof Collection<?> rows)) {
            throw new TelegramException("Parameter 'inlineKeyboard' must be a list of button rows");
        }
        List<Object> built = new ArrayList<>();
        boolean maps = !rows.isEmpty() && rows.stream().allMatch(Map.class::isInstance);
        if (maps) {
            built.add(row(rows));
        } else {
            for (Object row : rows) {
                if (!(row instanceof Collection<?> buttons)) {
                    throw new TelegramException(
                            "Parameter 'inlineKeyboard' must be a list of rows (lists of buttons) or one list of buttons");
                }
                built.add(row(buttons));
            }
        }
        Map<String, Object> markup = new LinkedHashMap<>();
        markup.put("inline_keyboard", built);
        return markup;
    }

    private static List<Object> row(Collection<?> buttons) {
        if (buttons.isEmpty()) {
            throw new TelegramException("A row of 'inlineKeyboard' has no button");
        }
        List<Object> row = new ArrayList<>();
        for (Object button : buttons) {
            if (!(button instanceof Map<?, ?> map)) {
                throw new TelegramException(
                        "A button of 'inlineKeyboard' must be a map with text and callbackData or url");
            }
            for (Object key : map.keySet()) {
                if (!Set.of("text", "callbackData", "url").contains(String.valueOf(key))) {
                    throw new TelegramException(
                            "Unknown button key '" + key + "' in 'inlineKeyboard'; use text, callbackData or url");
                }
            }
            Object text = map.get("text");
            Object data = map.get("callbackData");
            Object url = map.get("url");
            if (text == null || text.toString().isBlank()) {
                throw new TelegramException("A button of 'inlineKeyboard' needs a text");
            }
            if ((data == null) == (url == null)) {
                throw new TelegramException("The button '" + text + "' needs exactly one of callbackData and url");
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("text", text.toString());
            if (data != null) {
                int bytes = data.toString().getBytes(StandardCharsets.UTF_8).length;
                if (bytes < 1 || bytes > MAX_CALLBACK_DATA_BYTES) {
                    throw new TelegramException("callbackData of the button '" + text + "' is " + bytes
                            + " bytes; Telegram accepts 1 to " + MAX_CALLBACK_DATA_BYTES);
                }
                out.put("callback_data", data.toString());
            } else {
                if (url.toString().isBlank()) {
                    throw new TelegramException("The url of the button '" + text + "' is blank");
                }
                out.put("url", url.toString());
            }
            row.add(out);
        }
        return row;
    }

    private static TelegramCall.Upload file(
            TelegramParams p, String field, TelegramBotConfig config, Map<String, Object> fields) {
        Object source = p.values.get(field);
        if (source == null) {
            throw new TelegramException(
                    "Parameter '" + field + "' is required: a file_id, an HTTP URL, bytes or a file" + " variable");
        }
        if (source instanceof CharSequence reference) {
            if (reference.toString().isBlank()) {
                throw new TelegramException("Parameter '" + field + "' is blank");
            }
            fields.put(field, reference.toString().trim());
            return null;
        }
        String fileName = p.optionalString("fileName");
        String contentType = p.optionalString("contentType");
        byte[] content;
        if (source instanceof byte[] bytes) {
            content = bytes;
        } else if (source instanceof FileValue file) {
            fileName = fileName != null ? fileName : file.getFilename();
            contentType = contentType != null ? contentType : file.getMimeType();
            content = read(field, file.getValue(), config.getMaxUploadBytes());
        } else if (source instanceof InputStream stream) {
            content = read(field, stream, config.getMaxUploadBytes());
        } else {
            throw new TelegramException("Parameter '" + field
                    + "' must be a file_id or URL (text), bytes, an input stream or a file variable, not "
                    + source.getClass().getName());
        }
        if (content.length == 0) {
            throw new TelegramException("The file of parameter '" + field + "' is empty");
        }
        if (content.length > config.getMaxUploadBytes()) {
            throw new TelegramException("The file of parameter '" + field + "' is " + content.length
                    + " bytes, more than max-upload-bytes " + config.getMaxUploadBytes());
        }
        if (fileName == null || fileName.isBlank()) {
            throw new TelegramException(
                    "Parameter 'fileName' is required when '" + field + "' is not a file_id, a URL or a file variable");
        }
        return new TelegramCall.Upload(
                field,
                content,
                fileName,
                contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType);
    }

    private static byte[] read(String field, InputStream stream, long max) {
        if (stream == null) {
            throw new TelegramException("The file variable of parameter '" + field + "' has no content");
        }
        try (stream) {
            byte[] content = stream.readNBytes((int) Math.min(max + 1, Integer.MAX_VALUE - 8));
            if (content.length > max) {
                throw new TelegramException(
                        "The file of parameter '" + field + "' is larger than max-upload-bytes " + max);
            }
            return content;
        } catch (IOException e) {
            throw new TelegramException(
                    "Cannot read the file of parameter '" + field + "': "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    private boolean has(String name) {
        return values.containsKey(name);
    }

    private String optionalString(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence) && !(value instanceof Number) && !(value instanceof Boolean)) {
            throw new TelegramException("Parameter '" + name + "' must be a text");
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private String requiredString(String name) {
        String value = optionalString(name);
        if (value == null) {
            throw new TelegramException("Parameter '" + name + "' is required");
        }
        return value;
    }

    /** A required text that is kept as given (not trimmed), but not blank. */
    private String requiredText(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            throw new TelegramException("Parameter '" + name + "' is required and must not be blank");
        }
        if (!(value instanceof CharSequence) && !(value instanceof Number) && !(value instanceof Boolean)) {
            throw new TelegramException("Parameter '" + name + "' must be a text");
        }
        return value.toString();
    }

    private long requiredPositiveLong(String name) {
        Object value = values.get(name);
        if (value == null) {
            throw new TelegramException("Parameter '" + name + "' is required");
        }
        long number;
        if (value instanceof Number n && n.doubleValue() == n.longValue()) {
            number = n.longValue();
        } else if (value instanceof CharSequence text) {
            try {
                number = Long.parseLong(text.toString().trim());
            } catch (NumberFormatException e) {
                throw new TelegramException("Parameter '" + name + "' must be a whole number");
            }
        } else {
            throw new TelegramException("Parameter '" + name + "' must be a whole number");
        }
        if (number < 1) {
            throw new TelegramException("Parameter '" + name + "' must be positive");
        }
        return number;
    }

    private boolean bool(String name) {
        Object value = values.get(name);
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof CharSequence text) {
            String normalized = text.toString().trim().toLowerCase(Locale.ROOT);
            if (normalized.equals("true") || normalized.equals("false")) {
                return Boolean.parseBoolean(normalized);
            }
        }
        throw new TelegramException("Parameter '" + name + "' must be true or false");
    }

    private Object chatId(String name, Object value) {
        if (value instanceof Number n && n.doubleValue() == n.longValue()) {
            return n.longValue();
        }
        if (value instanceof CharSequence text) {
            String id = text.toString().trim();
            if (id.matches("-?\\d+")) {
                return Long.parseLong(id);
            }
            if (id.matches("@[A-Za-z0-9_]{2,}")) {
                return id;
            }
        }
        throw new TelegramException("'" + name + "' must be a numeric chat id or @channelusername");
    }

    private Set<TelegramErrorKind> bpmnErrorOn() {
        Object value = values.get("bpmnErrorOn");
        if (value == null) {
            return EnumSet.noneOf(TelegramErrorKind.class);
        }
        List<String> names = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            collection.forEach(item -> names.add(String.valueOf(item)));
        } else {
            for (String part : value.toString().split("[,;]")) {
                names.add(part);
            }
        }
        Set<TelegramErrorKind> kinds = EnumSet.noneOf(TelegramErrorKind.class);
        for (String name : names) {
            if (!name.isBlank()) {
                kinds.add(TelegramErrorKind.parse(name));
            }
        }
        return kinds;
    }
}
