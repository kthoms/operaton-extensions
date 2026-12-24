/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static io.github.kthoms.operaton.connector.ical.calendar.Ics.bytes;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.calendar;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.event;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.lines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.calendar.IcalService.FreeBusyResult;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService.WorkingTime;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Busy and free times: merging, transparency, working hours and the minimum free duration. */
class FreeBusyTest {

    private static final IcalService SERVICE = IcalService.withDefaults();
    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final Instant MONDAY = Instant.parse("2026-03-02T00:00:00Z");

    private static FreeBusyResult run(
            String ics, Instant from, Instant to, Duration minimum, WorkingTime working, ZoneId zone) {
        return SERVICE.freeBusy(bytes(ics), from, to, zone, minimum, working);
    }

    private static List<String> spans(List<Map<String, Object>> intervals) {
        return intervals.stream().map(i -> i.get("start") + " " + i.get("end")).toList();
    }

    @Test
    void overlappingAndTouchingEventsMergeIntoOneBusyInterval() {
        String ics = calendar(lines(
                event("a", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z"),
                event("b", "DTSTART:20260302T093000Z", "DTEND:20260302T110000Z"),
                event("c", "DTSTART:20260302T110000Z", "DTEND:20260302T113000Z"),
                event("d", "DTSTART:20260302T140000Z", "DTEND:20260302T150000Z")));

        FreeBusyResult result = run(ics, MONDAY.plusSeconds(8 * 3600), MONDAY.plusSeconds(16 * 3600), null, null, UTC);

        assertThat(spans(result.busy()))
                .containsExactly(
                        "2026-03-02T09:00:00Z 2026-03-02T11:30:00Z", "2026-03-02T14:00:00Z 2026-03-02T15:00:00Z");
        assertThat(spans(result.free()))
                .containsExactly(
                        "2026-03-02T08:00:00Z 2026-03-02T09:00:00Z",
                        "2026-03-02T11:30:00Z 2026-03-02T14:00:00Z",
                        "2026-03-02T15:00:00Z 2026-03-02T16:00:00Z");
        assertThat(result.busyMinutes()).isEqualTo(150 + 60);
        assertThat(result.freeMinutes()).isEqualTo(60 + 150 + 60);
        assertThat(result.busy().get(0)).containsEntry("minutes", 150L);
    }

    @Test
    void busyIsClippedToTheWindow() {
        String ics = calendar(lines(event("a", "DTSTART:20260302T080000Z", "DTEND:20260302T120000Z")));

        FreeBusyResult result = run(ics, MONDAY.plusSeconds(10 * 3600), MONDAY.plusSeconds(14 * 3600), null, null, UTC);

        assertThat(spans(result.busy())).containsExactly("2026-03-02T10:00:00Z 2026-03-02T12:00:00Z");
        assertThat(spans(result.free())).containsExactly("2026-03-02T12:00:00Z 2026-03-02T14:00:00Z");
    }

    @Test
    void transparentCancelledAndZeroLengthEventsAreNotBusy() {
        String ics = calendar(lines(
                event("free", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "TRANSP:TRANSPARENT"),
                event("gone", "DTSTART:20260302T100000Z", "DTEND:20260302T110000Z", "STATUS:CANCELLED"),
                event("point", "DTSTART:20260302T120000Z", "DTEND:20260302T120000Z"),
                event("real", "DTSTART:20260302T130000Z", "DTEND:20260302T140000Z")));

        FreeBusyResult result = run(ics, MONDAY, MONDAY.plusSeconds(86400), null, null, UTC);

        assertThat(spans(result.busy())).containsExactly("2026-03-02T13:00:00Z 2026-03-02T14:00:00Z");
    }

    @Test
    void recurringEventsCountAndAllDayEventsBlockTheDay() {
        String ics = calendar(lines(
                event("daily", "DTSTART:20260302T090000Z", "DTEND:20260302T093000Z", "RRULE:FREQ=DAILY;COUNT=2"),
                event("holiday", "DTSTART;VALUE=DATE:20260304", "DTEND;VALUE=DATE:20260305")));

        FreeBusyResult result = run(ics, MONDAY, MONDAY.plusSeconds(4 * 86400), null, null, UTC);

        assertThat(spans(result.busy()))
                .containsExactly(
                        "2026-03-02T09:00:00Z 2026-03-02T09:30:00Z",
                        "2026-03-03T09:00:00Z 2026-03-03T09:30:00Z",
                        "2026-03-04T00:00:00Z 2026-03-05T00:00:00Z");
    }

    @Test
    void workingHoursLimitFreeTimeToWorkdaysAndHoursInTheZone() {
        // Monday 2026-03-02 to Wednesday 2026-03-04 in Berlin; one meeting on Monday 10:00-11:00 local
        String ics = calendar(lines(
                Ics.BERLIN,
                event("m", "DTSTART;TZID=Europe/Berlin:20260302T100000", "DTEND;TZID=Europe/Berlin:20260302T110000")));
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        WorkingTime working = new WorkingTime(
                LocalTime.of(9, 0), LocalTime.of(17, 0), EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));

        FreeBusyResult result = run(
                ics,
                Instant.parse("2026-03-01T23:00:00Z"),
                Instant.parse("2026-03-03T23:00:00Z"),
                null,
                working,
                berlin);

        assertThat(spans(result.free()))
                .containsExactly(
                        "2026-03-02T09:00:00+01:00 2026-03-02T10:00:00+01:00",
                        "2026-03-02T11:00:00+01:00 2026-03-02T17:00:00+01:00",
                        "2026-03-03T09:00:00+01:00 2026-03-03T17:00:00+01:00");
        assertThat(result.freeMinutes()).isEqualTo(60 + 360 + 480);
    }

    @Test
    void weekendsAreSkippedWhenOnlyWorkdaysCount() {
        String ics = calendar();
        WorkingTime working = new WorkingTime(
                LocalTime.of(9, 0), LocalTime.of(10, 0), EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
        Instant friday = Instant.parse("2026-03-06T00:00:00Z");

        FreeBusyResult result = run(ics, friday, friday.plusSeconds(4 * 86400), null, working, UTC);

        assertThat(spans(result.free()))
                .containsExactly(
                        "2026-03-06T09:00:00Z 2026-03-06T10:00:00Z", "2026-03-09T09:00:00Z 2026-03-09T10:00:00Z");
    }

    @Test
    void shorterFreeGapsThanTheMinimumAreNotReportedAndTheBoundaryCounts() {
        String ics = calendar(lines(
                event("a", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z"),
                event("b", "DTSTART:20260302T103000Z", "DTEND:20260302T113000Z"),
                event("c", "DTSTART:20260302T120000Z", "DTEND:20260302T130000Z")));
        Instant from = MONDAY.plusSeconds(9 * 3600);
        Instant to = MONDAY.plusSeconds(13 * 3600);

        FreeBusyResult thirty = run(ics, from, to, Duration.ofMinutes(30), null, UTC);
        FreeBusyResult thirtyOne = run(ics, from, to, Duration.ofMinutes(31), null, UTC);

        assertThat(thirty.free()).hasSize(2);
        assertThat(thirtyOne.free()).isEmpty();
        assertThat(thirtyOne.busyMinutes()).isEqualTo(180);
    }

    @Test
    void aWorkdayThatEndsBeforeItStartsAndANegativeMinimumAreRefused() {
        String ics = calendar();

        assertThatThrownBy(() -> run(ics, MONDAY, MONDAY.plusSeconds(3600), Duration.ofMinutes(-1), null, UTC))
                .hasMessageContaining("minimum free duration must not be negative");
        assertThatThrownBy(() -> run(
                        ics,
                        MONDAY,
                        MONDAY.plusSeconds(86400),
                        null,
                        new WorkingTime(LocalTime.of(17, 0), LocalTime.of(9, 0), EnumSet.of(DayOfWeek.MONDAY)),
                        UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("end of the working day must be after its start");
    }
}
