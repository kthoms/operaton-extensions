/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** An embedded engine (H2) with the connect plugin and the given Kinesis plugin. */
public final class EngineSupport {

    private EngineSupport() {}

    /** A plugin with the connection {@code aws} pointing at LocalStack; the consumers are started by the tests. */
    public static AwsKinesisConnectorPlugin plugin() {
        LocalStackSupport.ensureStarted();
        AwsKinesisConnectorPlugin plugin = new AwsKinesisConnectorPlugin();
        plugin.setConnections(Map.of("aws", LocalStackSupport.connectionConfig()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    public static ProcessEngineExtension engine(AwsKinesisConnectorPlugin plugin) {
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
