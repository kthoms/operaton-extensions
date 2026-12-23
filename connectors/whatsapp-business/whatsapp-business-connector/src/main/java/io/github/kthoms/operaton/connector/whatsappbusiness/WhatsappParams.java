/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Parses and validates the parameters of a send (connector input or delegate local variables) into a {@link
 * WhatsappCall}. Parameters: {@code to}; either {@code template} with {@code language}, {@code bodyParameters},
 * {@code headerParameters}, {@code quickReplyPayloads}, or {@code text} with {@code previewUrl}; and {@code
 * idempotencyKey}, {@code bpmnErrorOn}. Unknown parameters are rejected when {@code strict}.
 */
final class WhatsappParams {

    /** The longest free-form text message WhatsApp accepts. */
    static final int MAX_TEXT_LENGTH = 4096;

    private static final int MAX_PARAMETER_LENGTH = 1024;
    private static final int MAX_BODY_PARAMETERS = 50;
    private static final int MAX_BUTTONS = 10;
    private static final int MAX_PAYLOAD_LENGTH = 256;
    private static final int MAX_KEY_LENGTH = 200;
    private static final Pattern RECIPIENT = Pattern.compile("\\+?[1-9]\\d{6,14}");
    private static final Pattern TEMPLATE = Pattern.compile("[a-z0-9_]{1,512}");
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}(_[A-Z]{2})?");

    private static final Set<String> KNOWN = Set.of(
            "to",
            "template",
            "language",
            "bodyParameters",
            "headerParameters",
            "quickReplyPayloads",
            "text",
            "previewUrl",
            "idempotencyKey",
            "bpmnErrorOn");

    private WhatsappParams() {}

    static WhatsappCall parse(Map<String, Object> parameters, boolean strict, Set<String> extra) {
        if (strict) {
            for (String name : parameters.keySet()) {
                if (!KNOWN.contains(name) && !extra.contains(name)) {
                    throw new WhatsappBusinessException(
                            "Unknown WhatsApp Business parameter '" + name + "'; supported: " + new TreeSet<>(KNOWN));
                }
            }
        }
        String to = requiredText(parameters, "to");
        if (!RECIPIENT.matcher(to).matches()) {
            throw new WhatsappBusinessException(
                    "Parameter 'to' must be a phone number in international format (digits, optional leading '+', 7 to 15"
                            + " digits)");
        }
        String recipient = to.startsWith("+") ? to.substring(1) : to;
        boolean hasTemplate = present(parameters, "template");
        boolean hasText = present(parameters, "text");
        if (hasTemplate == hasText) {
            throw new WhatsappBusinessException(
                    "Exactly one of the parameters 'template' (a template message) and 'text' (a free-form message inside"
                            + " the 24-hour customer service window) is required");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messaging_product", "whatsapp");
        payload.put("recipient_type", "individual");
        payload.put("to", recipient);
        String description;
        if (hasTemplate) {
            rejectUnless(parameters, "text", "previewUrl");
            payload.put("type", "template");
            payload.put("template", template(parameters));
            description = "template message '" + parameters.get("template") + "'";
        } else {
            rejectUnless(parameters, "language", "bodyParameters", "headerParameters", "quickReplyPayloads");
            String text = requiredText(parameters, "text");
            if (text.length() > MAX_TEXT_LENGTH) {
                throw new WhatsappBusinessException("Parameter 'text' has " + text.length()
                        + " characters; WhatsApp accepts at most " + MAX_TEXT_LENGTH);
            }
            payload.put("type", "text");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("preview_url", bool(parameters, "previewUrl"));
            body.put("body", text);
            payload.put("text", body);
            description = "text message";
        }
        String key = optionalText(parameters, "idempotencyKey");
        if (key != null && key.length() > MAX_KEY_LENGTH) {
            throw new WhatsappBusinessException(
                    "Parameter 'idempotencyKey' must have at most " + MAX_KEY_LENGTH + " characters");
        }
        return new WhatsappCall(payload, bpmnErrorOn(parameters.get("bpmnErrorOn")), key, description);
    }

    private static Map<String, Object> template(Map<String, Object> p) {
        String name = requiredText(p, "template");
        if (!TEMPLATE.matcher(name).matches()) {
            throw new WhatsappBusinessException(
                    "Parameter 'template' must be a template name of lower-case letters, digits and '_'");
        }
        String language = requiredText(p, "language");
        if (!LANGUAGE.matcher(language).matches()) {
            throw new WhatsappBusinessException(
                    "Parameter 'language' must be a WhatsApp language code such as 'en' or 'en_US'");
        }
        Map<String, Object> template = new LinkedHashMap<>();
        template.put("name", name);
        template.put("language", Map.of("code", language));
        List<Object> components = new ArrayList<>();
        List<String> header = texts(p, "headerParameters", 1);
        if (!header.isEmpty()) {
            components.add(component("header", header));
        }
        List<String> body = texts(p, "bodyParameters", MAX_BODY_PARAMETERS);
        if (!body.isEmpty()) {
            components.add(component("body", body));
        }
        List<String> payloads = texts(p, "quickReplyPayloads", MAX_BUTTONS);
        for (int i = 0; i < payloads.size(); i++) {
            if (payloads.get(i).length() > MAX_PAYLOAD_LENGTH) {
                throw new WhatsappBusinessException(
                        "Entry " + i + " of 'quickReplyPayloads' has more than " + MAX_PAYLOAD_LENGTH + " characters");
            }
            Map<String, Object> button = new LinkedHashMap<>();
            button.put("type", "button");
            button.put("sub_type", "quick_reply");
            button.put("index", String.valueOf(i));
            button.put("parameters", List.of(Map.of("type", "payload", "payload", payloads.get(i))));
            components.add(button);
        }
        if (!components.isEmpty()) {
            template.put("components", components);
        }
        return template;
    }

    private static Map<String, Object> component(String type, List<String> values) {
        List<Object> parameters = new ArrayList<>();
        for (String value : values) {
            parameters.add(Map.of("type", "text", "text", value));
        }
        Map<String, Object> component = new LinkedHashMap<>();
        component.put("type", type);
        component.put("parameters", parameters);
        return component;
    }

    private static List<String> texts(Map<String, Object> p, String name, int max) {
        Object value = p.get(name);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new WhatsappBusinessException("Parameter '" + name + "' must be a list of texts");
        }
        if (list.size() > max) {
            throw new WhatsappBusinessException(
                    "Parameter '" + name + "' has " + list.size() + " entries; at most " + max);
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object entry = list.get(i);
            if (entry == null || entry.toString().isEmpty()) {
                throw new WhatsappBusinessException("Entry " + i + " of '" + name + "' is empty");
            }
            String text = entry.toString();
            if (text.length() > MAX_PARAMETER_LENGTH) {
                throw new WhatsappBusinessException(
                        "Entry " + i + " of '" + name + "' has more than " + MAX_PARAMETER_LENGTH + " characters");
            }
            out.add(text);
        }
        return out;
    }

    private static void rejectUnless(Map<String, Object> p, String... names) {
        for (String name : names) {
            if (p.get(name) != null) {
                throw new WhatsappBusinessException("Parameter '" + name + "' does not apply to this kind of message");
            }
        }
    }

    private static boolean present(Map<String, Object> p, String name) {
        Object value = p.get(name);
        return value != null && !value.toString().isBlank();
    }

    private static String requiredText(Map<String, Object> p, String name) {
        String value = optionalText(p, name);
        if (value == null) {
            throw new WhatsappBusinessException("Parameter '" + name + "' is required");
        }
        return value;
    }

    private static String optionalText(Map<String, Object> p, String name) {
        Object value = p.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence) && !(value instanceof Number)) {
            throw new WhatsappBusinessException("Parameter '" + name + "' must be a text");
        }
        String text = value.toString().strip();
        return text.isEmpty() ? null : text;
    }

    private static boolean bool(Map<String, Object> p, String name) {
        Object value = p.get(name);
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().strip();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new WhatsappBusinessException("Parameter '" + name + "' must be true or false");
    }

    private static Set<WhatsappErrorKind> bpmnErrorOn(Object value) {
        Set<WhatsappErrorKind> kinds = EnumSet.noneOf(WhatsappErrorKind.class);
        if (value == null) {
            return kinds;
        }
        List<String> names = new ArrayList<>();
        if (value instanceof Iterable<?> items) {
            for (Object item : items) {
                names.add(String.valueOf(item));
            }
        } else {
            for (String part : value.toString().split(",")) {
                if (!part.isBlank()) {
                    names.add(part);
                }
            }
        }
        for (String name : names) {
            kinds.add(WhatsappErrorKind.parse(name));
        }
        return kinds;
    }
}
