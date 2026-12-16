/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;

/**
 * At history level full the job of a process SLA leaves no row in the historic job log, whichever way it ends: the
 * engine gives those rows no process instance id and no removal time, so history cleanup would never remove them.
 */
class JobLogCleanupTest {

    final AtomicInteger failures = new AtomicInteger();
    ProcessEngine engine;

    @BeforeEach
    void setUp() {
        EngineFixtures.clockAt(T0);
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.addDefaultSla("plain-process", "PT1H");
        plugin.addBreachListener(breach -> {
            if (failures.getAndDecrement() > 0) {
                throw new IllegalStateException("pager is down");
            }
        });
        engine = EngineBuilder.build(EngineBuilder.newDatabaseUrl(), plugin);
        EngineFixtures.deploy(engine, "plain-process");
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        engine.close();
    }

    private long logRows(String jobId) {
        return engine.getHistoryService()
                .createHistoricJobLogQuery()
                .jobId(jobId)
                .count();
    }

    private Job startAndGetJob(String businessKey) {
        String id = EngineFixtures.start(engine, "plain-process", businessKey);
        Job job = EngineFixtures.jobs(engine, id).get(0);
        assertThat(logRows(job.getId())).as("the engine wrote the creation row").isEqualTo(1);
        return job;
    }

    @Test
    void afterTheSlaJobFiredNoRowIsLeft() {
        Job job = startAndGetJob("L-1");
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));

        engine.getManagementService().executeJob(job.getId());

        assertThat(engine.getManagementService().createJobQuery().count()).isZero();
        assertThat(logRows(job.getId())).isZero();
    }

    @Test
    void afterTheInstanceEndedBeforeTheSlaNoRowIsLeft() {
        Job job = startAndGetJob("L-2");

        engine.getTaskService()
                .complete(
                        engine.getTaskService().createTaskQuery().singleResult().getId());

        assertThat(engine.getManagementService().createJobQuery().count()).isZero();
        assertThat(logRows(job.getId())).isZero();
    }

    @Test
    void afterTheJobOfAnEndedInstanceWasDroppedNoRowIsLeft() {
        Job job = startAndGetJob("L-3");
        engine.getRuntimeService()
                .createProcessInstanceModification(
                        job.getProcessInstanceId() == null
                                ? engine.getRuntimeService()
                                        .createProcessInstanceQuery()
                                        .singleResult()
                                        .getId()
                                : job.getProcessInstanceId())
                .cancelAllForActivity("work")
                .execute();
        assertThat(engine.getManagementService().createJobQuery().count())
                .as("the orphan is left")
                .isEqualTo(1);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));

        engine.getManagementService().executeJob(job.getId());

        assertThat(logRows(job.getId())).isZero();
    }

    @Test
    void afterAFailingListenerWasRetriedSuccessfullyNoRowIsLeft() {
        Job job = startAndGetJob("L-4");
        failures.set(1);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("pager is down");
        assertThat(logRows(job.getId()))
                .as("creation and failure rows while the job is open")
                .isGreaterThan(1);

        engine.getManagementService().executeJob(job.getId());

        assertThat(logRows(job.getId())).isZero();
    }

    @Test
    void anIncidentKeepsTheFailureRowsUntilTheJobIsDeleted() {
        Job job = startAndGetJob("L-5");
        failures.set(100);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                    .hasStackTraceContaining("pager is down");
        }
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isEqualTo(1);
        assertThat(logRows(job.getId()))
                .as("the rows document the failure while the incident is open")
                .isGreaterThan(1);

        assertThat(engine.getHistoryService().createHistoricIncidentQuery().count())
                .isEqualTo(1);

        engine.getManagementService().deleteJob(job.getId());

        assertThat(logRows(job.getId())).isZero();
        assertThat(engine.getHistoryService().createHistoricIncidentQuery().count())
                .as("no historic incident is left that points at a deleted stack trace")
                .isZero();
    }

    @Test
    void anInstanceThatEndsWithAnOpenIncidentTakesTheJobLogAndTheHistoricIncidentAlong() {
        Job job = startAndGetJob("L-6");
        failures.set(100);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                    .hasStackTraceContaining("pager is down");
        }
        assertThat(engine.getHistoryService().createHistoricIncidentQuery().count())
                .isEqualTo(1);

        engine.getTaskService()
                .complete(
                        engine.getTaskService().createTaskQuery().singleResult().getId());

        assertThat(logRows(job.getId())).isZero();
        assertThat(engine.getHistoryService().createHistoricIncidentQuery().count())
                .isZero();
    }
}
