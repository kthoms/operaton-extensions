/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** Embedded engines (in-memory H2, full history) with Connect and the A2A plugin. */
final class TestEngines {

    private TestEngines() {}

    static ProcessEngine build(String name, A2aPlugin plugin) {
        return build(name, plugin, List.of());
    }

    static ProcessEngine build(String name, A2aPlugin plugin, List<ProcessEnginePlugin> more) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        plugins.add(plugin);
        plugins.addAll(more);
        configuration.setProcessEnginePlugins(plugins);
        return configuration.buildProcessEngine();
    }
}
