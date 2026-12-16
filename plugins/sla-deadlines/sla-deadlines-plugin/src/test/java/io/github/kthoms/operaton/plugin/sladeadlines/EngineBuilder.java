/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import java.util.UUID;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Builds engines on a named in-memory H2 database that outlives the engine, to restart an engine on the same data. */
final class EngineBuilder {

    private EngineBuilder() {}

    static String newDatabaseUrl() {
        return "jdbc:h2:mem:sla-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    }

    static StandaloneInMemProcessEngineConfiguration configuration(String jdbcUrl, SlaDeadlinesPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("sla-" + UUID.randomUUID());
        configuration.setJdbcUrl(jdbcUrl);
        configuration.setJdbcDriver("org.h2.Driver");
        configuration.setJdbcUsername("sa");
        configuration.setJdbcPassword("");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration;
    }

    static StandaloneInMemProcessEngineConfiguration configuration(
            String jdbcUrl, SlaDeadlinesPlugin plugin, String history) {
        StandaloneInMemProcessEngineConfiguration configuration = configuration(jdbcUrl, plugin);
        configuration.setHistory(history);
        return configuration;
    }

    static ProcessEngine build(String jdbcUrl, SlaDeadlinesPlugin plugin) {
        return configuration(jdbcUrl, plugin).buildProcessEngine();
    }
}
