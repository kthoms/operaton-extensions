/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** Engines for the tests: an embedded H2 engine with the Connect plugin and the connector's plugin. */
public final class EngineSupport {

    private EngineSupport() {}

    /** A plugin with the connection {@code azure} pointing at the emulator; the consumers are started by the tests. */
    public static AzureEventHubsConnectorPlugin plugin() {
        EmulatorSupport.ensureStarted();
        AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
        plugin.setConnections(Map.of("azure", EmulatorSupport.connectionConfig()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    public static ProcessEngineExtension engine(AzureEventHubsConnectorPlugin plugin) {
        return engine(plugin, false);
    }

    /** An engine with the Connect plugin and, if {@code spin}, Spin's JSON serializer (long texts become JSON values). */
    public static ProcessEngineExtension engine(AzureEventHubsConnectorPlugin plugin, boolean spin) {
        return ProcessEngineExtension.builder()
                .closeEngineAfterAllTests()
                .configurator(configuration -> {
                    List<ProcessEnginePlugin> plugins = new ArrayList<>();
                    plugins.add(new ConnectProcessEnginePlugin());
                    if (spin) {
                        plugins.add(new SpinProcessEnginePlugin());
                    }
                    plugins.add(plugin);
                    configuration.setProcessEnginePlugins(plugins);
                    configuration.setBeans(new HashMap<>());
                })
                .build();
    }
}
