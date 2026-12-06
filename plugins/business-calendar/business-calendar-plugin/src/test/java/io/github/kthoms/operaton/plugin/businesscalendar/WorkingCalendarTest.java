/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.BERLIN;
import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.at;
import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.local;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Table tests of the calendar arithmetic. 2026-03-02 is a Monday, 2026-12-24 a Thursday (holiday) and 2026-04-06
 * Easter Monday (holiday); the office calendar works Mon-Fri 08:00-12:00 and 13:00-17:00.
 */
class WorkingCalendarTest {

    private final WorkingCalendar office = Calendars.office();

    @ParameterizedTest(name = "{0} + {1} = {2}")
    @CsvSource(delimiter = '|', textBlock = """
            # within a range
            2026-03-02T09:00 | PT1H     | 2026-03-02T10:00
            2026-03-02T09:00 | PT30M    | 2026-03-02T09:30
            2026-03-02T09:00 | PT90S    | 2026-03-02T09:01:30
            # exactly the end of a range and of the day
            2026-03-02T09:00 | PT3H     | 2026-03-02T12:00
            2026-03-02T16:00 | PT1H     | 2026-03-02T17:00
            2026-03-02T08:00 | PT8H     | 2026-03-02T17:00
            2026-03-02T08:00 | PT40H    | 2026-03-06T17:00
            # one unit past the end
            2026-03-02T09:00 | PT3H1M   | 2026-03-02T13:01
            2026-03-02T08:00 | PT40H1M  | 2026-03-09T08:01
            2026-03-02T09:00 | PT8H     | 2026-03-03T09:00
            2026-03-02T11:45 | PT30M    | 2026-03-02T13:15
            # starting outside working time
            2026-03-02T12:00 | PT1H     | 2026-03-02T14:00
            2026-03-02T17:00 | PT1H     | 2026-03-03T09:00
            2026-03-02T06:00 | PT1H     | 2026-03-02T09:00
            2026-03-06T16:00 | PT2H     | 2026-03-09T09:00
            2026-03-07T10:00 | PT1H     | 2026-03-09T09:00
            # zero duration keeps the start, even outside working time
            2026-03-07T10:00 | PT0S     | 2026-03-07T10:00
            2026-03-07T10:00 | P0D      | 2026-03-07T10:00
            2026-03-07T10:00 | P0DT0H   | 2026-03-07T10:00
            # starting on a holiday, and holidays in between
            2026-12-24T10:00 | PT1H     | 2026-12-28T09:00
            2026-12-23T16:00 | PT2H     | 2026-12-28T09:00
            2026-04-03T16:00 | PT2H     | 2026-04-07T09:00
            # working days keep the time of day
            2026-03-02T10:00 | P1D      | 2026-03-03T10:00
            2026-03-06T16:00 | P1D      | 2026-03-09T16:00
            2026-03-07T10:00 | P1D      | 2026-03-09T10:00
            2026-03-02T10:00 | P5D      | 2026-03-09T10:00
            2026-12-23T10:00 | P1D      | 2026-12-28T10:00
            2026-04-03T10:00 | P1D      | 2026-04-07T10:00
            # a time of day outside working hours moves to the next opening
            2026-03-06T17:30 | P1D      | 2026-03-10T08:00
            2026-03-02T12:30 | P1D      | 2026-03-03T13:00
            # days and time combine: days first
            2026-03-02T09:00 | P1DT4H   | 2026-03-03T14:00
            # weeks, months, years are calendar arithmetic, then the next opening
            2026-03-02T10:00 | P1W      | 2026-03-09T10:00
            2026-03-07T10:00 | P1W      | 2026-03-16T08:00
            2026-01-30T10:00 | P1M      | 2026-03-02T08:00
            2026-03-02T10:00 | P1Y      | 2027-03-02T10:00
            2026-03-02T10:00 | P1W2DT1H | 2026-03-11T11:00
            """)
    void addsWorkingTime(String start, String duration, String expected) {
        assertThat(local(office.plus(at(start), duration))).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", " ", "8H", "P", "PT", "P1DT", "PT-1H", "-PT1H", "PT1.5H", "P1.5D", "pt1h", "PT1H30", "P1H"})
    void rejectsMalformedDurations(String duration) {
        assertThatThrownBy(() -> office.plus(at("2026-03-02T09:00"), duration))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'" + duration + "'");
    }

    @Test
    void rejectsNegativeAmounts() {
        assertThatThrownBy(() -> office.plusWorkingTime(at("2026-03-02T09:00"), Duration.ofMinutes(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> office.plusWorkingDays(at("2026-03-02T09:00"), -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsADurationBeyondTheSupportedRange() {
        assertThatThrownBy(() -> office.plus(at("2026-03-02T09:00"), "P999999999Y"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("out of the supported range");
    }

    @Test
    void acceptsAFractionOfASecondOnTheSeconds() {
        assertThat(office.plus(at("2026-03-02T09:00"), "PT0.5S"))
                .isEqualTo(at("2026-03-02T09:00").plusMillis(500));
        assertThat(office.plus(at("2026-03-02T09:00"), "PT1,25S"))
                .isEqualTo(at("2026-03-02T09:00").plusMillis(1250));
    }

    @ParameterizedTest(name = "{0} is working time: {1}")
    @CsvSource({
        "2026-03-02T07:59:59, false",
        "2026-03-02T08:00, true",
        "2026-03-02T11:59:59, true",
        "2026-03-02T12:00, false",
        "2026-03-02T12:59:59, false",
        "2026-03-02T13:00, true",
        "2026-03-02T16:59:59.999, true",
        "2026-03-02T17:00, false",
        "2026-03-07T10:00, false",
        "2026-12-24T10:00, false",
        "2026-04-06T10:00, false",
    })
    void knowsWorkingTime(String local, boolean expected) {
        assertThat(office.isWorkingTime(at(local))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "next working instant from {0} is {1}")
    @CsvSource({
        "2026-03-02T10:00, 2026-03-02T10:00",
        "2026-03-02T08:00, 2026-03-02T08:00",
        "2026-03-02T12:00, 2026-03-02T13:00",
        "2026-03-02T17:00, 2026-03-03T08:00",
        "2026-03-06T17:00, 2026-03-09T08:00",
        "2026-12-24T09:00, 2026-12-28T08:00",
    })
    void findsTheNextWorkingInstant(String from, String expected) {
        assertThat(local(office.nextWorkingInstant(at(from)))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} .. {1} = {2}")
    @CsvSource({
        "2026-03-02T09:00, 2026-03-02T10:00, PT1H",
        "2026-03-02T09:00, 2026-03-02T09:00, PT0S",
        "2026-03-02T09:00, 2026-03-02T14:00, PT4H",
        "2026-03-02T00:00, 2026-03-03T00:00, PT8H",
        "2026-03-06T16:00, 2026-03-09T09:00, PT2H",
        "2026-03-07T00:00, 2026-03-09T00:00, PT0S",
        "2026-12-23T00:00, 2026-12-29T00:00, PT16H",
    })
    void measuresWorkingTimeBetweenInstants(String from, String to, String expected) {
        assertThat(office.workingTimeBetween(at(from), at(to))).isEqualTo(Duration.parse(expected));
    }

    @Test
    void workingTimeBetweenIsTheInverseOfAddingWorkingTime() {
        Instant start = at("2026-03-04T10:17");
        for (String amount : List.of("PT1H", "PT7H30M", "PT13H", "PT41H")) {
            Instant end = office.plus(start, amount);
            assertThat(office.workingTimeBetween(start, end)).isEqualTo(Duration.parse(amount));
        }
    }

    @Test
    void rejectsAReversedSpan() {
        assertThatThrownBy(() -> office.workingTimeBetween(at("2026-03-03T10:00"), at("2026-03-02T10:00")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsASpanBeyondTheScanLimit() {
        assertThatThrownBy(() -> office.workingTimeBetween(at("2026-03-02T10:00"), at("2226-03-02T10:00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(String.valueOf(WorkingCalendar.MAX_SCAN_DAYS));
    }

    @Test
    void failsInsteadOfLoopingWhenEveryDayIsAHoliday() {
        WorkingCalendar closed = WorkingCalendar.builder("closed")
                .timeZone(BERLIN)
                .workingHours(DayOfWeek.MONDAY, TimeRange.parse("08:00-17:00"))
                .holiday(Holidays.range(LocalDate.of(2000, 1, 1), LocalDate.of(2300, 1, 1)))
                .build();

        assertThatThrownBy(() -> closed.plus(at("2026-03-02T09:00"), "PT1H"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("calendar 'closed': cannot find working time");
        assertThatThrownBy(() -> closed.plus(at("2026-03-02T09:00"), "P1D")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.nextWorkingInstant(at("2026-03-02T09:00")))
                .isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT999999999H", "P999999999D"})
    void anAmountBeyondTheScanLimitFailsAndSaysSo(String amount) {
        assertThatThrownBy(() -> office.plus(at("2026-03-02T09:00"), amount))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("calendar 'office'")
                .hasMessageContaining("the amount is larger than the span");
    }

    @Test
    void aRangeStartingInTheSkippedHourIsTheHalfHourThatExists() {
        WorkingCalendar gap = WorkingCalendar.builder("gap")
                .timeZone(BERLIN)
                .workingHours(List.of(DayOfWeek.values()), List.of(TimeRange.parse("02:30-03:30")))
                .build();

        // 2026-03-29: the clocks jump from 02:00 to 03:00, so only 03:00-03:30 exists; a normal day has one hour
        assertThat(gap.workingTimeBetween(at("2026-03-29T00:00"), at("2026-03-30T00:00")))
                .isEqualTo(Duration.ofMinutes(30));
        assertThat(gap.workingTimeBetween(at("2026-03-28T00:00"), at("2026-03-29T00:00")))
                .isEqualTo(Duration.ofHours(1));
        assertThat(gap.plus(ZonedDateTime.parse("2026-03-29T00:00+01:00[Europe/Berlin]"), "PT30M"))
                .isEqualTo(ZonedDateTime.parse("2026-03-29T03:30+02:00[Europe/Berlin]"));
    }

    @Test
    void aRangeInTheRepeatedHourStartsAtItsFirstOccurrence() {
        WorkingCalendar repeated = WorkingCalendar.builder("repeated")
                .timeZone(BERLIN)
                .workingHours(List.of(DayOfWeek.values()), List.of(TimeRange.parse("02:30-03:30")))
                .build();

        // 2026-10-25: 02:00-03:00 happens twice; 02:30 CEST until 03:30 CET is two hours
        assertThat(repeated.workingTimeBetween(at("2026-10-24T00:00"), at("2026-10-26T00:00")))
                .isEqualTo(Duration.ofHours(1 + 2));
    }

    @Test
    void resolvesConcurrentlyAndDeterministically() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            Instant expected = office.plus(at("2026-03-06T16:00"), "P1DT7H");
            List<java.util.concurrent.Future<Instant>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 2000; i++) {
                results.add(pool.submit(() -> office.plus(at("2026-03-06T16:00"), "P1DT7H")));
            }
            for (java.util.concurrent.Future<Instant> result : results) {
                assertThat(result.get()).isEqualTo(expected);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRangeToMidnightRunsIntoTheNextDay() {
        WorkingCalendar late = WorkingCalendar.builder("late")
                .timeZone(BERLIN)
                .workingHours(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), List.of(TimeRange.parse("18:00-24:00")))
                .build();

        assertThat(local(late.plus(at("2026-03-02T17:00"), "PT7H"))).isEqualTo("2026-03-03T19:00");
        assertThat(late.isWorkingTime(at("2026-03-02T23:59:59"))).isTrue();
        assertThat(late.isWorkingTime(at("2026-03-03T00:00"))).isFalse();
    }

    @Test
    void convertsBetweenTheDateTypes() {
        ZonedDateTime start = at("2026-03-06T16:00").atZone(java.time.ZoneId.of("UTC"));

        assertThat(office.plus(start, "PT2H").toInstant()).isEqualTo(at("2026-03-09T09:00"));
        assertThat(office.plus(start, "PT2H").getZone()).isEqualTo(java.time.ZoneId.of("UTC"));
        assertThat(office.plus(Date.from(start.toInstant()), "PT2H")).isEqualTo(Date.from(at("2026-03-09T09:00")));
    }

    @Test
    void theBuilderValidates() {
        TimeRange day = TimeRange.parse("08:00-17:00");
        assertThatThrownBy(() -> WorkingCalendar.builder("a")
                        .workingHours(DayOfWeek.MONDAY, day)
                        .build())
                .hasMessageContaining("time zone is required");
        assertThatThrownBy(() -> WorkingCalendar.builder("a").timeZone(BERLIN).build())
                .hasMessageContaining("at least one weekday");
        assertThatThrownBy(() -> WorkingCalendar.builder("a")
                        .timeZone(BERLIN)
                        .workingHours(DayOfWeek.SUNDAY)
                        .build())
                .hasMessageContaining("at least one weekday");
        assertThatThrownBy(() -> WorkingCalendar.builder("a")
                        .workingHours(DayOfWeek.MONDAY, TimeRange.parse("08:00-12:00"), TimeRange.parse("11:00-13:00")))
                .hasMessageContaining("overlap");
        assertThatThrownBy(() -> WorkingCalendar.builder("a")
                        .workingHours(DayOfWeek.MONDAY, day)
                        .workingHours(DayOfWeek.MONDAY, day))
                .hasMessageContaining("set twice");
        assertThatThrownBy(() -> WorkingCalendar.builder("a b")
                        .timeZone(BERLIN)
                        .workingHours(DayOfWeek.MONDAY, day)
                        .build())
                .hasMessageContaining("calendar name");
    }

    @Test
    void timeRangesValidate() {
        assertThat(TimeRange.parse("08:00-24:00").toString()).isEqualTo("08:00-24:00");
        assertThat(TimeRange.parse("00:00-24:00")).isEqualTo(TimeRange.untilEndOfDay(java.time.LocalTime.MIDNIGHT));
        assertThatThrownBy(() -> new TimeRange(java.time.LocalTime.MIDNIGHT, java.time.LocalTime.MIDNIGHT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TimeRange(java.time.LocalTime.of(8, 0), java.time.LocalTime.MIDNIGHT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(TimeRange.parse(" 09:30 - 17:15 ")).isEqualTo(TimeRange.parse("09:30-17:15"));
        for (String bad : List.of(
                "08:00-00:00",
                "00:00-00:00",
                "08:00",
                "17:00-08:00",
                "08:00-08:00",
                "24:00-24:00",
                "8-17",
                "08:00-25:00",
                "a-b")) {
            assertThatThrownBy(() -> TimeRange.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
