/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Date;
import org.junit.jupiter.api.Test;

/** Reading and writing times; every assertion names its zone, so the default zone of the machine does not matter. */
class TimesTest {

    @Test
    void readsEveryKindOfIsoStringAndTruncatesToSeconds() {
        assertThat(Times.temporal("p", "2026-03-05")).isEqualTo(LocalDate.of(2026, 3, 5));
        assertThat(Times.temporal("p", "2026-03-05T09:00:00.987")).isEqualTo(LocalDateTime.of(2026, 3, 5, 9, 0, 0));
        assertThat(Times.temporal("p", "2026-03-05T09:00:00Z"))
                .isEqualTo(OffsetDateTime.of(2026, 3, 5, 9, 0, 0, 0, ZoneOffset.UTC));
        assertThat(Times.temporal("p", "2026-03-05T09:00:00+01:00"))
                .isEqualTo(OffsetDateTime.of(2026, 3, 5, 9, 0, 0, 0, ZoneOffset.ofHours(1)));
        assertThat(Times.temporal("p", "2026-03-05T09:00:00-05:00"))
                .isEqualTo(OffsetDateTime.of(2026, 3, 5, 9, 0, 0, 0, ZoneOffset.ofHours(-5)));
        assertThat(Times.temporal("p", "2026-03-05T09:00:00+01:00[Europe/Berlin]"))
                .isEqualTo(ZonedDateTime.of(2026, 3, 5, 9, 0, 0, 0, ZoneId.of("Europe/Berlin")));
    }

    @Test
    void readsJavaTypes() {
        Instant instant = Instant.parse("2026-03-05T09:00:00.500Z");

        assertThat(Times.temporal("p", Date.from(instant))).isEqualTo(Instant.parse("2026-03-05T09:00:00Z"));
        assertThat(Times.temporal("p", instant)).isEqualTo(Instant.parse("2026-03-05T09:00:00Z"));
        assertThat(Times.temporal("p", LocalDate.of(2026, 3, 5))).isEqualTo(LocalDate.of(2026, 3, 5));
    }

    @Test
    void refusesOtherTypesAndGarbageWithoutQuotingTheValue() {
        assertThatThrownBy(() -> Times.temporal("start", 42))
                .hasMessageContaining("Parameter 'start' must be an ISO-8601");
        assertThatThrownBy(() -> Times.temporal("start", "05.03.2026 hunter2"))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void windowBoundsAreReadInTheGivenZone() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");

        assertThat(Times.instant("p", "2026-03-05", berlin)).isEqualTo(Instant.parse("2026-03-04T23:00:00Z"));
        assertThat(Times.instant("p", "2026-03-05T09:00:00", berlin)).isEqualTo(Instant.parse("2026-03-05T08:00:00Z"));
        assertThat(Times.instant("p", "2026-03-05T09:00:00Z", berlin)).isEqualTo(Instant.parse("2026-03-05T09:00:00Z"));
        // summer time: the same wall clock is one hour earlier in UTC
        assertThat(Times.instant("p", "2026-07-05T09:00:00", berlin)).isEqualTo(Instant.parse("2026-07-05T07:00:00Z"));
    }

    @Test
    void formatsWithTheOffsetOfTheZoneOrAsADate() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        Instant winter = Instant.parse("2026-03-05T09:00:00Z");
        Instant summer = Instant.parse("2026-07-05T09:00:00Z");

        assertThat(Times.format(winter, berlin)).isEqualTo("2026-03-05T10:00:00+01:00");
        assertThat(Times.format(summer, berlin)).isEqualTo("2026-07-05T11:00:00+02:00");
        assertThat(Times.format(winter, ZoneOffset.UTC)).isEqualTo("2026-03-05T09:00:00Z");
        assertThat(Times.format(LocalDate.of(2026, 3, 5), berlin)).isEqualTo("2026-03-05");
    }

    @Test
    void zonesAreRegionIdsOrOffsets() {
        assertThat(Times.zone("timeZone", " Europe/Berlin ")).isEqualTo(ZoneId.of("Europe/Berlin"));
        assertThatThrownBy(() -> Times.zone("timeZone", "Berlin"))
                .hasMessageContaining("Parameter 'timeZone' is not a time zone id");
    }
}
