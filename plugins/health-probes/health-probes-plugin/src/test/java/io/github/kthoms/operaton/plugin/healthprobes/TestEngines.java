/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Builds real embedded engines (H2) with a {@link HealthProbesPlugin}, each with its own database. */
final class TestEngines {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    private TestEngines() {}

    /** A plugin whose database checks are not cached, so a test sees every change at once. */
    static HealthProbesPlugin plugin() {
        HealthProbesPlugin plugin = new HealthProbesPlugin();
        plugin.setCacheTtlMillis(0);
        return plugin;
    }

    static ProcessEngine build(
            HealthProbesPlugin plugin,
            boolean jobExecutorActivate,
            Consumer<StandaloneInMemProcessEngineConfiguration> more) {
        int n = COUNTER.incrementAndGet();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("health-probes-test-" + n);
        configuration.setJdbcUrl("jdbc:h2:mem:health-probes-test-" + n + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_CREATE_DROP);
        configuration.setJobExecutorActivate(jobExecutorActivate);
        configuration.getProcessEnginePlugins().add(plugin);
        more.accept(configuration);
        return configuration.buildProcessEngine();
    }

    static ProcessEngine build(HealthProbesPlugin plugin, boolean jobExecutorActivate) {
        return build(plugin, jobExecutorActivate, configuration -> {});
    }

    static ProcessEngine build(HealthProbesPlugin plugin, DataSource dataSource) {
        return build(plugin, false, configuration -> configuration.setDataSource(dataSource));
    }
}
