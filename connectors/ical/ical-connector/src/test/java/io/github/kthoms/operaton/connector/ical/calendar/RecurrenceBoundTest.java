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
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A hostile rule far before the window must cost bounded CPU time on the job-executor thread. */
class RecurrenceBoundTest {

    private static final IcalService SERVICE = IcalService.withDefaults();
    private static final Instant FROM = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-03-08T00:00:00Z");
    private static final Duration BOUND = Duration.ofSeconds(5);

    private static String hostile(String rule) {
        return calendar(lines(event("bomb", "DTSTART:19000101T000000Z", "DTEND:19000101T000001Z", "RRULE:" + rule)));
    }

    private static final Instant TEN_MINUTES = Instant.parse("2026-03-01T00:10:00Z");

    @Test
    void aMinutelyRuleStartingInTheYear1900CostsBoundedTimeForASmallWindow() {
        List<Map<String, Object>> occurrences = assertTimeoutPreemptively(
                BOUND, () -> SERVICE.expand(bytes(hostile("FREQ=MINUTELY")), FROM, TEN_MINUTES, ZoneOffset.UTC));

        assertThat(occurrences).hasSize(10);
    }

    @Test
    void aSecondlyRuleStartingInTheYear1900FailsAtTheLimitForABigWindow() {
        assertTimeoutPreemptively(
                BOUND,
                () -> assertThatThrownBy(
                                () -> SERVICE.expand(bytes(hostile("FREQ=SECONDLY")), FROM, TO, ZoneOffset.UTC))
                        .isInstanceOf(IcalOperationException.class)
                        .hasMessageContaining("maxOccurrences"));
    }

    @Test
    void aRareFilterOnASecondlyRuleCostsBoundedTimeWhenNothingMatchesTheWindow() {
        Instant midMarch = Instant.parse("2026-03-10T00:00:00Z");
        List<Map<String, Object>> occurrences = assertTimeoutPreemptively(
                BOUND,
                () -> SERVICE.expand(
                        bytes(hostile("FREQ=SECONDLY;BYMONTH=2")),
                        midMarch,
                        midMarch.plusSeconds(7 * 86400),
                        ZoneOffset.UTC));

        assertThat(occurrences).isEmpty();
    }

    @Test
    void aDailyRuleFrom2000StillExpandsCorrectlyInA2026Window() {
        String ics = calendar(
                lines(event("daily", "DTSTART:20000101T090000Z", "DTEND:20000101T100000Z", "RRULE:FREQ=DAILY")));
        List<Map<String, Object>> occurrences =
                assertTimeoutPreemptively(BOUND, () -> SERVICE.expand(bytes(ics), FROM, TO, ZoneOffset.UTC));

        assertThat(occurrences).hasSize(7);
        assertThat(occurrences.get(0)).containsEntry("start", "2026-03-01T09:00:00Z");
    }

    @Test
    void aSecondlyRuleWithItsStartInsideTheWindowStillFailsAtTheLimit() {
        String ics = calendar(
                lines(event("bomb", "DTSTART:20260302T090000Z", "DTEND:20260302T090001Z", "RRULE:FREQ=SECONDLY")));
        assertTimeoutPreemptively(
                BOUND,
                () -> assertThatThrownBy(() -> SERVICE.expand(bytes(ics), FROM, TO, ZoneOffset.UTC))
                        .hasMessageContaining("maxOccurrences"));
    }

    @Test
    void aSecondlyRuleThatNeverMatchesCostsBoundedTimeOverTheLongestWindow() {
        Instant from = Instant.parse("2026-03-01T00:00:00Z");
        Instant to = from.plusSeconds(3660L * 86400);
        List<Map<String, Object>> occurrences = assertTimeoutPreemptively(
                BOUND,
                () -> SERVICE.expand(
                        bytes(hostile("FREQ=SECONDLY;BYMONTH=2;BYMONTHDAY=30")), from, to, ZoneOffset.UTC));

        assertThat(occurrences).isEmpty();
    }
}
