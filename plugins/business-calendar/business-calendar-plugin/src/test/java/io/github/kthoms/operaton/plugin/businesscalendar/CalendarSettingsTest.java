/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalendarSettingsTest {

    private static final String LINES = """
            # the support desk
            support.time-zone=Europe/Berlin
            support.working-hours.MON-THU=08:00-12:00,13:00-17:00
            support.working-hours.FRI=08:00-12:00
            support.working-hours.SAT,SUN=off
            support.holidays=2026-12-24, 12-25 ,easter+1
            support.holiday-files=classpath:/company-closures.ics

            night.time-zone=UTC
            night.working-hours.monday-sunday=22:00-24:00
            """;

    @Test
    void parsesCalendarsFromLines() {
        Map<String, CalendarSettings> parsed = CalendarSettings.parseLines("test", LINES);

        assertThat(parsed).containsOnlyKeys("support", "night");
        CalendarSettings support = parsed.get("support");
        assertThat(support.getTimeZone()).isEqualTo("Europe/Berlin");
        assertThat(support.getWorkingHours())
                .containsEntry("MON-THU", "08:00-12:00,13:00-17:00")
                .containsEntry("SAT,SUN", "off");
        assertThat(support.getHolidays()).containsExactly("2026-12-24", "12-25", "easter+1");
        assertThat(support.getHolidayFiles()).containsExactly("classpath:/company-closures.ics");
    }

    @Test
    void buildsTheCalendar() {
        WorkingCalendar support =
                CalendarSettings.parseLines("test", LINES).get("support").toCalendar("support");

        assertThat(support.zone()).isEqualTo(ZoneId.of("Europe/Berlin"));
        assertThat(support.workingHours(DayOfWeek.TUESDAY))
                .containsExactly(TimeRange.parse("08:00-12:00"), TimeRange.parse("13:00-17:00"));
        assertThat(support.workingHours(DayOfWeek.FRIDAY)).containsExactly(TimeRange.parse("08:00-12:00"));
        assertThat(support.workingHours(DayOfWeek.SATURDAY)).isEmpty();
        assertThat(support.isHoliday(LocalDate.of(2026, 12, 24))).isTrue();
        assertThat(support.isHoliday(LocalDate.of(2030, 12, 25))).isTrue();
        assertThat(support.isHoliday(LocalDate.of(2026, 3, 13)))
                .as("one-off event of the ics file")
                .isTrue();
        assertThat(support.isHoliday(LocalDate.of(2031, 3, 16)))
                .as("yearly event of the ics file")
                .isTrue();
        assertThat(support.isHoliday(LocalDate.of(2026, 3, 17))).isFalse();
        CalendarSettings night = CalendarSettings.parseLines("test", LINES).get("night");
        assertThat(night.toCalendar("night").workingHours(DayOfWeek.SUNDAY))
                .containsExactly(TimeRange.parse("22:00-24:00"));
    }

    @Test
    void rejectsMalformedLines() {
        assertParseFails("support.time-zone", "line 1", "not 'key=value'");
        assertParseFails("time-zone=UTC", "line 1", "not '<calendar>.<setting>'");
        assertParseFails("support.timezone=UTC", "line 1", "unknown setting 'timezone'");
        assertParseFails("support.working-hours.=08:00-17:00", "unknown setting");
        assertParseFails("a.time-zone=UTC\nb.time-zone=UTC\na.time-zone=UTC", "line 3", "set twice");
    }

    private static void assertParseFails(String text, String... parts) {
        assertThatThrownBy(() -> CalendarSettings.parseLines("test", text))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> {
                    for (String part : parts) {
                        assertThat(e.getMessage()).contains(part);
                    }
                });
    }

    @Test
    void rejectsInvalidSettingsNamingTheCalendar() {
        assertBuildFails("x.working-hours.MON=08:00-17:00", "calendar 'x'", "time-zone is required");
        assertBuildFails("x.time-zone=UTC", "calendar 'x'", "working-hours needs at least one entry");
        assertBuildFails("x.time-zone=Mars/Olympus\nx.working-hours.MON=08:00-17:00", "Mars/Olympus");
        assertBuildFails("x.time-zone=UTC\nx.working-hours.FUN=08:00-17:00", "'FUN' is not a weekday");
        assertBuildFails("x.time-zone=UTC\nx.working-hours.FRI-MON=08:00-17:00", "runs backwards");
        assertBuildFails("x.time-zone=UTC\nx.working-hours.MON-WED,TUE=08:00-17:00", "names TUESDAY twice");
        assertBuildFails(
                "x.time-zone=UTC\nx.working-hours.MON-WED=08:00-17:00\nx.working-hours.WED=09:00-10:00",
                "WEDNESDAY are set twice");
        assertBuildFails("x.time-zone=UTC\nx.working-hours.MON=17:00-08:00", "must end after");
        assertBuildFails("x.time-zone=UTC\nx.working-hours.MON=08:00-17:00\nx.holidays=christmas", "'christmas'");
        assertBuildFails(
                "x.time-zone=UTC\nx.working-hours.MON=08:00-17:00\nx.holiday-files=classpath:/missing.ics",
                "classpath resource 'missing.ics' not found");
        assertBuildFails("x.time-zone=UTC\nx.working-hours.MON=off", "at least one weekday");
    }

    private static void assertBuildFails(String text, String... parts) {
        assertThatThrownBy(
                        () -> CalendarSettings.parseLines("test", text).get("x").toCalendar("x"))
                .satisfies(e -> {
                    for (String part : parts) {
                        assertThat(e.getMessage()).contains(part);
                    }
                });
    }

    @Test
    void readsHolidayFilesFromThePath(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path ics = dir.resolve("closures.ics");
        java.nio.file.Files.writeString(
                ics, "BEGIN:VCALENDAR\nBEGIN:VEVENT\nDTSTART;VALUE=DATE:20260401\nEND:VEVENT\nEND:VCALENDAR\n");
        for (String location : List.of(ics.toString(), ics.toUri().toString())) {
            CalendarSettings settings = new CalendarSettings();
            settings.setTimeZone("UTC");
            settings.setWorkingHours(Map.of("MON-FRI", "08:00-17:00"));
            settings.setHolidayFiles(List.of(location));

            assertThat(settings.toCalendar("x").isHoliday(LocalDate.of(2026, 4, 1)))
                    .isTrue();
        }
    }

    @Test
    void anUnreadableHolidayFileFailsLoudly() {
        CalendarSettings settings = new CalendarSettings();
        settings.setTimeZone("UTC");
        settings.setWorkingHours(Map.of("MON-FRI", "08:00-17:00"));
        settings.setHolidayFiles(List.of("/does/not/exist.ics"));

        assertThatThrownBy(() -> settings.toCalendar("x"))
                .isInstanceOf(java.io.UncheckedIOException.class)
                .hasMessageContaining("/does/not/exist.ics");
    }
}
