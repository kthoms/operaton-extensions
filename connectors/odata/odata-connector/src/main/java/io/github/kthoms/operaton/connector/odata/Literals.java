/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Renders values as OData v4 literals and builds the parts of a request URL that contain them.
 * Values come from process variables and are never spliced into a URL as text: a {@code $filter}
 * template has placeholders {@code @name}, each replaced by the literal of a typed value (strings
 * quoted with the quote doubled, as the OData ABNF defines {@code string}), and everything that is
 * assembled is then percent-encoded as a whole, so a value can neither end its literal and change
 * the filter (OData injection) nor leave its query option or path segment. Not API.
 *
 * <p>Rendering by Java type: {@code null} gives {@code null}; {@link Boolean} {@code true} /
 * {@code false}; integral and decimal numbers plain digits (NaN and infinity fail); {@link
 * CharSequence} {@code 'quoted'}; {@link java.util.UUID} the bare GUID; {@link LocalDate} {@code
 * 2026-01-15}; {@link Date}, {@link Instant}, {@link OffsetDateTime}, {@link ZonedDateTime} an
 * ISO 8601 UTC date-time {@code 2026-01-15T10:00:00Z}; {@link Duration} {@code duration'PT1H'}; a
 * collection or array of those {@code (v1,v2)} for {@code in}. Anything else fails loudly. A
 * placeholder may carry a type, {@code @name:guid}, which converts text from a process variable
 * strictly (a value that does not parse as that type fails the call instead of being quoted).
 */
final class Literals {

    /** The explicit type of a placeholder or a key: {@code @name:type}, parameter {@code keyType}. */
    enum Type {
        STRING,
        INT,
        DECIMAL,
        BOOLEAN,
        DATE,
        DATETIME,
        GUID;

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Type byId(String operation, String where, String id) {
            for (Type type : values()) {
                if (type.id().equals(id)) {
                    return type;
                }
            }
            throw new ODataException(operation + ": " + where + " names an unknown type '" + id
                    + "'; valid types: string, int, decimal, boolean, date, datetime, guid");
        }

        /** The type id at {@code from} in {@code text}, or {@code null} when none starts there. */
        static Type startingAt(String text, int from) {
            for (Type type : values()) {
                String id = type.id();
                if (text.startsWith(id, from)
                        && (from + id.length() == text.length() || !isNamePart(text.charAt(from + id.length())))) {
                    return type;
                }
            }
            return null;
        }
    }

    private static final Pattern INTEGER = Pattern.compile("[+-]?[0-9]{1,38}");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?[0-9]{1,38}(\\.[0-9]{1,38})?");
    private static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern PLAIN_NUMBER = Pattern.compile("-?[0-9]+(\\.[0-9]+)?");

    private Literals() {}

    // --- $filter templates --------------------------------------------------------------------

    /**
     * Renders the template with its parameters.
     *
     * @param operation the operation id for messages
     * @param template the {@code $filter} with {@code @name} (or {@code @name:type}) placeholders
     *     outside string literals
     * @param parameters the values by placeholder name; every placeholder needs one and every value
     *     must be used
     * @throws ODataException for an unbound placeholder, an unused parameter, an unterminated
     *     string literal or a value that has no literal; messages name placeholders, never values
     */
    static String bind(String operation, String template, Map<String, Object> parameters) {
        StringBuilder out = new StringBuilder(template.length() + 32);
        Set<String> used = new LinkedHashSet<>();
        boolean inString = false;
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c == '\'') {
                // a doubled quote inside a literal closes and reopens it: the toggle stays correct
                inString = !inString;
                out.append(c);
                i++;
                continue;
            }
            if (!inString && c == '@' && i + 1 < template.length() && isNameStart(template.charAt(i + 1))) {
                int end = i + 1;
                while (end < template.length() && isNamePart(template.charAt(end))) {
                    end++;
                }
                String name = template.substring(i + 1, end);
                Type type = null;
                if (end < template.length() && template.charAt(end) == ':') {
                    type = Type.startingAt(template, end + 1);
                    if (type != null) {
                        end += 1 + type.id().length();
                    }
                }
                if (!parameters.containsKey(name)) {
                    throw new ODataException(
                            operation + ": the filter placeholder '@" + name + "' has no value in 'filterParameters'");
                }
                used.add(name);
                out.append(literal(operation, "'@" + name + "'", parameters.get(name), type, true));
                i = end;
                continue;
            }
            out.append(c);
            i++;
        }
        if (inString) {
            throw new ODataException(operation + ": the filter has an unterminated string literal");
        }
        for (String name : parameters.keySet()) {
            if (!used.contains(name)) {
                throw new ODataException(operation + ": parameter '" + name
                        + "' in 'filterParameters' is not used by the filter (no placeholder '@" + name + "')");
            }
        }
        return out.toString();
    }

    static boolean isNameStart(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_';
    }

    static boolean isNamePart(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9');
    }

    // --- literals -----------------------------------------------------------------------------

    /**
     * The OData literal of one value.
     *
     * @param what names the value in messages, for example {@code 'key'} or {@code '@status'}
     * @param type the explicit type, or {@code null} to render by the Java type of the value
     * @param allowList whether a collection renders as {@code (v1,v2)}
     */
    static String literal(String operation, String what, Object value, Type type, boolean allowList) {
        if (value == null) {
            if (type != null) {
                throw new ODataException(operation + ": the value of " + what + " is null but has the type " + type.id()
                        + "; use no type for null");
            }
            return "null";
        }
        if (allowList && (value instanceof Collection<?> || value instanceof Object[])) {
            Collection<?> values = value instanceof Object[] array ? List.of(array) : (Collection<?>) value;
            if (values.isEmpty()) {
                throw new ODataException(operation + ": the value of " + what + " is an empty list");
            }
            StringBuilder list = new StringBuilder("(");
            boolean first = true;
            for (Object element : values) {
                if (!first) {
                    list.append(',');
                }
                first = false;
                list.append(literal(operation, what, element, type, false));
            }
            return list.append(')').toString();
        }
        return type == null ? byJavaType(operation, what, value) : typed(operation, what, value, type);
    }

    private static String byJavaType(String operation, String what, Object value) {
        if (value instanceof Boolean b) {
            return b.toString();
        }
        if (value instanceof CharSequence || value instanceof Character) {
            return quote(operation, what, value.toString());
        }
        if (value instanceof Number number) {
            return number(operation, what, number);
        }
        if (value instanceof java.util.UUID uuid) {
            return uuid.toString();
        }
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        if (value instanceof Duration duration) {
            return "duration'" + duration + "'";
        }
        Instant instant = instant(value);
        if (instant != null) {
            return DateTimeFormatter.ISO_INSTANT.format(instant);
        }
        throw new ODataException(operation + ": the value of " + what + " has no OData literal (type "
                + Params.typeName(value)
                + "); use text, a number, a boolean, a UUID, a date, a date-time, a duration or a list of those");
    }

    private static Instant instant(Object value) {
        if (value instanceof Date date) {
            return date.toInstant();
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime dateTime) {
            return dateTime.toInstant();
        }
        if (value instanceof ZonedDateTime dateTime) {
            return dateTime.toInstant();
        }
        return null;
    }

    private static String typed(String operation, String what, Object value, Type type) {
        String text = value instanceof CharSequence || value instanceof Character
                ? value.toString().trim()
                : null;
        switch (type) {
            case STRING -> {
                if (value instanceof Map || value instanceof Iterable || value instanceof byte[]) {
                    throw new ODataException(operation + ": the value of " + what + " cannot be a string, was "
                            + Params.typeName(value));
                }
                return quote(operation, what, value.toString());
            }
            case INT -> {
                if (value instanceof Number number) {
                    return integral(operation, what, number);
                }
                if (text != null && INTEGER.matcher(text).matches()) {
                    return new BigInteger(text).toString();
                }
                throw notA(operation, what, type, value);
            }
            case DECIMAL -> {
                if (value instanceof Number number) {
                    return number(operation, what, number);
                }
                if (text != null && DECIMAL.matcher(text).matches()) {
                    return Json.plain(new BigDecimal(text));
                }
                throw notA(operation, what, type, value);
            }
            case BOOLEAN -> {
                if (value instanceof Boolean b) {
                    return b.toString();
                }
                if (text != null && (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false"))) {
                    return text.toLowerCase(Locale.ROOT);
                }
                throw notA(operation, what, type, value);
            }
            case DATE -> {
                if (value instanceof LocalDate date) {
                    return date.toString();
                }
                Instant instant = instant(value);
                if (instant != null) {
                    return instant.atOffset(java.time.ZoneOffset.UTC)
                            .toLocalDate()
                            .toString();
                }
                if (text != null) {
                    try {
                        return LocalDate.parse(text).toString();
                    } catch (DateTimeParseException e) {
                        throw notA(operation, what, type, value);
                    }
                }
                throw notA(operation, what, type, value);
            }
            case DATETIME -> {
                Instant instant = instant(value);
                if (instant != null) {
                    return DateTimeFormatter.ISO_INSTANT.format(instant);
                }
                if (text != null) {
                    try {
                        return DateTimeFormatter.ISO_INSTANT.format(
                                OffsetDateTime.parse(text).toInstant());
                    } catch (DateTimeParseException e) {
                        throw notA(operation, what, type, value);
                    }
                }
                throw notA(operation, what, type, value);
            }
            case GUID -> {
                if (value instanceof java.util.UUID uuid) {
                    return uuid.toString();
                }
                if (text != null && GUID.matcher(text).matches()) {
                    return text;
                }
                throw notA(operation, what, type, value);
            }
            default -> throw new IllegalStateException("unhandled type " + type);
        }
    }

    private static ODataException notA(String operation, String what, Type type, Object value) {
        return new ODataException(operation + ": the value of " + what + " is not a valid " + type.id() + " (type "
                + Params.typeName(value) + ")");
    }

    private static String integral(String operation, String what, Number number) {
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(number.toString());
        } catch (NumberFormatException e) {
            throw new ODataException(operation + ": the value of " + what + " is not a finite whole number");
        }
        if (decimal.stripTrailingZeros().scale() > 0) {
            throw new ODataException(operation + ": the value of " + what + " is not a whole number");
        }
        if (!Json.withinExpansion(decimal)) {
            throw new ODataException(operation + ": the value of " + what
                    + " is a number whose exponent expands to more than 1000 digits, the limit");
        }
        return decimal.toBigIntegerExact().toString();
    }

    private static String number(String operation, String what, Number number) {
        String text;
        if (number instanceof Double || number instanceof Float) {
            double d = number.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new ODataException(operation + ": the value of " + what + " is not a finite number");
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
            throw new ODataException(operation + ": the value of " + what + " has an unsupported number type "
                    + Params.typeName(number));
        }
        if (!PLAIN_NUMBER.matcher(text).matches()) {
            throw new ODataException(operation + ": the value of " + what + " is not a plain number");
        }
        return text;
    }

    /**
     * {@code 'text'} with every single quote doubled, which is how OData v4 (ABNF {@code
     * string = SQUOTE *( SQUOTE-in-string / pchar-no-SQUOTE ) SQUOTE}) puts a quote into a string
     * literal. Text that cannot be encoded as UTF-8 (an unpaired surrogate) fails.
     */
    static String quote(String operation, String what, String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('\'');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'') {
                out.append("''");
            } else {
                out.append(c);
            }
        }
        requireEncodable(operation, what, text);
        return out.append('\'').toString();
    }

    private static void requireEncodable(String operation, String what, String text) {
        try {
            StandardCharsets.UTF_8
                    .newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(text));
        } catch (CharacterCodingException e) {
            throw new ODataException(
                    operation + ": the value of " + what + " contains a character that cannot be encoded as UTF-8");
        }
    }

    // --- percent-encoding ---------------------------------------------------------------------

    /** Percent-encodes a query option value: everything but the unreserved characters of RFC 3986. */
    static String encodeValue(String text) {
        return encode(text, "");
    }

    /**
     * Percent-encodes one literal of a key predicate: the unreserved characters and the single quote
     * (the OData ABNF accepts {@code %27} and {@code '} alike; {@code '} keeps the URL readable and
     * is accepted by every server) stay, everything else, {@code /} {@code ?} {@code #} {@code (}
     * {@code )} {@code ,} {@code =} {@code ;} included, is encoded, so a value cannot add a path
     * segment, a query or a key.
     */
    static String encodeKeyLiteral(String text) {
        return encode(text, "'");
    }

    private static String encode(String text, String alsoSafe) {
        ByteBuffer bytes;
        try {
            bytes = StandardCharsets.UTF_8
                    .newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(text));
        } catch (CharacterCodingException e) {
            throw new ODataException("A value contains a character that cannot be encoded as UTF-8");
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        while (bytes.hasRemaining()) {
            int c = bytes.get() & 0xFF;
            if ((c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || "-._~".indexOf(c) >= 0
                    || alsoSafe.indexOf(c) >= 0) {
                out.append((char) c);
            } else {
                out.append('%').append(String.format("%02X", c));
            }
        }
        return out.toString();
    }

    // --- key predicates -----------------------------------------------------------------------

    /**
     * The encoded key predicate for a path, {@code ('ALFKI')}, {@code (42)} or {@code
     * (OrderID=1,LineNo=2)}. A simple key is rendered by its Java type (a {@link CharSequence} is a
     * quoted string), or by {@code keyType}; the values of a composite key (a {@link Map}) by their
     * Java types. Property names must be OData identifiers.
     */
    static String keyPredicate(String operation, Object key, Type keyType) {
        if (key == null) {
            throw new ODataException(operation + ": parameter 'key' is required");
        }
        if (key instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                throw new ODataException(operation + ": parameter 'key' is an empty map");
            }
            if (keyType != null) {
                throw new ODataException(
                        operation + ": 'keyType' applies to a simple key only; give the values of a composite key as"
                                + " numbers, UUIDs, dates or text");
            }
            StringBuilder out = new StringBuilder("(");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name)
                        || !Names.IDENTIFIER.matcher(name).matches()) {
                    throw new ODataException(operation + ": the property names of a composite key must be OData"
                            + " identifiers (letters, digits and '_')");
                }
                if (entry.getValue() == null) {
                    throw new ODataException(operation + ": the key property '" + name + "' is null");
                }
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(name)
                        .append('=')
                        .append(encodeKeyLiteral(
                                literal(operation, "key property '" + name + "'", entry.getValue(), null, false)));
            }
            return out.append(')').toString();
        }
        if (key instanceof Iterable || key instanceof Object[]) {
            throw new ODataException(
                    operation + ": parameter 'key' must be a single value or a map for a composite key");
        }
        if (key instanceof CharSequence text && text.toString().isBlank()) {
            throw new ODataException(operation + ": parameter 'key' is blank");
        }
        return "(" + encodeKeyLiteral(literal(operation, "'key'", key, keyType, false)) + ")";
    }
}
