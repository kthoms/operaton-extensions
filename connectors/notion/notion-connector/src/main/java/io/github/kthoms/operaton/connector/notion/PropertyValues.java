/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Converts between process values and the page property values of the Notion API: plain values with a
 * named type become property value objects ({@code {"title":[{"type":"text","text":{"content":"x"}}]}},
 * see "Page properties" in the Notion API reference), and the property objects of an answer become plain
 * values. Stateless. Not API.
 */
final class PropertyValues {

    /** The longest {@code content} of one rich text object, in characters (Notion's limit). */
    static final int RICH_TEXT_LIMIT = 2000;

    /** The most rich text objects of one property or block (Notion's limit). */
    static final int RICH_TEXT_ELEMENTS = 100;

    /** The property types a plain value can be converted to. */
    static final Set<String> WRITABLE = Set.of(
            "title",
            "rich_text",
            "number",
            "checkbox",
            "select",
            "status",
            "multi_select",
            "date",
            "url",
            "email",
            "phone_number");

    private PropertyValues() {}

    /** The rich text array of {@code text}: objects of at most {@value #RICH_TEXT_LIMIT} characters. */
    static List<Object> richText(String operation, String what, String text) {
        List<Object> result = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + RICH_TEXT_LIMIT);
            // never split a surrogate pair
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            Map<String, Object> content = new LinkedHashMap<>();
            content.put("content", text.substring(start, end));
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("type", "text");
            element.put("text", content);
            result.add(element);
            start = end;
        }
        if (result.size() > RICH_TEXT_ELEMENTS) {
            throw new NotionException(operation + ": " + what + " is longer than "
                    + (long) RICH_TEXT_LIMIT * RICH_TEXT_ELEMENTS + " characters, the most Notion accepts in one text");
        }
        return result;
    }

    /**
     * The property value object for a plain value of the given Notion type.
     *
     * @throws NotionException for an unknown type or a value that does not fit it
     */
    static Map<String, Object> toNotion(String operation, String name, String type, Object value) {
        if (!WRITABLE.contains(type)) {
            throw new NotionException(operation + ": propertyTypes names the unsupported type '" + type
                    + "' for property '" + name + "'; supported: " + new TreeSet<>(WRITABLE)
                    + " (for any other type pass a Notion property value object)");
        }
        if (value instanceof Map || value instanceof byte[]) {
            throw new NotionException(
                    operation + ": property '" + name + "' has a plain value of type " + Params.typeName(value));
        }
        Object converted = switch (type) {
            case "title", "rich_text" ->
                value == null ? List.of() : richText(operation, "property '" + name + "'", value.toString());
            case "number" -> value == null ? null : number(operation, name, value);
            case "checkbox" -> checkbox(operation, name, value);
            case "select", "status" -> value == null ? null : Map.of("name", text(operation, name, value));
            case "multi_select" -> options(operation, name, value);
            case "date" -> value == null ? null : Map.of("start", date(operation, name, value));
            default -> value == null ? null : text(operation, name, value); // url, email, phone_number
        };
        Map<String, Object> property = new LinkedHashMap<>();
        property.put(type, converted);
        return property;
    }

    private static String text(String operation, String name, Object value) {
        if (value instanceof Iterable) {
            throw new NotionException(operation + ": property '" + name + "' needs a single value, not a list");
        }
        String text = value.toString();
        if (text.isBlank()) {
            throw new NotionException(operation + ": property '" + name + "' has a blank value; use null to clear it");
        }
        return text;
    }

    private static Object number(String operation, String name, Object value) {
        if (value instanceof Number number && !(value instanceof Double d && (d.isNaN() || d.isInfinite()))) {
            return number;
        }
        try {
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            throw new NotionException(operation + ": property '" + name + "' (number) needs a number");
        }
    }

    private static Object checkbox(String operation, String name, Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        String text = value == null ? "" : value.toString().trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new NotionException(operation + ": property '" + name + "' (checkbox) needs true or false");
    }

    private static Object options(String operation, String name, Object value) {
        List<Object> options = new ArrayList<>();
        if (value == null) {
            return options;
        }
        Iterable<?> entries = value instanceof Iterable<?> iterable
                ? iterable
                : List.of(value.toString().split(","));
        for (Object entry : entries) {
            if (entry == null || entry instanceof Map || entry instanceof Iterable) {
                throw new NotionException(operation + ": property '" + name + "' (multi_select) needs a list of names");
            }
            String option = entry.toString().trim();
            if (option.isEmpty()) {
                continue;
            }
            if (option.indexOf(',') >= 0) {
                throw new NotionException(
                        operation + ": a multi_select option of property '" + name + "' must not contain a comma");
            }
            options.add(Map.of("name", option));
        }
        return options;
    }

    private static String date(String operation, String name, Object value) {
        if (value instanceof Instant
                || value instanceof OffsetDateTime
                || value instanceof ZonedDateTime
                || value instanceof LocalDate) {
            return value.toString();
        }
        if (value instanceof java.sql.Date date) {
            // java.sql.Date has no time part, and its toInstant() throws
            return date.toLocalDate().toString();
        }
        if (value instanceof java.sql.Time) {
            throw new NotionException(operation + ": property '" + name
                    + "' of type date needs a date, a date-time or an instant, not a java.sql.Time");
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        return text(operation, name, value);
    }

    // --- answers ----------------------------------------------------------------------------

    /**
     * The plain value of a property object of an answer.
     *
     * @throws NotionException for a property type that has no plain value
     */
    static Object fromNotion(String operation, String name, Object property) {
        if (!(property instanceof Map<?, ?> map) || !(map.get("type") instanceof String type)) {
            throw new NotionException(operation + ": property '" + name + "' of the answer has no type");
        }
        Object value = map.get(type);
        return switch (type) {
            case "title", "rich_text" -> plainText(operation, name, value);
            case "number", "checkbox", "url", "email", "phone_number", "created_time", "last_edited_time" -> value;
            case "select", "status" -> value == null ? null : nameOf(operation, name, value);
            case "multi_select" -> names(operation, name, value);
            case "date" -> value == null ? null : dateStart(operation, name, value);
            case "formula" -> formula(operation, name, value);
            default ->
                throw new NotionException(operation + ": property '" + name + "' has the type '" + type
                        + "', which 'fields' cannot flatten (supported: title, rich_text, number, checkbox, select,"
                        + " status, multi_select, date, url, email, phone_number, created_time, last_edited_time,"
                        + " formula); read it from the full JSON of the result");
        };
    }

    private static String plainText(String operation, String name, Object value) {
        if (!(value instanceof List<?> elements)) {
            throw new NotionException(operation + ": property '" + name + "' of the answer is not a rich text array");
        }
        StringBuilder text = new StringBuilder();
        for (Object element : elements) {
            if (!(element instanceof Map<?, ?> map) || !(map.get("plain_text") instanceof String plain)) {
                throw new NotionException(
                        operation + ": property '" + name + "' of the answer has a rich text without plain_text");
            }
            text.append(plain);
        }
        return text.toString();
    }

    private static String nameOf(String operation, String name, Object value) {
        if (!(value instanceof Map<?, ?> map) || !(map.get("name") instanceof String option)) {
            throw new NotionException(operation + ": property '" + name + "' of the answer has an option without name");
        }
        return option;
    }

    private static List<String> names(String operation, String name, Object value) {
        if (!(value instanceof List<?> list)) {
            throw new NotionException(operation + ": property '" + name + "' of the answer is not an option list");
        }
        List<String> names = new ArrayList<>();
        for (Object option : list) {
            names.add(nameOf(operation, name, option));
        }
        return names;
    }

    private static String dateStart(String operation, String name, Object value) {
        if (!(value instanceof Map<?, ?> map) || !(map.get("start") instanceof String start)) {
            throw new NotionException(operation + ": property '" + name + "' of the answer has a date without start");
        }
        return start;
    }

    private static Object formula(String operation, String name, Object value) {
        if (!(value instanceof Map<?, ?> map) || !(map.get("type") instanceof String type)) {
            throw new NotionException(operation + ": property '" + name + "' of the answer has a formula without type");
        }
        return switch (type) {
            case "string", "number", "boolean" -> map.get(type);
            case "date" -> map.get("date") == null ? null : dateStart(operation, name, map.get("date"));
            default ->
                throw new NotionException(
                        operation + ": property '" + name + "' has the formula result type '" + type + "'");
        };
    }
}
