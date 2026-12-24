/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.internal;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.util.Date;

/**
 * Date and time values of the parameters and of the results. Parameters are ISO-8601 strings or Java date and time
 * objects (a {@code java.util.Date} from a process variable is an instant); results are ISO-8601 strings with an
 * offset ({@code 2026-03-02T09:00:00+01:00}, {@code Z} for UTC) or, for all-day events, a plain date. Stateless.
 */
public final class Times {

    private static final DateTimeFormatter OUTPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private Times() {}

    /** The zone for a {@code timeZone} parameter: a region id such as {@code Europe/Berlin}, {@code UTC} or an offset. */
    public static ZoneId zone(String name, String value) {
        try {
            return ZoneId.of(value.trim());
        } catch (DateTimeException e) {
            throw new IcalOperationException(
                    "Parameter '%s' is not a time zone id such as Europe/Berlin or UTC".formatted(name),
                    new IcalOperationException.LibraryFailure(e));
        }
    }

    /**
     * Reads a date or time parameter.
     *
     * @return a {@link LocalDate} for a date, a {@link LocalDateTime} for a date-time without offset, otherwise a
     *     {@link ZonedDateTime}, an {@link OffsetDateTime} or an {@link Instant}, always truncated to seconds
     * @throws IcalOperationException for another type or an unparseable string
     */
    public static Temporal temporal(String name, Object value) {
        if (value instanceof Date date) {
            return date.toInstant().truncatedTo(ChronoUnit.SECONDS);
        }
        if (value instanceof java.util.Calendar calendar) {
            return calendar.toInstant().truncatedTo(ChronoUnit.SECONDS);
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.truncatedTo(ChronoUnit.SECONDS);
        }
        if (value instanceof ZonedDateTime dateTime) {
            return dateTime.truncatedTo(ChronoUnit.SECONDS);
        }
        if (value instanceof OffsetDateTime dateTime) {
            return dateTime.truncatedTo(ChronoUnit.SECONDS);
        }
        if (value instanceof Instant instant) {
            return instant.truncatedTo(ChronoUnit.SECONDS);
        }
        if (value instanceof CharSequence text) {
            return parse(name, text.toString().trim());
        }
        throw new IcalOperationException("Parameter '%s' must be an ISO-8601 date or date-time, got %s"
                .formatted(name, value == null ? "null" : value.getClass().getName()));
    }

    private static Temporal parse(String name, String text) {
        try {
            if (text.length() == 10) {
                return LocalDate.parse(text);
            }
            if (text.endsWith("]")) {
                return ZonedDateTime.parse(text).truncatedTo(ChronoUnit.SECONDS);
            }
            if (text.endsWith("Z") || hasOffset(text)) {
                return OffsetDateTime.parse(text).truncatedTo(ChronoUnit.SECONDS);
            }
            return LocalDateTime.parse(text).truncatedTo(ChronoUnit.SECONDS);
        } catch (DateTimeParseException e) {
            throw new IcalOperationException(
                    "Parameter '%s' is not an ISO-8601 date (2026-03-05) or date-time (2026-03-05T09:00:00,"
                                    .formatted(name)
                            + " 2026-03-05T09:00:00Z or 2026-03-05T09:00:00+01:00)",
                    new IcalOperationException.LibraryFailure(e));
        }
    }

    private static boolean hasOffset(String text) {
        int time = text.indexOf('T');
        return time > 0 && (text.indexOf('+', time) > 0 || text.indexOf('-', time) > 0);
    }

    /**
     * The instant of a window bound: a date is the start of that day in {@code zone}, a date-time without offset is
     * read in {@code zone}.
     */
    public static Instant instant(String name, Object value, ZoneId zone) {
        return toInstant(temporal(name, value), zone);
    }

    /** The instant of a calendar value; dates and values without offset are read in {@code zone}. */
    public static Instant toInstant(Temporal value, ZoneId zone) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime dateTime) {
            return dateTime.toInstant();
        }
        if (value instanceof ZonedDateTime dateTime) {
            return dateTime.toInstant();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.atZone(zone).toInstant();
        }
        if (value instanceof LocalDate date) {
            return date.atStartOfDay(zone).toInstant();
        }
        throw new IcalOperationException(
                "Unsupported date or time value of type " + value.getClass().getName());
    }

    /** A result value: an ISO-8601 date for a date, otherwise the date-time in {@code zone} with its offset. */
    public static String format(Temporal value, ZoneId zone) {
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        return format(toInstant(value, zone), zone);
    }

    /** An instant in {@code zone} with its offset, {@code Z} for UTC. */
    public static String format(Instant instant, ZoneId zone) {
        return OUTPUT.format(instant.atZone(zone));
    }
}
