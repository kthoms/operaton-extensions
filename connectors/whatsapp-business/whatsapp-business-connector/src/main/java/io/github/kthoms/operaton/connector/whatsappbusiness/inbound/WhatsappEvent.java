/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.inbound;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One event of a webhook delivery: a customer message ({@link Reply}) or the status of a sent message ({@link
 * Status}). Parsed from the delivery before any of them is handled, so a malformed delivery handles nothing.
 */
sealed interface WhatsappEvent {

    Logger LOG = LoggerFactory.getLogger(WhatsappEvent.class);

    /** The unique id used to drop a duplicate delivery. */
    String eventId();

    /** The epoch second WhatsApp reports; {@code 0} when it reports none. */
    long timestamp();

    /**
     * A message from a customer.
     *
     * @param from the sender, digits only, as WhatsApp reports it
     * @param id the message id
     * @param type {@code text}, {@code button}, {@code interactive}, {@code image}, ...
     * @param text the text, the button's text or the chosen option's title; {@code null} when there is none
     * @param payload the quick-reply payload or the chosen option's id; {@code null} when there is none
     * @param replyTo the id of the message this one answers; {@code null} when it answers none
     */
    record Reply(String from, String id, long timestamp, String type, String text, String payload, String replyTo)
            implements WhatsappEvent {
        @Override
        public String eventId() {
            return "m:" + id;
        }
    }

    /**
     * The status of a message the business sent.
     *
     * @param id the id of the sent message
     * @param status {@code sent}, {@code delivered}, {@code read}, {@code failed} or {@code deleted}
     * @param errorCode the error code of a failed message; {@code null} otherwise
     * @param errorTitle the error title of a failed message; {@code null} otherwise
     */
    record Status(String id, long timestamp, String status, String errorCode, String errorTitle)
            implements WhatsappEvent {
        @Override
        public String eventId() {
            return "s:" + id + ":" + status;
        }
    }

    /**
     * Extracts the events for one phone number from a delivery.
     *
     * @throws WhatsappBusinessException when the delivery is not a WhatsApp Business account notification
     */
    static List<WhatsappEvent> parse(Map<String, Object> delivery, String phoneNumberId) {
        if (!"whatsapp_business_account".equals(delivery.get("object"))) {
            throw new WhatsappBusinessException("not a whatsapp_business_account notification");
        }
        List<WhatsappEvent> events = new ArrayList<>();
        for (Map<String, Object> entry : objects(delivery, "entry", true)) {
            for (Map<String, Object> change : objects(entry, "changes", false)) {
                if (!"messages".equals(change.get("field")) || !(change.get("value") instanceof Map<?, ?> raw)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> value = (Map<String, Object>) raw;
                String sentTo = value.get("metadata") instanceof Map<?, ?> metadata
                                && (metadata.get("phone_number_id") instanceof String
                                        || metadata.get("phone_number_id") instanceof Number)
                        ? String.valueOf(metadata.get("phone_number_id")).strip()
                        : null;
                if (sentTo == null || sentTo.isEmpty()) {
                    // without the number we cannot tell whether the event is for this account: not handled
                    LOG.warn("WhatsApp Business: a webhook change without metadata.phone_number_id is ignored");
                    continue;
                }
                if (!phoneNumberId.equals(sentTo)) {
                    continue; // another number of the same app: not ours
                }
                for (Map<String, Object> message : objects(value, "messages", false)) {
                    events.add(reply(message));
                }
                for (Map<String, Object> status : objects(value, "statuses", false)) {
                    events.add(status(status));
                }
            }
        }
        return events;
    }

    private static Reply reply(Map<String, Object> message) {
        String from = required(message, "from");
        String id = required(message, "id");
        String type = text(message, "type");
        String text = null;
        String payload = null;
        if ("text".equals(type) && message.get("text") instanceof Map<?, ?> body) {
            text = body.get("body") instanceof String s ? s : null;
        } else if ("button".equals(type) && message.get("button") instanceof Map<?, ?> button) {
            text = button.get("text") instanceof String s ? s : null;
            payload = button.get("payload") instanceof String s ? s : null;
        } else if ("interactive".equals(type) && message.get("interactive") instanceof Map<?, ?> interactive) {
            Object chosen = "button_reply".equals(interactive.get("type"))
                    ? interactive.get("button_reply")
                    : interactive.get("list_reply");
            if (chosen instanceof Map<?, ?> choice) {
                text = choice.get("title") instanceof String s ? s : null;
                payload = choice.get("id") instanceof String s ? s : null;
            }
        }
        String replyTo =
                message.get("context") instanceof Map<?, ?> context && context.get("id") instanceof String s ? s : null;
        return new Reply(from, id, seconds(message), type == null ? "unknown" : type, text, payload, replyTo);
    }

    private static Status status(Map<String, Object> status) {
        String errorCode = null;
        String errorTitle = null;
        if (status.get("errors") instanceof List<?> errors
                && !errors.isEmpty()
                && errors.get(0) instanceof Map<?, ?> first) {
            errorCode = first.get("code") != null ? String.valueOf(first.get("code")) : null;
            errorTitle = first.get("title") instanceof String s ? s : null;
        }
        return new Status(required(status, "id"), seconds(status), required(status, "status"), errorCode, errorTitle);
    }

    private static List<Map<String, Object>> objects(Map<String, Object> parent, String name, boolean required) {
        Object value = parent.get(name);
        if (value == null) {
            if (required) {
                throw new WhatsappBusinessException("the notification has no '" + name + "'");
            }
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new WhatsappBusinessException("'" + name + "' is not a list");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new WhatsappBusinessException("an element of '" + name + "' is not an object");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) map;
            out.add(object);
        }
        return out;
    }

    private static String required(Map<String, Object> object, String name) {
        String value = text(object, name);
        if (value == null || value.isBlank()) {
            throw new WhatsappBusinessException("an event has no '" + name + "'");
        }
        return value;
    }

    private static String text(Map<String, Object> object, String name) {
        return object.get(name) instanceof String s ? s : null;
    }

    private static long seconds(Map<String, Object> object) {
        Object value = object.get("timestamp");
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.parseLong(s.strip());
            } catch (NumberFormatException e) {
                throw new WhatsappBusinessException("an event has a timestamp that is not a number of seconds", e);
            }
        }
        return 0;
    }
}
