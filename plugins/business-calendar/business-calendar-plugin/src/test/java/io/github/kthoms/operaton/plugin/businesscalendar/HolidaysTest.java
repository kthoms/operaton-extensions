/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.MonthDay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class HolidaysTest {

    @ParameterizedTest(name = "Easter {0} is {1}")
    @CsvSource({
        "1818, 1818-03-22",
        "2000, 2000-04-23",
        "2024, 2024-03-31",
        "2025, 2025-04-20",
        "2026, 2026-04-05",
        "2027, 2027-03-28",
        "2028, 2028-04-16",
        "2029, 2029-04-01",
        "2030, 2030-04-21",
        "2038, 2038-04-25",
    })
    void computesEasterSunday(int year, String expected) {
        assertThat(Holidays.easterSunday(year)).isEqualTo(LocalDate.parse(expected));
    }

    @ParameterizedTest(name = "{0} matches {1}: {2}")
    @CsvSource({
        "2026-12-24, 2026-12-24, true",
        "2026-12-24, 2026-12-23, false",
        "2026-12-24, 2027-12-24, false",
        "2026-12-24..2027-01-02, 2026-12-23, false",
        "2026-12-24..2027-01-02, 2026-12-24, true",
        "2026-12-24..2027-01-02, 2027-01-01, true",
        "2026-12-24..2027-01-02, 2027-01-02, true",
        "2026-12-24..2027-01-02, 2027-01-03, false",
        "12-25, 2026-12-25, true",
        "12-25, 1999-12-25, true",
        "12-25, 2026-12-26, false",
        "02-29, 2028-02-29, true",
        "02-29, 2027-02-28, false",
        "02-29, 2027-03-01, false",
        "easter, 2026-04-05, true",
        "easter, 2026-04-06, false",
        "easter+1, 2026-04-06, true",
        "easter+1, 2027-03-29, true",
        "easter-2, 2026-04-03, true",
        "easter+50, 2026-05-25, true",
        "easter-46, 2026-02-18, true",
        "' easter+1 ', 2026-04-06, true",
    })
    void parsesAndMatchesEntries(String entry, String date, boolean expected) {
        assertThat(Holidays.parse(entry).isHoliday(LocalDate.parse(date))).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "tomorrow",
                "2026-13-01",
                "2026-02-30",
                "13-45",
                "easter+101",
                "easter-101",
                "easter+",
                "Easter",
                "2026-12-24..2026-12-01",
                "12/25"
            })
    void rejectsInvalidEntries(String entry) {
        assertThatThrownBy(() -> Holidays.parse(entry))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'" + entry.strip() + "'");
    }

    @Test
    void aYearlyRangeMayRunOverTheTurnOfTheYear() {
        Holiday closure = Holidays.yearly(MonthDay.of(12, 30), 4, 2026);

        assertThat(closure.isHoliday(LocalDate.of(2025, 12, 31))).isFalse();
        assertThat(closure.isHoliday(LocalDate.of(2026, 1, 1))).isFalse();
        assertThat(closure.isHoliday(LocalDate.of(2026, 12, 30))).isTrue();
        assertThat(closure.isHoliday(LocalDate.of(2027, 1, 2))).isTrue();
        assertThat(closure.isHoliday(LocalDate.of(2027, 1, 3))).isFalse();
        assertThat(closure.isHoliday(LocalDate.of(2028, 1, 1))).isTrue();
    }
}
