/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/** The real job executor acquires, locks and runs the breach job; the clock is moved, nothing waits for wall time. */
class JobExecutorDeliveryTest {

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

    @Test
    void theJobExecutorDeliversADueBreachJobAndTheJobIsGone() {
        RecordingListener listener = new RecordingListener();
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.addBreachListener(listener);
        StandaloneInMemProcessEngineConfiguration configuration =
                EngineBuilder.configuration(EngineBuilder.newDatabaseUrl(), plugin);
        DefaultJobExecutor jobExecutor = new DefaultJobExecutor();
        jobExecutor.setWaitTimeInMillis(50);
        jobExecutor.setMaxWait(200);
        configuration.setJobExecutor(jobExecutor);
        configuration.setJobExecutorActivate(true);
        processEngine = configuration.buildProcessEngine();
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-5");

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)).plusSeconds(1));

        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(listener.breaches())
                        .singleElement()
                        .satisfies(breach -> {
                            assertThat(breach.slaName()).isEqualTo("first-response");
                            assertThat(breach.businessKey()).isEqualTo("T-5");
                        }));
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(EngineFixtures.jobs(processEngine, id))
                        .extracting(job -> job.getDuedate().toInstant())
                        .containsExactly(T0.plus(Duration.ofHours(8))));
    }
}
