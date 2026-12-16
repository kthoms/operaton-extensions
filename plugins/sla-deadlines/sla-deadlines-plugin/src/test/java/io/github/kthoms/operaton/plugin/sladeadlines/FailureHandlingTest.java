/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.sladeadlines.metrics.MicrometerSlaBreachListener;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** A failing listener fails the breach job visibly: the engine retries it and finally raises an incident. */
class FailureHandlingTest {

    static final RecordingListener AFTER_THE_FAILING_ONE = new RecordingListener();
    static final SimpleMeterRegistry REGISTRY = new SimpleMeterRegistry();
    static final SlaDeadlinesPlugin PLUGIN = new SlaDeadlinesPlugin();

    static {
        PLUGIN.addBreachListener(breach -> {
            throw new IllegalStateException("pager is down");
        });
        PLUGIN.addBreachListener(AFTER_THE_FAILING_ONE);
        PLUGIN.addBreachListener(new MicrometerSlaBreachListener(REGISTRY));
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
        EngineFixtures.clockAt(T0);
        AFTER_THE_FAILING_ONE.clear();
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        EngineFixtures.cleanUp(processEngine);
    }

    @Test
    void aFailingListenerFailsTheJobWithContextAndEveryOtherListenerStillRuns() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1");
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        Job job = EngineFixtures.jobs(processEngine, id).get(0);

        assertThatThrownBy(() -> processEngine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("a breach listener failed for SLA 'first-response' of process instance " + id)
                .hasStackTraceContaining("pager is down");

        assertThat(AFTER_THE_FAILING_ONE.breaches())
                .as("the listener after the failing one ran")
                .hasSize(1);
        Job failed = processEngine
                .getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed).as("the job is kept for the retry").isNotNull();
        assertThat(failed.getRetries()).isEqualTo(2);
        assertThat(failed.getExceptionMessage()).contains("a breach listener failed for SLA 'first-response'");
    }

    @Test
    void whenTheRetriesAreUsedUpAnIncidentIsRaised() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-2");
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        Job job = EngineFixtures.jobs(processEngine, id).get(0);

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> processEngine.getManagementService().executeJob(job.getId()))
                    .hasStackTraceContaining("pager is down");
        }

        Incident incident = processEngine
                .getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(id)
                .singleResult();
        assertThat(incident.getIncidentType()).isEqualTo("failedJob");
        assertThat(incident.getIncidentMessage()).contains("a breach listener failed for SLA 'first-response'");
        assertThat(incident.getConfiguration()).isEqualTo(job.getId());
        assertThat(AFTER_THE_FAILING_ONE.breaches())
                .as("a listener that succeeded is not called again by a retry")
                .hasSize(1);
        assertThat(REGISTRY.get("operaton.sla.breaches")
                        .tag("sla", "first-response")
                        .counter()
                        .count())
                .as("the breach is counted once although the job ran three times")
                .isEqualTo(1.0);
    }
}
