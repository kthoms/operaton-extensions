/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs an outbound call: parameters in, result parameters out. Shared by the connector and the delegate, so both behave
 * the same.
 */
public final class TelegramActions {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramActions.class);

    private static final int MAX_LOGGED_ID_LENGTH = 200;

    private TelegramActions() {}

    /**
     * Validates the parameters, calls the Bot API and maps the answer.
     *
     * <p>The result has {@code ok} (always {@code true}; failures throw) and, when the answer is a message,
     * {@code messageId}, {@code chatId}, {@code date} (epoch seconds) and, for documents and photos, {@code fileId}.
     *
     * @param registry the configured bots
     * @param parameters the call's parameters, see the README
     * @param strict whether an unknown parameter is an error (connector) or ignored (delegate)
     * @param extra parameter names the caller handles itself
     * @throws BpmnError when Telegram answers with a failure that {@code bpmnErrorOn} selects
     * @throws TelegramApiException for every other error answer
     * @throws TelegramException for invalid parameters or a failure to reach Telegram
     */
    public static Map<String, Object> execute(
            TelegramBotRegistry registry, Map<String, Object> parameters, boolean strict, Set<String> extra) {
        return execute(registry, parameters, strict, extra, call -> {});
    }

    /**
     * Like {@link #execute(TelegramBotRegistry, Map, boolean, Set)}, but hands the parsed call to {@code beforeCall}
     * first. The hook runs before anything is sent, so it can refuse a call whose result could not be stored.
     *
     * @param beforeCall inspects the call before it is made; an exception it throws stops the call
     */
    public static Map<String, Object> execute(
            TelegramBotRegistry registry,
            Map<String, Object> parameters,
            boolean strict,
            Set<String> extra,
            Consumer<TelegramCall> beforeCall) {
        TelegramCall call = TelegramParams.parse(parameters, strict, extra, registry);
        beforeCall.accept(call);
        TelegramClient client = registry.bot(call.bot());
        Object result;
        try {
            result = client.execute(call);
        } catch (TelegramApiException e) {
            TelegramErrorKind kind = TelegramErrorKind.of(e.errorCode());
            if (kind != null && call.bpmnErrorOn().contains(kind)) {
                throw new BpmnError(kind.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
        return results(call, result);
    }

    /**
     * Maps the answer. Telegram has confirmed the call (ok:true) when this runs, so a failure now would make the job
     * retry send the message again (ERR-9): an answer that cannot be read fully is logged at WARN and the variables it
     * would have filled stay unset.
     */
    static Map<String, Object> results(TelegramCall call, Object result) {
        TelegramOperation operation = call.operation();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        if (result instanceof Boolean) {
            return out;
        }
        if (!(result instanceof Map<?, ?> message)) {
            LOG.warn(
                    "Telegram {} to chat {} was confirmed (ok:true) but the answer is not a message (type {}):"
                            + " leaving messageId, chatId, date and fileId unset.",
                    operation.method(),
                    sanitise(call.fields().get("chat_id")),
                    result == null ? "none" : result.getClass().getSimpleName());
            return out;
        }
        Object messageId = message.get("message_id");
        if (!(messageId instanceof Number id)) {
            LOG.warn(
                    "Telegram {} to chat {} was confirmed (ok:true) but the answer has no numeric message_id:"
                            + " leaving messageId unset.",
                    operation.method(),
                    sanitise(call.fields().get("chat_id")));
        } else {
            out.put("messageId", id.longValue());
        }
        if (message.get("chat") instanceof Map<?, ?> chat && chat.get("id") instanceof Number chatId) {
            out.put("chatId", chatId.longValue());
        } else {
            warnUnreadable(call, "chat.id", "chatId");
        }
        if (message.get("date") instanceof Number date) {
            out.put("date", date.longValue());
        } else {
            warnUnreadable(call, "date", "date");
        }
        if (operation == TelegramOperation.SEND_DOCUMENT || operation == TelegramOperation.SEND_PHOTO) {
            String fileId = fileId(operation, message);
            if (fileId != null) {
                out.put("fileId", fileId);
            } else {
                warnUnreadable(
                        call,
                        operation == TelegramOperation.SEND_PHOTO ? "photo[].file_id" : "document.file_id",
                        "fileId");
            }
        }
        return out;
    }

    /** ERR-9: the call is confirmed, a field that is missing or not of the documented type leaves its variable unset. */
    private static void warnUnreadable(TelegramCall call, String field, String variable) {
        LOG.warn(
                "Telegram {} to chat {} was confirmed (ok:true) but the answer has no usable '{}' (missing or not of the"
                        + " documented type): leaving {} unset.",
                call.operation().method(),
                sanitise(call.fields().get("chat_id")),
                field,
                variable);
    }

    /** An external id for a log line: control characters replaced, cut to {@value #MAX_LOGGED_ID_LENGTH} characters. */
    private static String sanitise(Object id) {
        if (id == null) {
            return "";
        }
        String clean = id.toString().replaceAll("\\p{Cntrl}", "_");
        return clean.length() <= MAX_LOGGED_ID_LENGTH ? clean : clean.substring(0, MAX_LOGGED_ID_LENGTH);
    }

    private static String fileId(TelegramOperation operation, Map<?, ?> message) {
        if (operation == TelegramOperation.SEND_DOCUMENT
                && message.get("document") instanceof Map<?, ?> document
                && document.get("file_id") instanceof String id) {
            return id;
        }
        if (operation == TelegramOperation.SEND_PHOTO
                && message.get("photo") instanceof List<?> sizes
                && !sizes.isEmpty()) {
            // the sizes are ordered from small to large; the last one is the original
            Object largest = sizes.get(sizes.size() - 1);
            if (largest instanceof Map<?, ?> photo && photo.get("file_id") instanceof String id) {
                return id;
            }
        }
        return null;
    }
}
