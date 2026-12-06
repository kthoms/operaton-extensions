/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.UncheckedIOException;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.MapBusinessCalendarManager;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Configuration of the plugin without building an engine: preInit validates, postInit installs the manager. */
class BusinessCalendarPluginTest {

    private static final String OFFICE_LINES =
            "office.time-zone=Europe/Berlin\noffice.working-hours.MON-FRI=08:00-17:00";

    private static ProcessEngineConfigurationImpl configuration() {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        MapBusinessCalendarManager manager = new MapBusinessCalendarManager();
        manager.addBusinessCalendar(DurationBusinessCalendar.NAME, new DurationBusinessCalendar());
        manager.addBusinessCalendar(DueDateBusinessCalendar.NAME, new DueDateBusinessCalendar());
        manager.addBusinessCalendar(CycleBusinessCalendar.NAME, new CycleBusinessCalendar());
        configuration.setBusinessCalendarManager(manager);
        return configuration;
    }

    @Test
    void installsTheManagerWithTheConfiguredCalendars() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsLines(OFFICE_LINES);
        plugin.setDefaultCalendar("office");
        plugin.addCalendar(Calendars.night());
        ProcessEngineConfigurationImpl configuration = configuration();

        plugin.preInit(configuration);
        plugin.postInit(configuration);

        assertThat(configuration.getBusinessCalendarManager()).isInstanceOf(WorkingTimeBusinessCalendarManager.class);
        assertThat(plugin.getCalendars().names()).containsExactlyInAnyOrder("office", "night");
        assertThat(plugin.getCalendars().defaultCalendar())
                .get()
                .extracting(WorkingCalendar::name)
                .isEqualTo("office");
    }

    @Test
    void readsCalendarsFromAClasspathResource() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsResource("classpath:/calendars.properties");

        plugin.preInit(configuration());

        assertThat(plugin.getCalendars().names()).containsExactly("support");
        assertThat(plugin.getCalendars().get("support").isHoliday(java.time.LocalDate.of(2026, 3, 13)))
                .isTrue();
    }

    @Test
    void refusesToStartWithoutCalendars() {
        assertThatThrownBy(() -> new BusinessCalendarPlugin().preInit(configuration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("business-calendar: ")
                .hasMessageContaining("no business calendar is defined");
    }

    @Test
    void refusesToStartWithAnUnknownDefault() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsLines(OFFICE_LINES);
        plugin.setDefaultCalendar("suport");

        assertThatThrownBy(() -> plugin.preInit(configuration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("default calendar 'suport' is not defined");
    }

    @Test
    void refusesToStartWithAnInvalidCalendar() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsLines("office.time-zone=Europe/Berlin");

        assertThatThrownBy(() -> plugin.preInit(configuration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("calendar 'office'")
                .hasMessageContaining("working-hours");
    }

    @Test
    void refusesToStartWithAMissingResource() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsResource("classpath:/nope.properties");

        assertThatThrownBy(() -> plugin.preInit(configuration()))
                .isInstanceOfAny(IllegalArgumentException.class, UncheckedIOException.class)
                .hasMessageContaining("nope.properties");
    }

    @Test
    void refusesACalendarDefinedTwice() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsLines(OFFICE_LINES);
        plugin.addCalendar(Calendars.office());

        assertThatThrownBy(() -> plugin.preInit(configuration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'office' is defined twice");

        BusinessCalendarPlugin overlapping = new BusinessCalendarPlugin();
        overlapping.setCalendarsLines("support.time-zone=UTC\nsupport.working-hours.MON=08:00-17:00");
        overlapping.setCalendarsResource("classpath:/calendars.properties");
        assertThatThrownBy(() -> overlapping.preInit(configuration()))
                .hasMessageContaining("'support' is defined in both");
    }

    @Test
    void theCalendarsAreNotAvailableBeforePreInit() {
        assertThatThrownBy(() -> new BusinessCalendarPlugin().getCalendars())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not been applied");
    }

    @Test
    void refusesToWrapTwice() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsLines(OFFICE_LINES);
        ProcessEngineConfigurationImpl configuration = configuration();
        plugin.preInit(configuration);
        plugin.postInit(configuration);

        assertThatThrownBy(() -> plugin.postInit(configuration))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("registered twice");
    }

    @Test
    void refusesAnEngineWithoutABusinessCalendarManager() {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setCalendarsLines(OFFICE_LINES);
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        plugin.preInit(configuration);

        assertThatThrownBy(() -> plugin.postInit(configuration))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no business calendar manager");
    }
}
