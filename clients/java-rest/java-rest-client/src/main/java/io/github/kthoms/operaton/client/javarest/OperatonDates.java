/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dates in the one form the Operaton engine reads: {@code yyyy-MM-dd'T'HH:mm:ss.SSSZ}, for example
 * {@code 2030-01-23T13:42:42.000+0200}.
 *
 * <p>The engine answers 400 to {@code Z}, to an offset with a colon and to a missing millisecond part, and it takes
 * microseconds for milliseconds, which shifts the time without any error. {@link #format(OffsetDateTime)} therefore writes exactly
 * three fraction digits (finer ones are cut off towards the past, not rounded) and the offset without a colon. A value without a
 * time zone cannot occur: {@link OffsetDateTime} always has an offset. {@link #parse(String)} reads what the engine writes and
 * what other tools write: {@code +0200}, {@code +02:00}, {@code Z} and zero to nine fraction digits.
 *
 * <p>An offset with seconds (historic local mean times) cannot be written without the seconds, which would shift the time, so
 * such a value is written in UTC, the same instant. One conversion, {@link #toOffsetDateTime(Object)}, serves every place a date
 * can be written: a query parameter, a body value, an untyped {@code value} ({@code VariableValueDto}) and a map key. It takes an
 * {@link OffsetDateTime}, a {@link ZonedDateTime}, an {@link Instant}, a {@link Date} (also {@link java.sql.Timestamp}), a
 * {@link Calendar} and an {@code XMLGregorianCalendar} that has a time zone. A value without a time zone
 * ({@link LocalDateTime}, {@code LocalDate}, {@code LocalTime}, {@code OffsetTime}, an {@code XMLGregorianCalendar} without
 * zone, {@link java.sql.Date}, {@link java.sql.Time}) is refused with an {@link IllegalArgumentException} that says so.
 *
 * <p>Use {@link #format(OffsetDateTime)} for the date filters of {@code GET /task} ({@code dueAfter}, {@code createdOn}, ...),
 * which the OpenAPI document declares as plain strings. Every {@link OffsetDateTime} in a request body, query parameter or form
 * field of the generated operations is written with it automatically.
 */
public final class OperatonDates {

    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxx", Locale.ROOT);

    /** Date and time, then an optional fraction, then the offset in one of its forms. */
    private static final Pattern PARSE =
            Pattern.compile("(\\d{4,9}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?)(Z|[+-]\\d{2}(?::?\\d{2})?)");

    private OperatonDates() {
        throw new AssertionError("static methods only");
    }

    /**
     * The engine's form of a date.
     *
     * @param value the date, never null
     * @return for example {@code 2030-01-23T13:42:42.000+0200}
     */
    public static String format(OffsetDateTime value) {
        Objects.requireNonNull(value, "value");
        OffsetDateTime wholeMinutes = value;
        if (value.getOffset().getTotalSeconds() % 60 != 0) {
            wholeMinutes = value.withOffsetSameInstant(ZoneOffset.UTC);
        }
        return wholeMinutes.truncatedTo(ChronoUnit.MILLIS).format(FORMAT);
    }

    /**
     * Reads a date in any of the forms in the class description.
     *
     * @param text the date, never null
     * @return the date with the offset it had in {@code text}
     * @throws IllegalArgumentException if {@code text} is not a date with a time and an offset (a date without a time zone is
     *     refused, not read as UTC)
     */
    public static OffsetDateTime parse(String text) {
        Objects.requireNonNull(text, "text");
        Matcher matcher = PARSE.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "not a date with a time and an offset (yyyy-MM-dd'T'HH:mm:ss.SSSZ): '" + text + "'");
        }
        String offset = matcher.group(2);
        if (offset.length() == 3) { // +02
            offset = offset + ":00";
        } else if (offset.length() == 5) { // +0200
            offset = offset.substring(0, 3) + ":" + offset.substring(3);
        }
        try {
            return OffsetDateTime.parse(matcher.group(1) + offset);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("not a valid date: '" + text + "': " + e.getMessage(), e);
        }
    }

    /**
     * The one conversion of every date-like value to an instant with an offset: used by the query parameters
     * ({@code ApiClient.valueToString}) and by the Jackson serializers, so that a date is written in the engine's form wherever it
     * is. Returns null for a value that is not a date.
     *
     * @param value any value
     * @return the date as an {@link OffsetDateTime} (an {@link Instant} and a {@link Date} in UTC), or null if {@code value} is not
     *     a date type
     * @throws IllegalArgumentException for a date without a time zone ({@link LocalDateTime}, {@code LocalDate}, {@code LocalTime},
     *     {@code OffsetTime}, an {@code XMLGregorianCalendar} without a time zone) and for a {@code java.sql.Time} or
     *     {@code java.sql.Date}, which are not instants: the engine would read them in its own time zone, so they are refused
     */
    public static OffsetDateTime toOffsetDateTime(Object value) {
        if (value instanceof OffsetDateTime) {
            return (OffsetDateTime) value;
        }
        if (value instanceof ZonedDateTime) {
            return ((ZonedDateTime) value).toOffsetDateTime();
        }
        if (value instanceof Instant) {
            return ((Instant) value).atOffset(ZoneOffset.UTC);
        }
        if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
            return null; // the common cases first
        }
        if (hasSuperclassNamed(value.getClass(), "java.sql.Time")
                || hasSuperclassNamed(value.getClass(), "java.sql.Date")) {
            // by name: a runtime without the module java.sql (a small jlink image) must not fail on a reference to it
            throw new IllegalArgumentException("a " + value.getClass().getName()
                    + " is a date or a time of day without a time zone, so the engine would read it in its own: use an"
                    + " OffsetDateTime, an Instant or a java.util.Date");
        }
        if (value instanceof Date) {
            return Instant.ofEpochMilli(((Date) value).getTime()).atOffset(ZoneOffset.UTC);
        }
        if (value instanceof Calendar) {
            Calendar c = (Calendar) value;
            return c.toInstant().atZone(c.getTimeZone().toZoneId()).toOffsetDateTime();
        }
        Class<?> xml = superclassNamed(value.getClass(), "javax.xml.datatype.XMLGregorianCalendar");
        if (xml != null) {
            // by name and reflection: a runtime without the module java.xml has no such values and must not fail on the
            // class
            try {
                int zone = (Integer) xml.getMethod("getTimezone").invoke(value);
                if (zone == Integer.MIN_VALUE) { // DatatypeConstants.FIELD_UNDEFINED
                    throw new IllegalArgumentException(
                            "an XMLGregorianCalendar without a time zone has no instant: set its time zone, or use an OffsetDateTime");
                }
                return toOffsetDateTime(xml.getMethod("toGregorianCalendar").invoke(value));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("cannot read an XMLGregorianCalendar", e);
            }
        }
        if (value instanceof LocalDateTime
                || value instanceof java.time.LocalDate
                || value instanceof java.time.LocalTime
                || value instanceof java.time.OffsetTime) {
            throw new IllegalArgumentException("a " + value.getClass().getSimpleName()
                    + " has no time zone, so the engine would read it in its own: use an OffsetDateTime"
                    + " (or an Instant, a ZonedDateTime, a Date)");
        }
        return null;
    }

    private static Class<?> superclassNamed(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    private static boolean hasSuperclassNamed(Class<?> type, String name) {
        return superclassNamed(type, name) != null;
    }

    /**
     * A date-like value in the engine's form, or null if {@code value} is not a date.
     *
     * @throws IllegalArgumentException as {@link #toOffsetDateTime(Object)}
     */
    public static String formatIfDate(Object value) {
        OffsetDateTime date = toOffsetDateTime(value);
        return date == null ? null : format(date);
    }

    /** The Jackson module that writes and reads every date type above as described. Registered by {@code ApiClient}. */
    public static SimpleModule module() {
        SimpleModule module = new SimpleModule("OperatonDates");
        List<Class<?>> types = new java.util.ArrayList<>(List.of(
                OffsetDateTime.class,
                ZonedDateTime.class,
                Instant.class,
                Date.class,
                Calendar.class,
                LocalDateTime.class,
                java.time.LocalDate.class,
                java.time.LocalTime.class,
                java.time.OffsetTime.class));
        try {
            types.add(Class.forName("javax.xml.datatype.XMLGregorianCalendar"));
        } catch (ClassNotFoundException e) {
            // a runtime without the module java.xml: there can be no such value, so there is nothing to write
        }
        for (Class<?> type : types) {
            addSerializers(module, type);
        }
        module.addDeserializer(OffsetDateTime.class, new Deserializer());
        return module;
    }

    @SuppressWarnings("unchecked")
    private static <T> void addSerializers(SimpleModule module, Class<?> type) {
        module.addSerializer((Class<T>) type, new Writing<>((Class<T>) type, false));
        module.addKeySerializer((Class<T>) type, new Writing<>((Class<T>) type, true));
    }

    /** Writes a date value (or a map key) in the engine's form, or refuses it, through {@link #toOffsetDateTime(Object)}. */
    private static final class Writing<T> extends StdSerializer<T> {
        private static final long serialVersionUID = 1L;
        private final boolean key;

        Writing(Class<T> type, boolean key) {
            super(type);
            this.key = key;
        }

        @Override
        public void serialize(T value, JsonGenerator generator, SerializerProvider provider) throws IOException {
            String text;
            try {
                text = format(toOffsetDateTime(value));
            } catch (IllegalArgumentException e) {
                throw JsonMappingException.from(generator, e.getMessage(), e);
            }
            if (key) {
                generator.writeFieldName(text);
            } else {
                generator.writeString(text);
            }
        }
    }

    private static final class Deserializer extends StdDeserializer<OffsetDateTime> {
        private static final long serialVersionUID = 1L;

        Deserializer() {
            super(OffsetDateTime.class);
        }

        @Override
        public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.currentToken() != JsonToken.VALUE_STRING) {
                return (OffsetDateTime) context.handleUnexpectedToken(OffsetDateTime.class, parser);
            }
            String text = parser.getText();
            try {
                return parse(text);
            } catch (IllegalArgumentException e) {
                return (OffsetDateTime)
                        context.handleWeirdStringValue(OffsetDateTime.class, text, "%s", e.getMessage());
            }
        }
    }
}
