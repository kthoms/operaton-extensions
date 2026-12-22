/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.metrics;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesPlugin;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.util.ClockUtil;

class MicrometerSlaBreachListenerTest {

    final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    ProcessEngine processEngine;

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        if (processEngine != null) {
            processEngine.close();
        }
    }

    private static SlaBreach breach(SlaScope scope, String sla) {
        return new SlaBreach(
                "default",
                scope,
                sla,
                "PT1H",
                "support-ticket",
                "d",
                "i",
                "T-1",
                null,
                null,
                null,
                null,
                null,
                Instant.EPOCH,
                Instant.EPOCH);
    }

    @Test
    void countsEveryBreachByEngineDefinitionScopeAndSla() {
        MicrometerSlaBreachListener listener = new MicrometerSlaBreachListener(registry);

        listener.onBreach(breach(SlaScope.TASK, "first-response"));
        listener.onBreach(breach(SlaScope.TASK, "first-response"));
        listener.onBreach(breach(SlaScope.PROCESS, "process"));

        assertThat(registry.get("operaton.sla.breaches")
                        .tag("engine", "default")
                        .tag("process_definition_key", "support-ticket")
                        .tag("scope", "TASK")
                        .tag("sla", "first-response")
                        .counter()
                        .count())
                .isEqualTo(2.0);
        assertThat(registry.get("operaton.sla.breaches")
                        .tag("scope", "PROCESS")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.getMeters()).hasSize(2);
    }

    @Test
    void theBusinessKeyIsNeverATag() {
        new MicrometerSlaBreachListener(registry).onBreach(breach(SlaScope.TASK, "first-response"));

        assertThat(registry.getMeters())
                .allSatisfy(meter -> assertThat(meter.getId().getTags())
                        .noneMatch(tag -> tag.getValue().equals("T-1")));
    }

    @Test
    void aNullRegistryIsRefused() {
        assertThatThrownBy(() -> new MicrometerSlaBreachListener(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("registry");
    }

    @Test
    void aBreachDetectedByARealEngineIsCounted() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.addBreachListener(new MicrometerSlaBreachListener(registry));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("micrometer-test");
        configuration.setJdbcUrl("jdbc:h2:mem:sla-micrometer;DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        processEngine = configuration.buildProcessEngine();
        EngineFixtures.clockAt(T0);
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-9");

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        processEngine
                .getManagementService()
                .executeJob(EngineFixtures.jobs(processEngine, id).get(0).getId());

        assertThat(registry.get("operaton.sla.breaches")
                        .tag("engine", "micrometer-test")
                        .tag("process_definition_key", "support-ticket")
                        .tag("scope", "TASK")
                        .tag("sla", "first-response")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        EngineFixtures.cleanUp(processEngine);
    }
}
