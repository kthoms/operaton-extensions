/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** An embedded engine (H2) with the connect plugin and the PDF plugin. */
public final class EngineSupport {

    private EngineSupport() {}

    public static PdfConnectorPlugin plugin() {
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        plugin.setTemplates(Map.of("invoice", "classpath:templates/invoice.html"));
        return plugin;
    }

    public static ProcessEngineExtension engine(PdfConnectorPlugin plugin) {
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
