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

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Expanding recurrences into the occurrences of a window, against the rules of RFC 5545. */
class ExpandTest {

    private static final IcalService SERVICE = IcalService.withDefaults();
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId UTC = ZoneOffset.UTC;

    private static List<Map<String, Object>> expand(String ics, String from, String to, ZoneId zone) {
        return SERVICE.expand(bytes(ics), Instant.parse(from), Instant.parse(to), zone);
    }

    private static List<Object> starts(List<Map<String, Object>> occurrences) {
        return occurrences.stream().map(o -> o.get("start")).toList();
    }

    @Test
    void aDailyRuleIsExpandedWithinTheWindowAndStopsAtCount() {
        String ics = calendar(lines(event(
                "daily",
                "DTSTART:20260302T090000Z",
                "DTEND:20260302T100000Z",
                "RRULE:FREQ=DAILY;COUNT=5",
                "SUMMARY:Stand-up")));

        List<Map<String, Object>> all = expand(ics, "2026-03-01T00:00:00Z", "2026-04-01T00:00:00Z", UTC);
        List<Map<String, Object>> part = expand(ics, "2026-03-03T00:00:00Z", "2026-03-05T00:00:00Z", UTC);

        assertThat(starts(all))
                .containsExactly(
                        "2026-03-02T09:00:00Z",
                        "2026-03-03T09:00:00Z",
                        "2026-03-04T09:00:00Z",
                        "2026-03-05T09:00:00Z",
                        "2026-03-06T09:00:00Z");
        assertThat(starts(part)).containsExactly("2026-03-03T09:00:00Z", "2026-03-04T09:00:00Z");
        assertThat(all.get(0))
                .containsEntry("uid", "daily")
                .containsEntry("summary", "Stand-up")
                .containsEntry("end", "2026-03-02T10:00:00Z")
                .containsEntry("recurring", true)
                .containsEntry("allDay", false);
    }

    @Test
    void theWindowIsHalfOpenAndAnOccurrenceOverlappingItsStartCounts() {
        String ics = calendar(lines(event("one", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z")));

        // an event that ends exactly at the window start does not overlap; one that is running at the start does
        assertThat(expand(ics, "2026-03-02T10:00:00Z", "2026-03-02T12:00:00Z", UTC))
                .isEmpty();
        assertThat(expand(ics, "2026-03-02T09:59:59Z", "2026-03-02T12:00:00Z", UTC))
                .hasSize(1);
        // an event that starts exactly at the window end is outside
        assertThat(expand(ics, "2026-03-02T07:00:00Z", "2026-03-02T09:00:00Z", UTC))
                .isEmpty();
        assertThat(expand(ics, "2026-03-02T07:00:00Z", "2026-03-02T09:00:01Z", UTC))
                .hasSize(1);
    }

    @Test
    void aWeeklyRuleKeepsTheLocalTimeAcrossTheDaylightSavingChange() {
        String ics = calendar(lines(
                Ics.BERLIN,
                event(
                        "weekly",
                        "DTSTART;TZID=Europe/Berlin:20260320T090000",
                        "DTEND;TZID=Europe/Berlin:20260320T100000",
                        "RRULE:FREQ=WEEKLY;COUNT=3")));

        List<Map<String, Object>> occurrences = expand(ics, "2026-03-01T00:00:00Z", "2026-05-01T00:00:00Z", BERLIN);

        // Europe/Berlin changes to summer time on 2026-03-29: 09:00 stays 09:00 local, the offset changes
        assertThat(starts(occurrences))
                .containsExactly("2026-03-20T09:00:00+01:00", "2026-03-27T09:00:00+01:00", "2026-04-03T09:00:00+02:00");
        assertThat(expand(ics, "2026-03-01T00:00:00Z", "2026-05-01T00:00:00Z", UTC)
                        .get(2))
                .containsEntry("start", "2026-04-03T07:00:00Z");
    }

    @Test
    void exceptionDatesRemoveOccurrencesAndRecurrenceDatesAddThem() {
        String ics = calendar(lines(event(
                "series",
                "DTSTART:20260302T090000Z",
                "DTEND:20260302T100000Z",
                "RRULE:FREQ=DAILY;COUNT=4",
                "EXDATE:20260303T090000Z",
                "RDATE:20260310T090000Z")));

        assertThat(starts(expand(ics, "2026-03-01T00:00:00Z", "2026-04-01T00:00:00Z", UTC)))
                .containsExactly(
                        "2026-03-02T09:00:00Z", "2026-03-04T09:00:00Z", "2026-03-05T09:00:00Z", "2026-03-10T09:00:00Z");
    }

    @Test
    void anOverriddenInstanceReplacesTheMasterOccurrenceAndACancelledOneIsDropped() {
        String ics = calendar(lines(
                event(
                        "series",
                        "DTSTART:20260302T090000Z",
                        "DTEND:20260302T100000Z",
                        "RRULE:FREQ=DAILY;COUNT=4",
                        "SUMMARY:Regular"),
                event(
                        "series",
                        "RECURRENCE-ID:20260303T090000Z",
                        "DTSTART:20260303T140000Z",
                        "DTEND:20260303T150000Z",
                        "SUMMARY:Moved"),
                event("series", "RECURRENCE-ID:20260304T090000Z", "DTSTART:20260304T090000Z", "STATUS:CANCELLED")));

        List<Map<String, Object>> occurrences = expand(ics, "2026-03-01T00:00:00Z", "2026-04-01T00:00:00Z", UTC);

        assertThat(starts(occurrences))
                .containsExactly("2026-03-02T09:00:00Z", "2026-03-03T14:00:00Z", "2026-03-05T09:00:00Z");
        assertThat(occurrences.get(1)).containsEntry("summary", "Moved");
        assertThat(occurrences.get(0)).containsEntry("summary", "Regular");
    }

    @Test
    void aCancelledEventIsNotExpanded() {
        String ics = calendar(
                lines(event("gone", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "STATUS:CANCELLED")));

        assertThat(expand(ics, "2026-03-01T00:00:00Z", "2026-04-01T00:00:00Z", UTC))
                .isEmpty();
    }

    @Test
    void allDayEventsRecurByDateAndAreReportedAsDates() {
        String ics = calendar(lines(event(
                "monthly", "DTSTART;VALUE=DATE:20260105", "DTEND;VALUE=DATE:20260107", "RRULE:FREQ=MONTHLY;COUNT=3")));

        List<Map<String, Object>> occurrences = expand(ics, "2026-01-01T00:00:00Z", "2026-12-31T00:00:00Z", UTC);

        assertThat(starts(occurrences)).containsExactly("2026-01-05", "2026-02-05", "2026-03-05");
        assertThat(occurrences.get(0)).containsEntry("end", "2026-01-07").containsEntry("allDay", true);
    }

    @Test
    void aRuleWithoutEndIsBoundedByTheWindow() {
        String ics = calendar(
                lines(event("forever", "DTSTART:20200101T090000Z", "DTEND:20200101T100000Z", "RRULE:FREQ=DAILY")));

        List<Map<String, Object>> occurrences = expand(ics, "2026-03-01T00:00:00Z", "2026-03-04T00:00:00Z", UTC);

        assertThat(starts(occurrences))
                .containsExactly("2026-03-01T09:00:00Z", "2026-03-02T09:00:00Z", "2026-03-03T09:00:00Z");
    }

    @Test
    void byDayRulesOfMonthsAndUntilAreHonoured() {
        String ics = calendar(lines(
                event(
                        "second-tuesday",
                        "DTSTART:20260310T090000Z",
                        "DTEND:20260310T100000Z",
                        "RRULE:FREQ=MONTHLY;BYDAY=2TU;UNTIL=20260531T000000Z"),
                event(
                        "mwf",
                        "DTSTART:20260302T080000Z",
                        "DTEND:20260302T083000Z",
                        "RRULE:FREQ=WEEKLY;BYDAY=MO,WE,FR;COUNT=4")));

        List<Map<String, Object>> occurrences = expand(ics, "2026-03-01T00:00:00Z", "2026-07-01T00:00:00Z", UTC);

        assertThat(occurrences)
                .extracting(o -> o.get("uid") + " " + o.get("start"))
                .containsExactly(
                        "mwf 2026-03-02T08:00:00Z",
                        "mwf 2026-03-04T08:00:00Z",
                        "mwf 2026-03-06T08:00:00Z",
                        "mwf 2026-03-09T08:00:00Z",
                        "second-tuesday 2026-03-10T09:00:00Z",
                        "second-tuesday 2026-04-14T09:00:00Z",
                        "second-tuesday 2026-05-12T09:00:00Z");
    }

    @Test
    void occurrencesOfSeveralEventsAreSortedByStart() {
        String ics = calendar(lines(
                event("late", "DTSTART:20260302T150000Z", "DTEND:20260302T160000Z"),
                event("early", "DTSTART:20260302T080000Z", "DTEND:20260302T090000Z")));

        assertThat(expand(ics, "2026-03-01T00:00:00Z", "2026-03-04T00:00:00Z", UTC))
                .extracting(o -> o.get("uid"))
                .containsExactly("early", "late");
    }

    @Test
    void anAdversarialRuleFailsFastAtTheOccurrenceLimit() {
        String ics = calendar(
                lines(event("bomb", "DTSTART:20260302T090000Z", "DTEND:20260302T090001Z", "RRULE:FREQ=SECONDLY")));

        long started = System.nanoTime();
        assertThatThrownBy(() -> expand(ics, "2026-03-02T00:00:00Z", "2026-12-31T00:00:00Z", UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("more than 5000 occurrences")
                .hasMessageContaining("maxOccurrences");
        assertThat(System.nanoTime() - started).isLessThan(10_000_000_000L);
    }

    @Test
    void aHugeSummaryRepeatedInEveryOccurrenceIsBoundedByTheDocumentLimit() {
        String summary = "S".repeat(100_000);
        String ics = calendar(lines(event(
                "big",
                "DTSTART:20260302T090000Z",
                "DTEND:20260302T093000Z",
                "RRULE:FREQ=DAILY;COUNT=60",
                "SUMMARY:" + summary)));
        Settings d = Settings.defaults();
        IcalService limited = new IcalService(new Settings(
                2_000_000L,
                d.maxEvents(),
                d.maxOccurrences(),
                d.maxWindowDays(),
                d.connectTimeout(),
                d.requestTimeout(),
                d.allowedHosts(),
                d.allowInsecureHttp(),
                d.stringVariableLimit(),
                d.prodId()));

        // 19 occurrences carry 1.9 million characters: inside the limit; 60 carry 6 million: outside
        assertThat(limited.expand(
                        bytes(ics), Instant.parse("2026-03-02T00:00:00Z"), Instant.parse("2026-03-20T00:00:00Z"), UTC))
                .hasSize(18);
        assertThatThrownBy(() -> limited.expand(
                        bytes(ics), Instant.parse("2026-03-02T00:00:00Z"), Instant.parse("2026-05-01T00:00:00Z"), UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("characters of text (maxDocumentBytes)");
    }

    @Test
    void aHugeUidRepeatedInEveryOccurrenceIsBoundedToo() {
        String uid = "U".repeat(100_000);
        String ics = calendar(
                lines(event(uid, "DTSTART:20260302T090000Z", "DTEND:20260302T093000Z", "RRULE:FREQ=DAILY;COUNT=60")));
        Settings d = Settings.defaults();
        IcalService limited = new IcalService(new Settings(
                2_000_000L,
                d.maxEvents(),
                d.maxOccurrences(),
                d.maxWindowDays(),
                d.connectTimeout(),
                d.requestTimeout(),
                d.allowedHosts(),
                d.allowInsecureHttp(),
                d.stringVariableLimit(),
                d.prodId()));

        assertThatThrownBy(() -> limited.expand(
                        bytes(ics), Instant.parse("2026-03-02T00:00:00Z"), Instant.parse("2026-05-01T00:00:00Z"), UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("characters of text (maxDocumentBytes)");
    }

    @Test
    void theOccurrenceLimitHoldsAtTheBoundary() {
        Settings d = Settings.defaults();
        IcalService three = new IcalService(new Settings(
                d.maxDocumentBytes(),
                d.maxEvents(),
                3,
                d.maxWindowDays(),
                d.connectTimeout(),
                d.requestTimeout(),
                d.allowedHosts(),
                d.allowInsecureHttp(),
                d.stringVariableLimit(),
                d.prodId()));
        String exactly = calendar(
                lines(event("e", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "RRULE:FREQ=DAILY;COUNT=3")));
        String more = calendar(
                lines(event("e", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "RRULE:FREQ=DAILY;COUNT=4")));
        Instant from = Instant.parse("2026-03-01T00:00:00Z");
        Instant to = Instant.parse("2026-04-01T00:00:00Z");

        assertThat(three.expand(bytes(exactly), from, to, UTC)).hasSize(3);
        assertThatThrownBy(() -> three.expand(bytes(more), from, to, UTC))
                .hasMessageContaining("more than 3 occurrences");
    }

    @Test
    void theWindowIsValidated() {
        String ics = calendar(lines(event("e", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z")));
        Instant from = Instant.parse("2026-03-01T00:00:00Z");

        assertThatThrownBy(() -> SERVICE.expand(bytes(ics), from, from, UTC))
                .hasMessageContaining("'to' is not after 'from'");
        assertThatThrownBy(() -> SERVICE.expand(bytes(ics), from, from.plusSeconds(3660L * 86400 + 1), UTC))
                .hasMessageContaining("longer than 3660 days (maxWindowDays)");
        assertThat(SERVICE.expand(bytes(ics), from, from.plusSeconds(3660L * 86400), UTC))
                .hasSize(1);
    }

    @Test
    void aThisAndFutureOverrideIsRefusedInsteadOfBeingMisread() {
        String ics = calendar(lines(
                event("series", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "RRULE:FREQ=DAILY;COUNT=4"),
                event(
                        "series",
                        "RECURRENCE-ID;RANGE=THISANDFUTURE:20260303T090000Z",
                        "DTSTART:20260303T140000Z",
                        "DTEND:20260303T150000Z")));

        assertThatThrownBy(() -> expand(ics, "2026-03-01T00:00:00Z", "2026-04-01T00:00:00Z", UTC))
                .hasMessageContaining("RANGE parameter (THISANDFUTURE), which is not supported");
    }
}
