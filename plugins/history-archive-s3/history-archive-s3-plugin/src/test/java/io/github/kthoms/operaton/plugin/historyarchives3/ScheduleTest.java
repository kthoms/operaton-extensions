/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.historyarchives3.internal.Sweeper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.variable.Variables;

/** The scheduled sweep: one self-rescheduling timer job per engine, whatever the number of nodes. */
class ScheduleTest {

    private final List<TestEngine> engines = new ArrayList<>();

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        engines.forEach(TestEngine::close);
    }

    private HistoryArchiveS3Plugin plugin(String interval) {
        HistoryArchiveS3Plugin plugin = TestEngine.offlinePlugin();
        plugin.setSweepInterval(interval);
        plugin.setSweepMinAge("PT0S");
        return plugin;
    }

    private TestEngine start(String interval) {
        TestEngine engine = TestEngine.start(plugin(interval));
        engines.add(engine);
        return engine;
    }

    /** A second node: another engine on the same database with its own plugin instance. */
    private TestEngine secondNode(TestEngine first, String interval) {
        String jdbcUrl = ((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                        first.engine.getProcessEngineConfiguration())
                .getJdbcUrl();
        TestEngine engine = TestEngine.start(plugin(interval), configuration -> configuration.setJdbcUrl(jdbcUrl));
        engines.add(engine);
        return engine;
    }

    private long batches(TestEngine engine) {
        return engine.engine
                .getManagementService()
                .createBatchQuery()
                .type("history-archive-s3")
                .count();
    }

    @Test
    void noTimerWithoutAnInterval() {
        TestEngine engine = start(null);

        assertThat(engine.sweepTimers()).isEmpty();
    }

    @Test
    void anIntervalSchedulesExactlyOneTimer() {
        TestEngine engine = start("PT1H");

        assertThat(engine.sweepTimers()).singleElement().satisfies(timer -> {
            assertThat(timer.getDuedate()).isCloseTo(new Date(System.currentTimeMillis() + 3_600_000L), 60_000L);
            assertThat(timer.getRetries()).isEqualTo(3);
        });
    }

    @Test
    void aRunCreatesTheBatchAndTheNextTimer() {
        TestEngine engine = start("PT1H");
        String id = engine.finishedInstance(Variables.createVariables());
        Job timer = engine.sweepTimers().get(0);
        ClockUtil.setCurrentTime(Date.from(Instant.now().plus(Duration.ofHours(2))));

        engine.engine.getManagementService().executeJob(timer.getId());

        assertThat(batches(engine)).isEqualTo(1);
        assertThat(engine.sweepTimers()).singleElement().satisfies(next -> {
            assertThat(next.getId()).isNotEqualTo(timer.getId());
            assertThat(next.getDuedate())
                    .isCloseTo(new Date(ClockUtil.getCurrentTime().getTime() + 3_600_000L), 60_000L);
        });
        assertThat(engine.engine
                        .getManagementService()
                        .createBatchQuery()
                        .type("history-archive-s3")
                        .singleResult())
                .satisfies(batch -> assertThat(engine.idsOf(batch)).containsExactly(id));
    }

    @Test
    void aFailingRunRollsBackTheNextTimerAndKeepsItsOwnForTheRetry() {
        TestEngine engine = start("PT1H");
        engine.engine.getManagementService().setProperty(Sweeper.CURSOR_PROPERTY, "garbage");
        Job timer = engine.sweepTimers().get(0);

        assertThatThrownBy(() -> engine.engine.getManagementService().executeJob(timer.getId()))
                .hasStackTraceContaining(Sweeper.CURSOR_PROPERTY);

        assertThat(engine.sweepTimers()).singleElement().satisfies(kept -> {
            assertThat(kept.getId()).isEqualTo(timer.getId());
            assertThat(kept.getRetries()).as("the engine counts the failure").isEqualTo(2);
        });
    }

    @Test
    void aSecondNodeFindsTheTimerAndSchedulesNone() {
        TestEngine first = start("PT1H");
        TestEngine second = secondNode(first, "PT1H");

        assertThat(second.sweepTimers()).hasSize(1);
    }

    @Test
    void nodesThatStartAtTheSameTimeSchedulePreciselyOneTimer() throws Exception {
        TestEngine engine = start("PT1H");
        engine.engine
                .getManagementService()
                .deleteJob(engine.sweepTimers().get(0).getId());
        assertThat(engine.sweepTimers()).isEmpty();

        int nodes = 8;
        ExecutorService pool = Executors.newFixedThreadPool(nodes);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> starts = new ArrayList<>();
            for (int i = 0; i < nodes; i++) {
                starts.add(pool.submit(() -> {
                    go.await();
                    engine.plugin.postProcessEngineBuild(engine.engine);
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> start : starts) {
                start.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(engine.sweepTimers()).hasSize(1);
    }

    @Test
    void aNodeWithoutAnIntervalKeepsTheChainAliveWithTheIntervalTheTimerCarries() {
        TestEngine first = start("PT1H");
        String id = first.finishedInstance(Variables.createVariables());
        Job timer = first.sweepTimers().get(0);
        TestEngine withoutSchedule = secondNode(first, null);
        ClockUtil.setCurrentTime(Date.from(Instant.now().plus(Duration.ofHours(2))));

        withoutSchedule.engine.getManagementService().executeJob(timer.getId());

        assertThat(withoutSchedule.sweepTimers())
                .as("the chain goes on")
                .singleElement()
                .satisfies(next -> {
                    assertThat(next.getId()).isNotEqualTo(timer.getId());
                    assertThat(next.getDuedate())
                            .isCloseTo(new Date(ClockUtil.getCurrentTime().getTime() + 3_600_000L), 60_000L);
                    assertThat(((JobEntity) next).getJobHandlerConfigurationRaw())
                            .isEqualTo("PT1H");
                });
        assertThat(withoutSchedule
                        .engine
                        .getManagementService()
                        .createBatchQuery()
                        .type("history-archive-s3")
                        .singleResult())
                .as("and it swept")
                .satisfies(batch -> assertThat(withoutSchedule.idsOf(batch)).containsExactly(id));
    }

    @Test
    void theTimerCarriesTheIntervalOfItsSchedule() {
        TestEngine engine = start("PT20M");

        assertThat(engine.sweepTimers())
                .singleElement()
                .satisfies(timer -> assertThat(((JobEntity) timer).getJobHandlerConfigurationRaw())
                        .isEqualTo("PT20M"));
    }
}
