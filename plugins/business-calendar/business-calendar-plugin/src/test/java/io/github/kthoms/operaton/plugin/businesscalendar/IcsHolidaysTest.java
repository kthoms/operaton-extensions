/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class IcsHolidaysTest {

    private static String calendar(String... events) {
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + String.join("\r\n", events) + "\r\nEND:VCALENDAR\r\n";
    }

    private static String event(String... lines) {
        return "BEGIN:VEVENT\r\n" + String.join("\r\n", lines) + "\r\nEND:VEVENT";
    }

    private static boolean holiday(List<Holiday> holidays, String date) {
        return holidays.stream().anyMatch(h -> h.isHoliday(LocalDate.parse(date)));
    }

    @Test
    void readsAllDayEventsInBothDateForms() {
        List<Holiday> holidays = IcsHolidays.parse(
                "test.ics",
                calendar(
                        event("DTSTART;VALUE=DATE:20261225", "SUMMARY:Christmas"),
                        event("DTSTART:20270101", "SUMMARY:New year")));

        assertThat(holiday(holidays, "2026-12-25")).isTrue();
        assertThat(holiday(holidays, "2027-01-01")).isTrue();
        assertThat(holiday(holidays, "2026-12-26")).isFalse();
        assertThat(holiday(holidays, "2027-12-25")).isFalse();
    }

    @Test
    void anExclusiveDtendMakesAMultiDayHoliday() {
        List<Holiday> holidays = IcsHolidays.parse(
                "test.ics", calendar(event("DTSTART;VALUE=DATE:20261224", "DTEND;VALUE=DATE:20261227")));

        assertThat(holiday(holidays, "2026-12-23")).isFalse();
        assertThat(holiday(holidays, "2026-12-24")).isTrue();
        assertThat(holiday(holidays, "2026-12-26")).isTrue();
        assertThat(holiday(holidays, "2026-12-27")).isFalse();
    }

    @Test
    void aYearlyRuleRepeatsFromTheYearOfTheStart() {
        List<Holiday> holidays = IcsHolidays.parse(
                "test.ics",
                calendar(
                        event("DTSTART;VALUE=DATE:20261225", "RRULE:FREQ=YEARLY"),
                        event("DTSTART;VALUE=DATE:20260501", "RRULE:FREQ=YEARLY;BYMONTH=5;BYMONTHDAY=1;INTERVAL=1")));

        assertThat(holiday(holidays, "2025-12-25")).isFalse();
        assertThat(holiday(holidays, "2026-12-25")).isTrue();
        assertThat(holiday(holidays, "2031-12-25")).isTrue();
        assertThat(holiday(holidays, "2027-05-01")).isTrue();
        assertThat(holiday(holidays, "2025-05-01")).isFalse();
    }

    @Test
    void unfoldsContinuationLinesAndSkipsAlarmsAndCancelledEvents() {
        List<Holiday> holidays = IcsHolidays.parse(
                "test.ics",
                calendar(
                        event(
                                "SUMMARY:A very long summary that is folded",
                                "  over two lines",
                                "DTSTART;VALUE=DAT",
                                " E:20261225",
                                "BEGIN:VALARM",
                                "TRIGGER:-PT15M",
                                "END:VALARM"),
                        event("DTSTART;VALUE=DATE:20261226", "STATUS:CANCELLED")));

        assertThat(holiday(holidays, "2026-12-25")).isTrue();
        assertThat(holiday(holidays, "2026-12-26")).isFalse();
    }

    @Test
    void failsLoudlyOnWhatItCannotInterpret() {
        assertFails(calendar(event("DTSTART:20261225T080000Z", "SUMMARY:Timed")), "Timed", "not an all-day date");
        assertFails(calendar(event("DTSTART;TZID=Europe/Berlin:20261225T080000")), "event 1", "timed events");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "EXDATE;VALUE=DATE:20271225")), "EXDATE");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "RDATE;VALUE=DATE:20271225")), "RDATE");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "DURATION:P3D")), "DURATION");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "RRULE:FREQ=MONTHLY")), "FREQ=MONTHLY");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "RRULE:FREQ=YEARLY;COUNT=3")), "COUNT");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "RRULE:FREQ=YEARLY;UNTIL=20300101")), "UNTIL");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "RRULE:FREQ=YEARLY;BYMONTH=11")), "BYMONTH=11");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "RRULE:FREQ=YEARLY;INTERVAL=2")), "INTERVAL=2");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "RRULE:INTERVAL=1")), "FREQ=YEARLY");
        assertFails(calendar(event("SUMMARY:No start")), "DTSTART is missing");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261301")), "not a date");
        assertFails(calendar(event("DTSTART;VALUE=DATE:20261225", "DTEND;VALUE=DATE:20261225")), "DTEND must be after");
        assertFails(
                calendar(event("DTSTART;VALUE=DATE:20261225", "RRULE:FREQ=YEARLY", "RRULE:FREQ=YEARLY")),
                "RRULE appears more than once");
        assertFails(
                calendar(event("DTSTART;VALUE=DATE:20261225", "DTSTART;VALUE=DATE:20261226")),
                "DTSTART appears more than once");
        assertFails("BEGIN:VCALENDAR\r\nEND:VCALENDAR", "no VEVENT");
        assertFails("BEGIN:VEVENT\r\nDTSTART;VALUE=DATE:20261225", "without END:VEVENT");
        assertFails("END:VEVENT", "without BEGIN:VEVENT");
        assertFails("not an ics file", "not a content line");
    }

    private static void assertFails(String text, String... messageParts) {
        assertThatThrownBy(() -> IcsHolidays.parse("test.ics", text))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("test.ics")
                .satisfies(e -> {
                    for (String part : messageParts) {
                        assertThat(e.getMessage()).contains(part);
                    }
                });
    }
}
