/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.local;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Without a default calendar, installing the plugin changes nothing until a model selects a calendar. */
class EngineWithoutDefaultCalendarTest {

    static final BusinessCalendarPlugin PLUGIN = new BusinessCalendarPlugin();

    static {
        PLUGIN.addCalendar(Calendars.office());
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(PLUGIN))
            .closeEngineAfterAllTests()
            .build();

    ProcessEngine processEngine;

    @BeforeEach
    void setUp() {
        processEngine = engine.getProcessEngine();
        EngineFixtures.clockAt("2026-03-06T16:00");
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        EngineFixtures.cleanUp(processEngine);
    }

    @Test
    void durationsWithoutSelectorAreWallClock() {
        EngineFixtures.deploy(processEngine, "plain", EngineFixtures.userTask("plain", "PT8H", "P1D"));

        Task task = processEngine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(processEngine
                        .getRuntimeService()
                        .startProcessInstanceByKey("plain")
                        .getId())
                .singleResult();

        assertThat(local(task.getDueDate().toInstant())).isEqualTo("2026-03-07T00:00");
        assertThat(local(task.getFollowUpDate().toInstant())).isEqualTo("2026-03-07T16:00");
    }

    @Test
    void aSelectorStillWorks() {
        EngineFixtures.deploy(processEngine, "selected", EngineFixtures.intermediateTimer("selected", "@office:PT8H"));

        Job timer = EngineFixtures.job(
                processEngine,
                processEngine
                        .getRuntimeService()
                        .startProcessInstanceByKey("selected")
                        .getId());

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-09T16:00");
    }

    @Test
    void anEngineWithoutThePluginHasNoCalendarsToAsk() {
        ProcessEngine plain =
                org.operaton.bpm.engine.ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setJdbcUrl("jdbc:h2:mem:plain-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000")
                        .setJobExecutorActivate(false)
                        .setProcessEngineName("plain-" + System.nanoTime())
                        .buildProcessEngine();
        try {
            assertThatThrownBy(() -> WorkingCalendars.of(plain))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("register the " + BusinessCalendarPlugin.class.getName());
        } finally {
            plain.close();
        }
    }
}
