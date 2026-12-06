/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads holidays from the text of an iCalendar (RFC 5545) file, for example a public holiday feed.
 *
 * <p>Supported subset, anything else in an event that would change which days are holidays fails with the event named:
 * <ul>
 *   <li>{@code VEVENT} with an all-day {@code DTSTART} ({@code DTSTART;VALUE=DATE:20261225} or the bare date form);
 *   <li>an optional all-day {@code DTEND}, which is exclusive as in RFC 5545 and makes a multi-day holiday;
 *   <li>an optional {@code RRULE} of {@code FREQ=YEARLY}, optionally with {@code INTERVAL=1} and with
 *       {@code BYMONTH} and {@code BYMONTHDAY} equal to the start date: the event repeats on the same day every year
 *       from the year of its start on;
 *   <li>events with {@code STATUS:CANCELLED} are skipped; all other properties (SUMMARY, UID, ...) are ignored.
 * </ul>
 * Unsupported: timed events, {@code DURATION}, {@code RDATE}, {@code EXDATE}, {@code EXRULE} and every other
 * {@code RRULE} form. A file without a {@code VEVENT} is an error.
 */
public final class IcsHolidays {

    private static final DateTimeFormatter BASIC_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final Pattern DATE = Pattern.compile("\\d{8}");
    private static final Set<String> SINGLE = Set.of("DTSTART", "DTEND", "RRULE", "STATUS");
    private static final Set<String> UNSUPPORTED = Set.of("RDATE", "EXDATE", "EXRULE", "DURATION");

    private IcsHolidays() {}

    /**
     * Parses the text of a {@code .ics} file.
     *
     * @param source where the text came from, for error messages
     */
    public static List<Holiday> parse(String source, String text) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(text, "text");
        String unfolded = text.replaceAll("\\r?\\n[ \\t]", "");
        List<Holiday> result = new ArrayList<>();
        Map<String, Property> event = null;
        int depth = 0;
        int events = 0;
        for (String line : unfolded.split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            Property property = Property.parse(source, line);
            if (property.name.equals("BEGIN")) {
                if (property.value.equalsIgnoreCase("VEVENT")) {
                    if (event != null) {
                        throw new IllegalArgumentException(source + ": nested VEVENT");
                    }
                    event = new LinkedHashMap<>();
                    events++;
                } else if (event != null) {
                    depth++;
                }
            } else if (property.name.equals("END")) {
                if (property.value.equalsIgnoreCase("VEVENT")) {
                    if (event == null) {
                        throw new IllegalArgumentException(source + ": END:VEVENT without BEGIN:VEVENT");
                    }
                    Holiday holiday = toHoliday(source, events, event);
                    if (holiday != null) {
                        result.add(holiday);
                    }
                    event = null;
                } else if (event != null) {
                    depth--;
                }
            } else if (event != null && depth == 0) {
                if (event.put(property.name, property) != null && SINGLE.contains(property.name)) {
                    throw new IllegalArgumentException(
                            source + ", event " + events + ": " + property.name + " appears more than once");
                }
            }
        }
        if (event != null) {
            throw new IllegalArgumentException(source + ": BEGIN:VEVENT without END:VEVENT");
        }
        if (events == 0) {
            throw new IllegalArgumentException(source + ": no VEVENT found, not a holiday calendar");
        }
        return List.copyOf(result);
    }

    private static Holiday toHoliday(String source, int index, Map<String, Property> event) {
        String label = source + ", event " + index + eventName(event);
        for (String name : event.keySet()) {
            if (UNSUPPORTED.contains(name)) {
                throw new IllegalArgumentException(label + ": " + name + " is not supported");
            }
        }
        Property status = event.get("STATUS");
        if (status != null && status.value.equalsIgnoreCase("CANCELLED")) {
            return null;
        }
        Property dtstart = event.get("DTSTART");
        if (dtstart == null) {
            throw new IllegalArgumentException(label + ": DTSTART is missing");
        }
        LocalDate start = date(label, dtstart);
        LocalDate endExclusive = start.plusDays(1);
        Property dtend = event.get("DTEND");
        if (dtend != null) {
            endExclusive = date(label, dtend);
            if (!endExclusive.isAfter(start)) {
                throw new IllegalArgumentException(label + ": DTEND must be after DTSTART");
            }
        }
        Property rrule = event.get("RRULE");
        if (rrule == null) {
            return Holidays.range(start, endExclusive.minusDays(1));
        }
        checkYearly(label, rrule.value, start);
        long days = ChronoUnit.DAYS.between(start, endExclusive);
        if (days > 365) {
            throw new IllegalArgumentException(label + ": a yearly event may span at most 365 days");
        }
        return Holidays.yearly(MonthDay.from(start), (int) days, start.getYear());
    }

    private static void checkYearly(String label, String rule, LocalDate start) {
        boolean yearly = false;
        for (String part : rule.split(";")) {
            String[] keyValue = part.split("=", 2);
            String key = keyValue[0].strip().toUpperCase(Locale.ROOT);
            String value = keyValue.length == 2 ? keyValue[1].strip() : "";
            switch (key) {
                case "FREQ" -> {
                    if (!value.equalsIgnoreCase("YEARLY")) {
                        throw new IllegalArgumentException(
                                label + ": RRULE FREQ=" + value + " is not supported, only FREQ=YEARLY");
                    }
                    yearly = true;
                }
                case "INTERVAL" -> require(label, key, value, "1");
                case "BYMONTH" -> require(label, key, value, String.valueOf(start.getMonthValue()));
                case "BYMONTHDAY" -> require(label, key, value, String.valueOf(start.getDayOfMonth()));
                default -> throw new IllegalArgumentException(label + ": RRULE part " + key + " is not supported");
            }
        }
        if (!yearly) {
            throw new IllegalArgumentException(label + ": RRULE without FREQ=YEARLY is not supported");
        }
    }

    private static void require(String label, String key, String actual, String expected) {
        if (!actual.equals(expected)) {
            throw new IllegalArgumentException(label + ": RRULE " + key + "=" + actual + " is not supported (only "
                    + expected + ", the value of the start date)");
        }
    }

    private static LocalDate date(String label, Property property) {
        String value = property.value.strip();
        String params = property.params.toUpperCase(Locale.ROOT);
        boolean dateParameter =
                params.isEmpty() || params.contains("VALUE=DATE") && !params.contains("VALUE=DATE-TIME");
        if (!DATE.matcher(value).matches() || !dateParameter) {
            throw new IllegalArgumentException(label + ": " + property.name + " '" + value
                    + "' is not an all-day date (use DTSTART;VALUE=DATE:yyyyMMdd), timed events are not supported");
        }
        try {
            return LocalDate.parse(value, BASIC_DATE);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException(label + ": " + property.name + " '" + value + "' is not a date", e);
        }
    }

    private static String eventName(Map<String, Property> event) {
        Property summary = event.get("SUMMARY");
        return summary == null ? "" : " (" + summary.value.strip() + ")";
    }

    private record Property(String name, String params, String value) {

        static Property parse(String source, String line) {
            int colon = -1;
            boolean quoted = false;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '"') {
                    quoted = !quoted;
                } else if (c == ':' && !quoted) {
                    colon = i;
                    break;
                }
            }
            if (colon < 1) {
                throw new IllegalArgumentException(source + ": line is not a content line 'NAME:value': " + line);
            }
            String head = line.substring(0, colon);
            int semicolon = head.indexOf(';');
            String name = (semicolon < 0 ? head : head.substring(0, semicolon))
                    .strip()
                    .toUpperCase(Locale.ROOT);
            String params = semicolon < 0 ? "" : head.substring(semicolon + 1);
            return new Property(name, params, line.substring(colon + 1));
        }
    }
}
