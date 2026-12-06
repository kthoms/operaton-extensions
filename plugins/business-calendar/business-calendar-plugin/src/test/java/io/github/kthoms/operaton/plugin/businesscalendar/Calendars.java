/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.MonthDay;
import java.time.ZoneId;
import java.util.List;

/** Calendars and time helpers shared by the tests. */
final class Calendars {

    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private Calendars() {}

    /** Mon-Fri 08:00-12:00 and 13:00-17:00 (a lunch break), holidays 24 Dec 2026, every 25 Dec and Easter Monday. */
    static WorkingCalendar office() {
        return WorkingCalendar.builder("office")
                .timeZone(BERLIN)
                .workingHours(
                        List.of(
                                DayOfWeek.MONDAY,
                                DayOfWeek.TUESDAY,
                                DayOfWeek.WEDNESDAY,
                                DayOfWeek.THURSDAY,
                                DayOfWeek.FRIDAY),
                        List.of(TimeRange.parse("08:00-12:00"), TimeRange.parse("13:00-17:00")))
                .holiday(Holidays.fixed(LocalDate.of(2026, 12, 24)))
                .holiday(Holidays.recurring(MonthDay.of(12, 25)))
                .holiday(Holidays.easterRelative(1))
                .build();
    }

    /** Every day 01:00-04:00 in Berlin, a window that contains the 02:00 hour of both daylight saving changes. */
    static WorkingCalendar night() {
        return WorkingCalendar.builder("night")
                .timeZone(BERLIN)
                .workingHours(List.of(DayOfWeek.values()), List.of(TimeRange.parse("01:00-04:00")))
                .build();
    }

    static Instant at(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(BERLIN).toInstant();
    }

    static String local(Instant instant) {
        return instant.atZone(BERLIN).toLocalDateTime().toString();
    }
}
