/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** An embedded engine (H2) with the connect plugin, Spin JSON and the given Pulsar plugin. */
public final class EngineSupport {

    private EngineSupport() {}

    public static PulsarConnectorPlugin plugin(String serviceUrl) {
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();
        plugin.setServiceUrl(serviceUrl);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    public static ProcessEngineExtension engine(PulsarConnectorPlugin plugin) {
        return ProcessEngineExtension.builder()
                .closeEngineAfterAllTests()
                .configurator(configuration -> {
                    List<ProcessEnginePlugin> plugins = new ArrayList<>();
                    plugins.add(new ConnectProcessEnginePlugin());
                    plugins.add(new SpinProcessEnginePlugin());
                    plugins.add(plugin);
                    configuration.setProcessEnginePlugins(plugins);
                    configuration.setBeans(new java.util.HashMap<>());
                })
                .build();
    }
}
