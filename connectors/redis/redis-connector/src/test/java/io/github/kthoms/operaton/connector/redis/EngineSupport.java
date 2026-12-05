/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** An embedded engine (H2) with the connect plugin and the given Redis plugin. */
public final class EngineSupport {

    private EngineSupport() {}

    public static RedisConnectorPlugin plugin() {
        RedisConnectorPlugin plugin = new RedisConnectorPlugin();
        plugin.setConnections(Map.of("main", RedisServer.config("main")));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    public static ProcessEngineExtension engine(RedisConnectorPlugin plugin) {
        return ProcessEngineExtension.builder()
                .closeEngineAfterAllTests()
                .configurator(configuration -> {
                    List<ProcessEnginePlugin> plugins = new ArrayList<>();
                    plugins.add(new ConnectProcessEnginePlugin());
                    plugins.add(plugin);
                    configuration.setProcessEnginePlugins(plugins);
                    configuration.setBeans(new java.util.HashMap<>());
                })
                .build();
    }
}
