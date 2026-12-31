/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.archive.connect.ArchiveConnector;
import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** Startup validation, freezing, delegate beans, connector wiring and close. */
class PluginLifecycleTest {

    private static ProcessEngineConfigurationImpl configuration(ArchivePlugin plugin) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("archive-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
        return configuration;
    }

    @Test
    void anInvalidLimitStopsTheEngineFromStartingAndNamesTheProperty() {
        ArchivePlugin plugin = new ArchivePlugin();
        plugin.setMaxCompressionRatio(0);

        assertThatThrownBy(() -> configuration(plugin).buildProcessEngine())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("max-compression-ratio of the archive connector must be at least 1, got 0");

        // not frozen: the configuration can be corrected
        plugin.setMaxCompressionRatio(50);
        assertThat(plugin.getService().settings().maxCompressionRatio()).isEqualTo(50);
        plugin.close();
    }

    @Test
    void theEngineWiresTheConnectorsAndRegistersTheDelegatesAndTheConfigurationFreezes() {
        ArchivePlugin plugin = new ArchivePlugin();
        plugin.setMaxEntries(7);
        ProcessEngine engine = configuration(plugin).buildProcessEngine();
        try {
            assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration()).getBeans())
                    .containsEntry(ArchivePlugin.CREATE_BEAN, plugin.getCreateDelegate())
                    .containsEntry(ArchivePlugin.EXTRACT_BEAN, plugin.getExtractDelegate())
                    .containsEntry(ArchivePlugin.LIST_BEAN, plugin.getListDelegate());
            for (ArchiveOperation operation : ArchiveOperation.values()) {
                assertThat(Connectors.<ArchiveConnector>getConnector(operation.connectorId()))
                        .isInstanceOf(ArchiveConnector.class);
            }
            assertThatThrownBy(() -> plugin.setMaxEntries(8))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("The archive connector configuration is frozen");
        } finally {
            engine.close();
            plugin.close();
            plugin.close();
        }
        assertThatThrownBy(() -> plugin.getService().list(Fixtures.zip("a", Fixtures.text("a")), null, "data"))
                .hasMessage("The archive service is closed");
    }

    @Test
    void aConnectorWithoutServiceFailsNamingThePlugin() {
        ArchiveConnector connector = new ArchiveConnector(ArchiveOperation.LIST);

        assertThatThrownBy(() ->
                        connector.createRequest().with("archive", new byte[0]).execute())
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("The connector 'archive-list' has no archive service: register the ArchivePlugin in the"
                        + " process engine (the Spring Boot starter does)");
    }
}
