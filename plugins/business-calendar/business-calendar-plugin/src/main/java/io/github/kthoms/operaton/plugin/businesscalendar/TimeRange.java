/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * A span of working time within one day, {@code start} inclusive and {@code end} exclusive, in the local time of the
 * calendar's zone. The end of the day, 24:00, is {@link LocalTime#MAX}: written {@code 24:00} in text and made by
 * {@link #untilEndOfDay}. {@code 00:00} is never an end.
 */
public record TimeRange(LocalTime start, LocalTime end) {

    public TimeRange {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("working time range must end after it starts: " + start + "-" + end);
        }
    }

    /** Parses {@code HH:mm-HH:mm}; {@code 24:00} is allowed as the end only, for example {@code 18:00-24:00}. */
    public static TimeRange parse(String text) {
        Objects.requireNonNull(text, "text");
        String[] parts = text.strip().split("-", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("working time range '" + text + "' is not of the form HH:mm-HH:mm");
        }
        LocalTime start = time(text, parts[0].strip(), false);
        if (parts[1].strip().equals("00:00")) {
            throw new IllegalArgumentException(
                    "working time range '" + text + "': write 24:00 for the end of the day, not 00:00");
        }
        LocalTime end = time(text, parts[1].strip(), true);
        return new TimeRange(start, end);
    }

    /** From {@code start} to the end of the day (24:00). */
    public static TimeRange untilEndOfDay(LocalTime start) {
        return new TimeRange(start, LocalTime.MAX);
    }

    boolean endsAtMidnight() {
        return end.equals(LocalTime.MAX);
    }

    private static LocalTime time(String range, String value, boolean allowEndOfDay) {
        if (value.equals("24:00")) {
            if (!allowEndOfDay) {
                throw new IllegalArgumentException("working time range '" + range + "': 24:00 is only allowed as end");
            }
            return LocalTime.MAX;
        }
        try {
            return LocalTime.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("working time range '" + range + "': '" + value + "' is not a time", e);
        }
    }

    @Override
    public String toString() {
        return start + "-" + (endsAtMidnight() ? "24:00" : end.toString());
    }
}
