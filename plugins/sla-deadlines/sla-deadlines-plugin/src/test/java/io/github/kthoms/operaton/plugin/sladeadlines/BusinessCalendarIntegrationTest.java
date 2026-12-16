/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Date;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.MapBusinessCalendarManager;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.task.Task;

/**
 * The deadline is resolved through the engine's business calendar manager, as a business calendar plugin installs one.
 * The test calendar stands in for it: a duration with the selector {@code @late:} ends 30 minutes later.
 */
class BusinessCalendarIntegrationTest {

    /** Resolves {@code @late:PT1H} as the duration plus 30 minutes, everything else as the engine does. */
    static final class LateCalendar implements BusinessCalendar {

        private final BusinessCalendar engine = new DurationBusinessCalendar();

        @Override
        public Date resolveDuedate(String description) {
            if (description.startsWith("@late:")) {
                return new Date(engine.resolveDuedate(description.substring("@late:".length()))
                                .getTime()
                        + Duration.ofMinutes(30).toMillis());
            }
            return engine.resolveDuedate(description);
        }

        @Override
        public Date resolveDuedate(String description, Date startDate) {
            return engine.resolveDuedate(description, startDate);
        }

        @Override
        public Date resolveDuedate(String description, Task task) {
            return engine.resolveDuedate(description, task);
        }
    }

    ProcessEngine processEngine;

    @BeforeEach
    void setUp() {
        EngineFixtures.clockAt(T0);
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        if (processEngine != null) {
            processEngine.close();
        }
    }

    private ProcessEngine engineWithCalendar(SlaDeadlinesPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration =
                EngineBuilder.configuration(EngineBuilder.newDatabaseUrl(), plugin);
        MapBusinessCalendarManager manager = new MapBusinessCalendarManager();
        manager.addBusinessCalendar(DurationBusinessCalendar.NAME, new LateCalendar());
        manager.addBusinessCalendar(DueDateBusinessCalendar.NAME, new DueDateBusinessCalendar());
        manager.addBusinessCalendar(CycleBusinessCalendar.NAME, new CycleBusinessCalendar());
        configuration.setBusinessCalendarManager(manager);
        processEngine = configuration.buildProcessEngine();
        return processEngine;
    }

    @Test
    void aCalendarSelectorOfTheModelIsResolvedByTheEnginesCalendarManager() {
        ProcessEngine engine = engineWithCalendar(new SlaDeadlinesPlugin());
        EngineFixtures.deploy(engine, "business-calendar-sla");

        String id = EngineFixtures.start(engine, "business-calendar-sla", "C-1");

        assertThat(EngineFixtures.jobs(engine, id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofMinutes(90)));
    }

    @Test
    void aDefaultSlaMayCarryACalendarSelectorToo() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.setDefaultSlasLines("plain-process=@late:PT2H");
        ProcessEngine engine = engineWithCalendar(plugin);
        EngineFixtures.deploy(engine, "plain-process");

        String id = EngineFixtures.start(engine, "plain-process", "C-2");

        assertThat(EngineFixtures.jobs(engine, id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofMinutes(150)));
    }
}
