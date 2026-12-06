/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The plugin registers the connections with its engine and with no other; nothing here needs a server. */
class OpenSearchConnectorPluginTest {

    private static OpenSearchConnectorPlugin plugin() {
        OpenSearchConnectionProperties p = new OpenSearchConnectionProperties();
        p.setUris(List.of("http://127.0.0.1:1"));
        OpenSearchConnectorPlugin plugin = new OpenSearchConnectorPlugin();
        plugin.setConnections(Map.of("default", p));
        return plugin;
    }

    private static StandaloneInMemProcessEngineConfiguration configuration(
            String name, OpenSearchConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        cfg.getProcessEnginePlugins().add(plugin);
        return cfg;
    }

    @Test
    void everyOperationIsRegisteredWithTheConnectServiceLoader() {
        for (OpenSearchOperation operation : OpenSearchOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    void connectorIdsAreUniqueAndPrefixed() {
        assertThat(java.util.Arrays.stream(OpenSearchOperation.values()).map(OpenSearchOperation::connectorId))
                .doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("opensearch-"));
    }

    @Test
    void theEngineGetsItsOperationsAndLosesThemOnClose() {
        String name = "os-" + UUID.randomUUID();
        OpenSearchConnectorPlugin plugin = plugin();
        ProcessEngine engine = configuration(name, plugin).buildProcessEngine();
        try {
            // a command of this engine sees the registration
            OpenSearchOperations[] seen = new OpenSearchOperations[1];
            ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine)
                    .getProcessEngineConfiguration()
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> {
                        seen[0] = OpenSearchConnectors.operations();
                        return null;
                    });
            assertThat(seen[0]).isNotNull();
        } finally {
            engine.close();
            plugin.close();
        }

        assertThatThrownBy(OpenSearchConnectors::operations)
                .hasMessageContaining("No OpenSearch connections are configured");
    }

    @Test
    void aSecondPluginOnTheSameEngineNameFails() {
        String name = "os-" + UUID.randomUUID();
        OpenSearchConnectorPlugin first = plugin();
        ProcessEngine engine = configuration(name, first).buildProcessEngine();
        try {
            OpenSearchConnectorPlugin second = plugin();
            assertThatThrownBy(() -> configuration(name, second).buildProcessEngine())
                    .hasMessageContaining("already registered for process engine '" + name + "'");
        } finally {
            engine.close();
            first.close();
        }
    }

    @Test
    void theSharedOperationsServeCallsOutsideAnEngine() {
        OpenSearchOperations operations = new OpenSearchOperations(new OpenSearchClientRegistry(Map.of()));
        OpenSearchConnectors.setShared(operations);
        try {
            assertThat(OpenSearchConnectors.operations()).isSameAs(operations);
        } finally {
            OpenSearchConnectors.clearShared(operations);
        }
        assertThatThrownBy(OpenSearchConnectors::operations).hasMessageContaining("outside a process engine");
    }

    @Test
    void anOperationWithoutConnectionsFailsNamingTheConnector() {
        OpenSearchOperations operations = new OpenSearchOperations(new OpenSearchClientRegistry(Map.of()));

        assertThatThrownBy(() -> operations.execute(OpenSearchOperation.SEARCH, Map.of("index", "x")))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageStartingWith("opensearch-search: No OpenSearch connections are configured");
    }

    @Test
    void anEngineWithoutRegistrationNeverUsesTheSharedOperations() {
        OpenSearchOperations shared = new OpenSearchOperations(new OpenSearchClientRegistry(Map.of()));
        OpenSearchConnectors.setShared(shared);
        // an engine with no OpenSearchConnectorPlugin
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        String name = "os-bare-" + UUID.randomUUID();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        ProcessEngine engine = cfg.buildProcessEngine();
        try {
            assertThatThrownBy(() -> ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine)
                            .getProcessEngineConfiguration()
                            .getCommandExecutorTxRequired()
                            .execute(commandContext -> OpenSearchConnectors.operations()))
                    .hasMessageContaining("for process engine '" + name + "'");
        } finally {
            engine.close();
            OpenSearchConnectors.clearShared(shared);
        }
    }
}
