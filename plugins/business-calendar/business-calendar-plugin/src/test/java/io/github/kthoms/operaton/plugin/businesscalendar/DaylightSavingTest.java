/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.at;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/**
 * Working ranges are measured in elapsed time. In Europe/Berlin the clocks went forward on 2026-03-29 (02:00 became
 * 03:00) and back on 2026-10-25 (03:00 became 02:00); the night calendar works every day from 01:00 to 04:00 local.
 */
class DaylightSavingTest {

    private final WorkingCalendar night = Calendars.night();
    private final WorkingCalendar office = Calendars.office();

    @Test
    void theSpringForwardDayHasTwoHoursOfWorkingTime() {
        Instant windowStart =
                ZonedDateTime.parse("2026-03-29T01:00+01:00[Europe/Berlin]").toInstant();
        Instant windowEnd =
                ZonedDateTime.parse("2026-03-29T04:00+02:00[Europe/Berlin]").toInstant();

        assertThat(night.workingTimeBetween(windowStart, windowEnd)).isEqualTo(Duration.ofHours(2));
        assertThat(night.plus(windowStart, "PT2H")).isEqualTo(windowEnd);
    }

    @Test
    void workContinuesOnTheNextDayAfterTheShortSpringDay() {
        Instant result = night.plus(at("2026-03-28T22:00"), "PT3H");

        assertThat(result.atZone(Calendars.BERLIN))
                .isEqualTo(ZonedDateTime.parse("2026-03-30T02:00+02:00[Europe/Berlin]"));
    }

    @Test
    void theFallBackDayHasFourHoursOfWorkingTime() {
        Instant windowStart =
                ZonedDateTime.parse("2026-10-25T01:00+02:00[Europe/Berlin]").toInstant();
        Instant windowEnd =
                ZonedDateTime.parse("2026-10-25T04:00+01:00[Europe/Berlin]").toInstant();

        assertThat(night.workingTimeBetween(windowStart, windowEnd)).isEqualTo(Duration.ofHours(4));
        assertThat(night.plus(ZonedDateTime.parse("2026-10-25T00:30+02:00[Europe/Berlin]"), "PT4H"))
                .isEqualTo(ZonedDateTime.parse("2026-10-25T04:00+01:00[Europe/Berlin]"));
    }

    @Test
    void workContinuesOnTheNextDayAfterTheLongAutumnDay() {
        ZonedDateTime result = night.plus(ZonedDateTime.parse("2026-10-25T00:30+02:00[Europe/Berlin]"), "PT5H");

        assertThat(result).isEqualTo(ZonedDateTime.parse("2026-10-26T02:00+01:00[Europe/Berlin]"));
    }

    @Test
    void workingDaysKeepTheLocalTimeOfDayAcrossTheChange() {
        // Saturday 2026-03-28 10:00 CET, the next working day is Monday 2026-03-30, which is in CEST
        ZonedDateTime result = office.plus(ZonedDateTime.parse("2026-03-28T10:00+01:00[Europe/Berlin]"), "P1D");

        assertThat(result).isEqualTo(ZonedDateTime.parse("2026-03-30T10:00+02:00[Europe/Berlin]"));
    }

    @Test
    void workingHoursOfADayWithoutTheChangeAreUnaffected() {
        // Friday 2026-03-27 16:00 CET + 2h: 1h on Friday, 1h on Monday 2026-03-30 which is CEST
        ZonedDateTime result = office.plus(ZonedDateTime.parse("2026-03-27T16:00+01:00[Europe/Berlin]"), "PT2H");

        assertThat(result).isEqualTo(ZonedDateTime.parse("2026-03-30T09:00+02:00[Europe/Berlin]"));
    }
}
