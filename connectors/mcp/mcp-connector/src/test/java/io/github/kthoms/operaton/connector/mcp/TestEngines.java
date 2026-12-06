/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** Embedded engines (in-memory H2, full history) with Connect and the MCP plugin. */
final class TestEngines {

    private TestEngines() {}

    static ProcessEngine build(String name, McpPlugin plugin) {
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (plugin != null) {
            plugins.add(plugin);
        }
        return build(name, plugins);
    }

    static ProcessEngine build(String name, List<ProcessEnginePlugin> plugins) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(plugins);
        return configuration.buildProcessEngine();
    }
}
