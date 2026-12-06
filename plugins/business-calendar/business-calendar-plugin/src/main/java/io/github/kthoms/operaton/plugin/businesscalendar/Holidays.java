/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.Year;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Factories for the {@link Holiday} rules and the parser of their text forms. */
public final class Holidays {

    /** Largest distance in days from Easter Sunday; keeps an Easter-relative date in the year of that Easter. */
    static final int MAX_EASTER_OFFSET = 100;

    private static final Pattern FIXED = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern RANGE = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})\\.\\.(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern RECURRING = Pattern.compile("(\\d{2}-\\d{2})");
    private static final Pattern EASTER = Pattern.compile("easter(?:([+-])(\\d{1,3}))?");

    private Holidays() {}

    /** One date, for example 2026-12-24. */
    public static Holiday fixed(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return range(date, date);
    }

    /** Every date from {@code first} to {@code last}, both inclusive. */
    public static Holiday range(LocalDate first, LocalDate last) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(last, "last");
        if (last.isBefore(first)) {
            throw new IllegalArgumentException("holiday range ends before it starts: " + first + ".." + last);
        }
        return date -> !date.isBefore(first) && !date.isAfter(last);
    }

    /** The same day in every year, for example {@code 12-25}; a 29 February applies in leap years only. */
    public static Holiday recurring(MonthDay monthDay) {
        Objects.requireNonNull(monthDay, "monthDay");
        return yearly(monthDay, 1, Year.MIN_VALUE);
    }

    /**
     * {@code days} consecutive dates starting on {@code monthDay} of every year from {@code firstYear} on; a range
     * may run over the turn of the year.
     */
    static Holiday yearly(MonthDay monthDay, int days, int firstYear) {
        return date -> {
            for (int year = date.getYear(); year >= date.getYear() - 1; year--) {
                if (year < firstYear || (monthDay.equals(MonthDay.of(2, 29)) && !Year.isLeap(year))) {
                    continue;
                }
                LocalDate start = monthDay.atYear(year);
                if (!date.isBefore(start) && date.isBefore(start.plusDays(days))) {
                    return true;
                }
            }
            return false;
        };
    }

    /** The day {@code offsetDays} after Easter Sunday (before for a negative offset), in every year. */
    public static Holiday easterRelative(int offsetDays) {
        if (Math.abs(offsetDays) > MAX_EASTER_OFFSET) {
            throw new IllegalArgumentException(
                    "Easter offset " + offsetDays + " is out of range, at most " + MAX_EASTER_OFFSET + " days");
        }
        return date -> date.equals(easterSunday(date.getYear()).plusDays(offsetDays));
    }

    /** Easter Sunday of the Gregorian calendar (anonymous Gregorian algorithm). */
    public static LocalDate easterSunday(int year) {
        int a = year % 19;
        int b = year / 100;
        int c = year % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31;
        int day = ((h + l - 7 * m + 114) % 31) + 1;
        return LocalDate.of(year, month, day);
    }

    /**
     * Parses one holiday entry: {@code 2026-12-24} (one date), {@code 2026-12-24..2027-01-02} (inclusive range),
     * {@code 12-25} (every year), {@code easter}, {@code easter+1} or {@code easter-2} (relative to Easter Sunday).
     */
    public static Holiday parse(String entry) {
        Objects.requireNonNull(entry, "entry");
        String text = entry.strip();
        try {
            Matcher m = FIXED.matcher(text);
            if (m.matches()) {
                return fixed(LocalDate.parse(text));
            }
            m = RANGE.matcher(text);
            if (m.matches()) {
                return range(LocalDate.parse(m.group(1)), LocalDate.parse(m.group(2)));
            }
            m = RECURRING.matcher(text);
            if (m.matches()) {
                return recurring(MonthDay.parse("--" + text));
            }
            m = EASTER.matcher(text);
            if (m.matches()) {
                int offset = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
                return easterRelative("-".equals(m.group(1)) ? -offset : offset);
            }
        } catch (DateTimeException | IllegalArgumentException e) {
            throw new IllegalArgumentException("holiday '" + text + "' is invalid: " + e.getMessage(), e);
        }
        throw new IllegalArgumentException("holiday '" + text
                + "' is none of yyyy-MM-dd, yyyy-MM-dd..yyyy-MM-dd, MM-dd, easter, easter+N, easter-N");
    }
}
