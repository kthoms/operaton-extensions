/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.businesscalendar.BusinessCalendarPlugin;
import io.github.kthoms.operaton.plugin.businesscalendar.TimeRange;
import io.github.kthoms.operaton.plugin.businesscalendar.WorkingCalendar;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class BusinessCalendarAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.plugin.business-calendar.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BusinessCalendarAutoConfiguration.class));

    @Test
    void registersThePluginWithTheBoundCalendars() {
        runner.withPropertyValues(
                        PREFIX + "default-calendar=support",
                        PREFIX + "calendars.support.time-zone=Europe/Berlin",
                        PREFIX + "calendars.support.working-hours.MON-FRI=08:00-12:00,13:00-17:00",
                        PREFIX + "calendars.support.working-hours.SAT=10:00-14:00",
                        PREFIX + "calendars.support.holidays=12-25,easter+1",
                        PREFIX + "calendars.night.time-zone=UTC",
                        PREFIX + "calendars.night.working-hours.MON-SUN=22:00-24:00")
                .run(context -> {
                    assertThat(context).hasSingleBean(BusinessCalendarPlugin.class);
                    BusinessCalendarPlugin plugin = context.getBean(BusinessCalendarPlugin.class);
                    plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
                    assertThat(plugin.getCalendars().names()).containsExactlyInAnyOrder("support", "night");
                    WorkingCalendar support =
                            plugin.getCalendars().defaultCalendar().orElseThrow();
                    assertThat(support.name()).isEqualTo("support");
                    assertThat(support.zone()).isEqualTo(ZoneId.of("Europe/Berlin"));
                    assertThat(support.workingHours(DayOfWeek.WEDNESDAY))
                            .containsExactly(TimeRange.parse("08:00-12:00"), TimeRange.parse("13:00-17:00"));
                    assertThat(support.workingHours(DayOfWeek.SATURDAY))
                            .containsExactly(TimeRange.parse("10:00-14:00"));
                    assertThat(support.workingHours(DayOfWeek.SUNDAY)).isEmpty();
                    assertThat(support.isHoliday(LocalDate.of(2027, 12, 25))).isTrue();
                    assertThat(support.isHoliday(LocalDate.of(2026, 4, 6))).isTrue();
                    assertThat(support.isHoliday(LocalDate.of(2026, 4, 7))).isFalse();
                });
    }

    @Test
    void anInvalidCalendarFailsTheContext() {
        runner.withPropertyValues(
                        PREFIX + "calendars.support.time-zone=Mars/Olympus",
                        PREFIX + "calendars.support.working-hours.MON-FRI=08:00-17:00")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("calendar 'support'")
                        .hasStackTraceContaining("Mars/Olympus"));
    }

    @Test
    void aCalendarWithoutWorkingHoursFailsTheContext() {
        runner.withPropertyValues(PREFIX + "calendars.support.time-zone=UTC")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("working-hours"));
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(BusinessCalendarPlugin.class));
    }

    @Test
    void backsOffForAUserDefinedPlugin() {
        BusinessCalendarPlugin own = new BusinessCalendarPlugin();
        runner.withBean(BusinessCalendarPlugin.class, () -> own)
                .run(context -> assertThat(context.getBean(BusinessCalendarPlugin.class))
                        .isSameAs(own));
    }
}
