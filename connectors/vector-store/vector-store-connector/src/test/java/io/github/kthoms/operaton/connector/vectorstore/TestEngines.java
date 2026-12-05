/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** Embedded engines (in-memory H2) with Connect, Spin and the Vector Store plugin. */
final class TestEngines {

    private TestEngines() {}

    /** A plugin with the model {@code fake} at the server and the in-memory store {@code default}. */
    static VectorStorePlugin plugin(FakeEmbeddingsServer server) {
        VectorStorePlugin plugin = new VectorStorePlugin();
        plugin.addEmbeddingModel("fake", Support.model(server));
        plugin.addStore("default", Support.inMemory("fake"));
        return plugin;
    }

    static ProcessEngine build(String name, VectorStorePlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setDefaultSerializationFormat("application/json");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        plugins.add(new SpinProcessEnginePlugin());
        if (plugin != null) {
            plugins.add(plugin);
        }
        configuration.setProcessEnginePlugins(plugins);
        return configuration.buildProcessEngine();
    }
}
