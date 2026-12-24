/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceConnector;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The shared-engine installation the README documents: the plugin's properties are all numbers and booleans, so
 * {@code bpm-platform.xml} sets every one of them and no subclass is needed; the container instantiates the plugin
 * by its class name, applies the properties and registers it with the engine.
 */
class SharedEnginePluginTest {

    @Test
    void thePluginRegisteredByClassNameWithPropertiesServesTheEngine() throws Exception {
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(EInvoiceConnectorPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(
                plugin, Map.of("maxLines", "7", "maxXmlDepth", "12", "maxDocumentBytes", "100000"));

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("einvoice-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:einvoice-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(((EInvoiceConnectorPlugin) plugin)
                            .getService()
                            .settings()
                            .maxLines())
                    .isEqualTo(7);
            assertThat(((EInvoiceConnectorPlugin) plugin)
                            .getService()
                            .settings()
                            .maxXmlDepth())
                    .isEqualTo(12);
            Object connector = Connectors.getConnector(EInvoiceConnector.ID);
            assertThat(connector).isInstanceOf(EInvoiceConnector.class);
            assertThat(configuration.getBeans()).containsKey("einvoice");
        } finally {
            engine.close();
        }
    }
}
