/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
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
        return value.truncatedTo(ChronoUnit.MILLIS).format(FORMAT);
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

    /** The Jackson module that writes and reads every {@link OffsetDateTime} as above. Registered by {@code ApiClient}. */
    public static SimpleModule module() {
        SimpleModule module = new SimpleModule("OperatonDates");
        module.addSerializer(OffsetDateTime.class, new Serializer());
        module.addDeserializer(OffsetDateTime.class, new Deserializer());
        return module;
    }

    private static final class Serializer extends StdSerializer<OffsetDateTime> {
        private static final long serialVersionUID = 1L;

        Serializer() {
            super(OffsetDateTime.class);
        }

        @Override
        public void serialize(OffsetDateTime value, JsonGenerator generator, SerializerProvider provider)
                throws IOException {
            generator.writeString(format(value));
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
