/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;

/** Breach jobs are persisted: an engine restarted on the same database still delivers them. Plugin lifecycle. */
class RestartAndLifecycleTest {

    final String jdbcUrl = EngineBuilder.newDatabaseUrl();
    ProcessEngine first;
    ProcessEngine second;

    @BeforeEach
    void setUp() {
        EngineFixtures.clockAt(T0);
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        if (second != null) {
            second.close();
        }
        if (first != null) {
            first.close();
        }
    }

    private static SlaDeadlinesPlugin plugin(RecordingListener listener) {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.addBreachListener(listener);
        return plugin;
    }

    @Test
    void aRestartedEngineDeliversTheBreachJobsOfTheEngineBefore() {
        RecordingListener before = new RecordingListener();
        first = EngineBuilder.build(jdbcUrl, plugin(before));
        EngineFixtures.deploy(first, "support-ticket");
        String id = EngineFixtures.start(first, "support-ticket", "T-77");
        assertThat(EngineFixtures.jobs(first, id)).hasSize(2);
        first.close();
        first = null;

        RecordingListener after = new RecordingListener();
        second = EngineBuilder.build(jdbcUrl, plugin(after));
        List<Job> jobs = EngineFixtures.jobs(second, id);
        assertThat(jobs).as("the jobs are in the database").hasSize(2);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        second.getManagementService().executeJob(jobs.get(0).getId());

        assertThat(before.breaches()).isEmpty();
        assertThat(after.breaches()).singleElement().satisfies(breach -> {
            assertThat(breach.scope()).isEqualTo(SlaScope.TASK);
            assertThat(breach.businessKey()).isEqualTo("T-77");
            assertThat(breach.taskName()).isEqualTo("Triage ticket");
        });
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(8)));
        second.getManagementService()
                .executeJob(EngineFixtures.jobs(second, id).get(0).getId());
        assertThat(after.breaches()).extracting(SlaBreach::scope).containsExactly(SlaScope.TASK, SlaScope.PROCESS);
    }

    @Test
    void aDisabledPluginIsQuietJobsThatExistCompleteWithoutAReportAndNothingFailsOrRaisesAnIncident() {
        first = EngineBuilder.build(jdbcUrl, plugin(new RecordingListener()));
        EngineFixtures.deploy(first, "support-ticket");
        String existing = EngineFixtures.start(first, "support-ticket", "T-1");
        first.close();
        first = null;

        RecordingListener listener = new RecordingListener();
        SlaDeadlinesPlugin disabled = plugin(listener);
        disabled.setEnabled(false);
        second = EngineBuilder.build(jdbcUrl, disabled);

        String fresh = EngineFixtures.start(second, "support-ticket", "T-2");
        assertThat(EngineFixtures.jobs(second, fresh))
                .as("no process SLA is scheduled, the engine's task timer exists as the model says")
                .hasSize(1);
        List<Job> jobs = EngineFixtures.jobs(second, existing);
        assertThat(jobs).hasSize(2);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(9)));
        jobs.forEach(job -> second.getManagementService().executeJob(job.getId()));
        EngineFixtures.jobs(second, fresh)
                .forEach(job -> second.getManagementService().executeJob(job.getId()));

        assertThat(listener.breaches()).isEmpty();
        assertThat(second.getRuntimeService().createIncidentQuery().count()).isZero();
        assertThat(second.getManagementService().createJobQuery().count()).isZero();
    }

    @Test
    void aSecondPreInitOfTheSamePluginInstanceFailsLoudly() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "sla-deadlines: this plugin instance already serves an engine; create one plugin per engine");
    }

    @Test
    void twoPluginInstancesInOneEngineConfigurationFailLoudly() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        new SlaDeadlinesPlugin().preInit(configuration);

        assertThatThrownBy(() -> new SlaDeadlinesPlugin().preInit(configuration))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("sla-deadlines: a job handler of type 'sla-breach' is already registered");
    }

    @Test
    void aListenerAddedAfterTheEngineConfigurationWasInitialisedIsRefused() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThatThrownBy(() -> plugin.addBreachListener(breach -> {}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("sla-deadlines: listeners must be added before the engine is built");
    }

    @Test
    void aNullListenerIsRefused() {
        assertThatThrownBy(() -> new SlaDeadlinesPlugin().addBreachListener(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("sla-deadlines: listener must not be null");
    }

    @Test
    void theEngineRefusesToStartWithAnInvalidDefaultSla() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.setDefaultSlasLines("support-ticket=4 hours");

        assertThatThrownBy(() -> EngineBuilder.build(jdbcUrl, plugin))
                .hasRootCauseInstanceOf(SlaDeadlinesException.class)
                .hasStackTraceContaining(
                        "defaultSlasLines line 1 (process 'support-ticket'): '4 hours' is not an ISO 8601 duration");
    }

    @Test
    void aMissingEqualsSignInTheDefaultSlaLinesIsRefused() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.setDefaultSlasLines("# comment\n\nsupport-ticket PT4H");

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("defaultSlasLines line 3: expected '<processDefinitionKey>=<duration>'");
    }

    @Test
    void twoDefaultsForOneKeyAreRefused() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.setDefaultSlasLines("a=PT1H");
        plugin.addDefaultSla("a", "PT2H");

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("process definition key 'a' has two default SLAs");
    }

    @Test
    void aBlankDefaultSlaKeyIsRefusedWhenItIsAdded() {
        assertThatThrownBy(() -> new SlaDeadlinesPlugin().addDefaultSla(" ", "PT1H"))
                .isInstanceOf(SlaDeadlinesException.class)
                .hasMessageContaining("the process definition key is empty");
    }
}
