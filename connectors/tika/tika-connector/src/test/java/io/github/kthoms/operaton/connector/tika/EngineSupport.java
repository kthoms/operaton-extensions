/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** An embedded engine (H2) with the connect plugin, Spin JSON and the Tika plugin. */
public final class EngineSupport {

    private EngineSupport() {}

    public static ProcessEngineExtension engine(TikaConnectorPlugin plugin) {
        return engine(plugin, null);
    }

    /** As {@link #engine(TikaConnectorPlugin)}, with the engine's Java serialization format switched off. */
    public static ProcessEngineExtension engineWithoutJavaSerialization(TikaConnectorPlugin plugin) {
        return engine(plugin, false);
    }

    private static ProcessEngineExtension engine(TikaConnectorPlugin plugin, Boolean javaSerialization) {
        return ProcessEngineExtension.builder()
                .closeEngineAfterAllTests()
                .configurator(configuration -> {
                    List<ProcessEnginePlugin> plugins = new ArrayList<>();
                    plugins.add(new ConnectProcessEnginePlugin());
                    plugins.add(new SpinProcessEnginePlugin());
                    plugins.add(plugin);
                    configuration.setProcessEnginePlugins(plugins);
                    configuration.setBeans(new HashMap<>());
                    if (javaSerialization != null) {
                        configuration.setJavaSerializationFormatEnabled(javaSerialization);
                    }
                })
                .build();
    }
}
