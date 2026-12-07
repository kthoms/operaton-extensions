/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Binds values into a SOQL template. The template comes from the process model; values come from
 * process variables and are never spliced in as text: each placeholder {@code :name} outside a
 * string literal is replaced by a SOQL literal rendered from its typed value, strings quoted and
 * escaped per
 * <a href="https://developer.salesforce.com/docs/atlas.en-us.soql_sosl.meta/soql_sosl/sforce_api_calls_soql_select_quotedstringescapes.htm">Quoted
 * String Escape Sequences</a>, so a value cannot end its literal and change the query (SOQL
 * injection). Not API.
 *
 * <p>Rendering: {@code null} → {@code null}; {@link Boolean} → {@code true}/{@code false}; integral
 * and decimal numbers → plain digits (NaN and infinity fail); {@link CharSequence} → {@code
 * 'escaped'}; {@link LocalDate} → {@code 2026-01-15}; {@link Date}, {@link Instant}, {@link
 * OffsetDateTime}, {@link ZonedDateTime} → a UTC date-time {@code 2026-01-15T10:00:00Z} (seconds
 * precision); a collection or array of those → {@code (v1, v2)} for {@code IN}. Anything else
 * fails loudly. A {@code %} or {@code _} inside a string value keeps its wildcard meaning in a
 * {@code LIKE} comparison; it cannot leave the literal.
 */
final class Soql {

    private static final Pattern NUMBER = Pattern.compile("-?[0-9]+(\\.[0-9]+)?");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private Soql() {}

    /**
     * Renders the template with its parameters.
     *
     * @param operation the operation id for messages
     * @param template the SOQL with {@code :name} placeholders
     * @param parameters the values by placeholder name; every placeholder needs one and every
     *     value must be used
     * @throws SalesforceException for an unbound placeholder, an unused parameter, an unterminated
     *     string literal or a value that has no SOQL literal; messages name placeholders, never values
     */
    static String bind(String operation, String template, Map<String, Object> parameters) {
        StringBuilder out = new StringBuilder(template.length() + 32);
        Set<String> used = new LinkedHashSet<>();
        boolean inString = false;
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < template.length()) {
                    out.append(template.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == '\'') {
                    inString = false;
                }
                i++;
                continue;
            }
            if (c == '\'') {
                inString = true;
                out.append(c);
                i++;
                continue;
            }
            if (c == ':' && i + 1 < template.length() && isNameStart(template.charAt(i + 1))) {
                int end = i + 1;
                while (end < template.length() && isNamePart(template.charAt(end))) {
                    end++;
                }
                String name = template.substring(i + 1, end);
                if (!parameters.containsKey(name)) {
                    throw new SalesforceException(
                            operation + ": the query placeholder ':" + name + "' has no value in 'parameters'");
                }
                used.add(name);
                out.append(literal(operation, name, parameters.get(name), true));
                i = end;
                continue;
            }
            out.append(c);
            i++;
        }
        if (inString) {
            throw new SalesforceException(operation + ": the query has an unterminated string literal");
        }
        for (String name : parameters.keySet()) {
            if (!used.contains(name)) {
                throw new SalesforceException(operation + ": parameter '" + name
                        + "' in 'parameters' is not used by the query (no placeholder ':" + name + "')");
            }
        }
        return out.toString();
    }

    private static boolean isNameStart(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_';
    }

    private static boolean isNamePart(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9');
    }

    /** The SOQL literal of one value. */
    static String literal(String operation, String name, Object value, boolean allowList) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Boolean b) {
            return b.toString();
        }
        if (value instanceof CharSequence || value instanceof Character) {
            return quote(operation, name, value.toString());
        }
        if (value instanceof Number number) {
            return number(operation, name, number);
        }
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        if (value instanceof Date date) {
            return dateTime(date.toInstant());
        }
        if (value instanceof Instant instant) {
            return dateTime(instant);
        }
        if (value instanceof OffsetDateTime dateTime) {
            return dateTime(dateTime.toInstant());
        }
        if (value instanceof ZonedDateTime dateTime) {
            return dateTime(dateTime.toInstant());
        }
        if (allowList && (value instanceof Collection<?> || value instanceof Object[])) {
            Collection<?> values = value instanceof Object[] array ? List.of(array) : (Collection<?>) value;
            if (values.isEmpty()) {
                throw new SalesforceException(
                        operation + ": the value of ':" + name + "' is an empty list; SOQL has no empty IN list");
            }
            StringBuilder list = new StringBuilder("(");
            boolean first = true;
            for (Object element : values) {
                if (!first) {
                    list.append(", ");
                }
                first = false;
                list.append(literal(operation, name, element, false));
            }
            return list.append(')').toString();
        }
        throw new SalesforceException(operation + ": the value of ':" + name + "' has no SOQL literal (type "
                + Params.typeName(value) + "); use text, a number, a boolean, a date, a date-time or a list of those");
    }

    private static String number(String operation, String name, Number number) {
        String text;
        if (number instanceof Double || number instanceof Float) {
            double d = number.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new SalesforceException(operation + ": the value of ':" + name + "' is not a finite number");
            }
            text = Json.plain(new BigDecimal(number.toString()));
        } else if (number instanceof BigDecimal decimal) {
            text = Json.plain(decimal);
        } else if (number instanceof BigInteger
                || number instanceof Long
                || number instanceof Integer
                || number instanceof Short
                || number instanceof Byte) {
            text = number.toString();
        } else {
            throw new SalesforceException(operation + ": the value of ':" + name + "' has an unsupported number type "
                    + Params.typeName(number));
        }
        if (!NUMBER.matcher(text).matches()) {
            throw new SalesforceException(operation + ": the value of ':" + name + "' is not a plain number");
        }
        return text;
    }

    private static String dateTime(Instant instant) {
        return DATE_TIME.format(instant.truncatedTo(ChronoUnit.SECONDS).atOffset(ZoneOffset.UTC));
    }

    /** {@code 'text'} with backslash, quotes and the control characters SOQL knows escaped; others fail. */
    static String quote(String operation, String name, String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('\'');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\'' -> out.append("\\'");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20 || c == 0x7F) {
                        throw new SalesforceException(operation + ": the value of ':" + name
                                + "' contains a control character that SOQL cannot quote");
                    }
                    out.append(c);
                }
            }
        }
        return out.append('\'').toString();
    }
}
