/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

public final class EngineSupport {

    private EngineSupport() {}

    /** A plugin with the connection {@code gcp} pointing at the emulator; the consumers are started by the tests. */
    public static GcpPubSubConnectorPlugin plugin() {
        EmulatorSupport.ensureStarted();
        GcpPubSubConnectorPlugin plugin = new GcpPubSubConnectorPlugin();
        plugin.setConnections(Map.of("gcp", EmulatorSupport.connectionConfig()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    public static ProcessEngineExtension engine(GcpPubSubConnectorPlugin plugin) {
        return ProcessEngineExtension.builder()
                .closeEngineAfterAllTests()
                .configurator(configuration -> {
                    List<ProcessEnginePlugin> plugins = new ArrayList<>();
                    plugins.add(new ConnectProcessEnginePlugin());
                    plugins.add(plugin);
                    configuration.setProcessEnginePlugins(plugins);
                    configuration.setBeans(new HashMap<>());
                })
                .build();
    }
}
