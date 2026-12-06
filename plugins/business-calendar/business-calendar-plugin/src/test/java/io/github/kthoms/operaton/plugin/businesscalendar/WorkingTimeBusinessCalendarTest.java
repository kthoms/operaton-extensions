/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.at;
import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.local;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Date;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendarManager;
import org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.MapBusinessCalendarManager;
import org.operaton.bpm.engine.impl.persistence.entity.TaskEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/** The engine-facing calendar and manager, without an engine: the clock is fixed to Friday 2026-03-06 16:00 Berlin. */
class WorkingTimeBusinessCalendarTest {

    private final CycleBusinessCalendar cycle = new CycleBusinessCalendar();
    private final MapBusinessCalendarManager engineManager = new MapBusinessCalendarManager();

    @BeforeEach
    void setUp() {
        engineManager.addBusinessCalendar(DurationBusinessCalendar.NAME, new DurationBusinessCalendar());
        engineManager.addBusinessCalendar(DueDateBusinessCalendar.NAME, new DueDateBusinessCalendar());
        engineManager.addBusinessCalendar(CycleBusinessCalendar.NAME, cycle);
        ClockUtil.setCurrentTime(Date.from(at("2026-03-06T16:00")));
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
    }

    private BusinessCalendarManager manager(String defaultCalendar) {
        WorkingCalendars calendars = WorkingCalendars.builder()
                .add(Calendars.office())
                .add(Calendars.night())
                .defaultCalendar(defaultCalendar)
                .build();
        return new WorkingTimeBusinessCalendarManager(engineManager, calendars);
    }

    private static String durationTimer(BusinessCalendarManager manager, String description) {
        return local(manager.getBusinessCalendar(DurationBusinessCalendar.NAME)
                .resolveDuedate(description)
                .toInstant());
    }

    @Test
    void withoutDefaultADurationBehavesAsInTheEngineUntilACalendarIsSelected() {
        BusinessCalendarManager manager = manager(null);

        assertThat(durationTimer(manager, "PT8H")).isEqualTo("2026-03-07T00:00");
        assertThat(durationTimer(manager, "@office:PT8H")).isEqualTo("2026-03-09T16:00");
    }

    @Test
    void theDefaultCalendarAppliesToDurationsWithoutSelector() {
        BusinessCalendarManager manager = manager("office");

        assertThat(durationTimer(manager, "PT8H")).isEqualTo("2026-03-09T16:00");
        assertThat(durationTimer(manager, "@night:PT1H")).isEqualTo("2026-03-07T02:00");
        assertThat(durationTimer(manager, " @office : PT1H ")).isEqualTo("2026-03-06T17:00");
    }

    @Test
    void noneSelectsWallClockTimeEvenWithADefault() {
        assertThat(durationTimer(manager("office"), "@none:PT8H")).isEqualTo("2026-03-07T00:00");
    }

    @Test
    void theDueDateTypeResolvesDurationsAndLeavesAbsoluteDatesAlone() {
        BusinessCalendarManager manager = manager("office");
        BusinessCalendar dueDate = manager.getBusinessCalendar(DueDateBusinessCalendar.NAME);

        assertThat(local(dueDate.resolveDuedate("P1D").toInstant())).isEqualTo("2026-03-09T16:00");
        assertThat(local(dueDate.resolveDuedate("2026-03-07T10:00:00+01:00").toInstant()))
                .as("an absolute date is not moved into working time")
                .isEqualTo("2026-03-07T10:00");
        assertThat(local(dueDate.resolveDuedate("@office:2026-03-07T10:00:00+01:00")
                        .toInstant()))
                .isEqualTo("2026-03-07T10:00");
    }

    @Test
    void theStartDateAndTheTaskVariantsAreResolved() {
        BusinessCalendar dueDate = manager("office").getBusinessCalendar(DueDateBusinessCalendar.NAME);

        assertThat(local(dueDate.resolveDuedate("PT1H", Date.from(at("2026-03-02T09:00")))
                        .toInstant()))
                .isEqualTo("2026-03-02T10:00");
        assertThat(local(dueDate.resolveDuedate("PT1H", new TaskEntity()).toInstant()))
                .as("the engine's calendars ignore the task and start at the current time")
                .isEqualTo("2026-03-06T17:00");
    }

    @Test
    void theCycleCalendarStaysTheEnginesBehaviourAndRemainsACycleCalendarForTheEnginesCast() {
        BusinessCalendar guarded = manager("office").getBusinessCalendar(CycleBusinessCalendar.NAME);

        assertThat(guarded).isInstanceOf(CycleBusinessCalendar.class);
        assertThat(guarded.resolveDuedate("R2/PT1H", Date.from(at("2026-03-06T16:00"))))
                .isEqualTo(cycle.resolveDuedate("R2/PT1H", Date.from(at("2026-03-06T16:00"))));
        assertThatThrownBy(() -> ((CycleBusinessCalendar) guarded).resolveDuedate("@office:R2/PT1H", null, 0L))
                .isInstanceOf(BusinessCalendarException.class)
                .hasMessageContaining("'@office:R2/PT1H'")
                .hasMessageContaining("wall-clock");
    }

    @Test
    void aHostWithoutACycleCalendarStaysWithoutOne() {
        MapBusinessCalendarManager host = new MapBusinessCalendarManager();
        host.addBusinessCalendar(DurationBusinessCalendar.NAME, new DurationBusinessCalendar());
        host.addBusinessCalendar(DueDateBusinessCalendar.NAME, new DueDateBusinessCalendar());

        BusinessCalendarManager manager = new WorkingTimeBusinessCalendarManager(
                host, WorkingCalendars.builder().add(Calendars.office()).build());

        assertThat(manager.getBusinessCalendar(CycleBusinessCalendar.NAME)).isNull();
        assertThat(manager.getBusinessCalendar(DurationBusinessCalendar.NAME)).isNotNull();
    }

    @Test
    void aCustomCycleCalendarOfTheHostIsKept() {
        CycleBusinessCalendar custom = new CycleBusinessCalendar() {};
        engineManager.addBusinessCalendar(CycleBusinessCalendar.NAME, custom);

        assertThat(manager("office").getBusinessCalendar(CycleBusinessCalendar.NAME))
                .isSameAs(custom);
    }

    @Test
    void unknownReferencesAreAnsweredByTheEnginesManager() {
        BusinessCalendar custom = new DurationBusinessCalendar();
        engineManager.addBusinessCalendar("custom", custom);

        assertThat(manager("office").getBusinessCalendar("custom")).isSameAs(custom);
        assertThat(manager("office").getBusinessCalendar("other")).isNull();
    }

    @Test
    void failsLoudlyOnAnUnknownCalendar() {
        assertThatThrownBy(() -> durationTimer(manager("office"), "@suport:PT1H"))
                .isInstanceOf(BusinessCalendarException.class)
                .hasMessageContaining("'@suport:PT1H'")
                .hasMessageContaining("unknown business calendar 'suport'")
                .hasMessageContaining("office")
                .hasMessageContaining("night");
    }

    @Test
    void failsLoudlyOnAMalformedSelector() {
        for (String description : new String[] {"@office", "@:PT1H", "@office:", "@office:  "}) {
            assertThatThrownBy(() -> durationTimer(manager("office"), description))
                    .as(description)
                    .isInstanceOf(BusinessCalendarException.class)
                    .hasMessageContaining("'" + description + "'");
        }
    }

    @Test
    void failsLoudlyOnAnInvalidDurationNamingCalendarAndInput() {
        assertThatThrownBy(() -> durationTimer(manager(null), "@office:PT-1H"))
                .isInstanceOf(BusinessCalendarException.class)
                .hasMessageContaining("'@office:PT-1H'")
                .hasMessageContaining("business calendar 'office'")
                .hasMessageContaining("'PT-1H' is not a supported ISO 8601 duration");
    }

    @Test
    void everythingThatIsNotAnAbsoluteDateIsADurationForTheCalendarAndFailsIfItIsNotOne() {
        for (String description : new String[] {"-PT1H", "pt1h", "tomorrow", "1H", "@office:-PT1H", "@office:pt1h"}) {
            assertThatThrownBy(() -> durationTimer(manager("office"), description))
                    .as(description)
                    .isInstanceOf(BusinessCalendarException.class)
                    .hasMessageContaining("'" + description + "'");
            assertThatThrownBy(() -> manager(null)
                            .getBusinessCalendar(DueDateBusinessCalendar.NAME)
                            .resolveDuedate("@office:" + description.replace("@office:", "")))
                    .as(description)
                    .isInstanceOf(BusinessCalendarException.class);
        }
    }

    @Test
    void withoutACalendarTheEngineHandlesTheTextItself() {
        assertThatThrownBy(() -> durationTimer(manager(null), "tomorrow"))
                .isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .isNotInstanceOf(BusinessCalendarException.class);
        assertThatThrownBy(() -> durationTimer(manager("office"), "@none:tomorrow"))
                .isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .isNotInstanceOf(BusinessCalendarException.class);
    }

    @Test
    void theManagerNeedsTheEnginesDurationAndDueDateCalendars() {
        assertThatThrownBy(() -> new WorkingTimeBusinessCalendarManager(
                        new MapBusinessCalendarManager(),
                        WorkingCalendars.builder().add(Calendars.office()).build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no '");
    }

    @Test
    void theRegistryValidates() {
        assertThatThrownBy(() -> WorkingCalendars.builder().build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no business calendar");
        assertThatThrownBy(() -> WorkingCalendars.builder()
                        .add(Calendars.office())
                        .defaultCalendar("nope")
                        .build())
                .hasMessageContaining("default calendar 'nope'");
        assertThatThrownBy(
                        () -> WorkingCalendars.builder().add(Calendars.office()).add(Calendars.office()))
                .hasMessageContaining("defined twice");
        assertThatThrownBy(() -> WorkingCalendars.builder()
                        .add(WorkingCalendar.builder("none")
                                .timeZone(Calendars.BERLIN)
                                .workingHours(java.time.DayOfWeek.MONDAY, TimeRange.parse("08:00-17:00"))
                                .build()))
                .hasMessageContaining("reserved");
    }
}
