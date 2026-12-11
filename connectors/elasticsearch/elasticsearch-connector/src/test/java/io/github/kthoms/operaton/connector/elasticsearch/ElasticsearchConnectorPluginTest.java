/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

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
class ElasticsearchConnectorPluginTest {

    private static ElasticsearchConnectorPlugin plugin() {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setUris(List.of("http://127.0.0.1:1"));
        ElasticsearchConnectorPlugin plugin = new ElasticsearchConnectorPlugin();
        plugin.setConnections(Map.of("default", p));
        return plugin;
    }

    private static StandaloneInMemProcessEngineConfiguration configuration(
            String name, ElasticsearchConnectorPlugin plugin) {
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
        for (ElasticsearchOperation operation : ElasticsearchOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    void connectorIdsAreUniqueAndPrefixed() {
        assertThat(java.util.Arrays.stream(ElasticsearchOperation.values()).map(ElasticsearchOperation::connectorId))
                .doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("elasticsearch-"));
    }

    @Test
    void theEngineGetsItsOperationsAndLosesThemOnClose() {
        String name = "os-" + UUID.randomUUID();
        ElasticsearchConnectorPlugin plugin = plugin();
        ProcessEngine engine = configuration(name, plugin).buildProcessEngine();
        try {
            // a command of this engine sees the registration
            ElasticsearchOperations[] seen = new ElasticsearchOperations[1];
            ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine)
                    .getProcessEngineConfiguration()
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> {
                        seen[0] = ElasticsearchConnectors.operations();
                        return null;
                    });
            assertThat(seen[0]).isNotNull();
        } finally {
            engine.close();
            plugin.close();
        }

        assertThatThrownBy(ElasticsearchConnectors::operations)
                .hasMessageContaining("No Elasticsearch connections are configured");
    }

    @Test
    void aSecondPluginOnTheSameEngineNameFails() {
        String name = "os-" + UUID.randomUUID();
        ElasticsearchConnectorPlugin first = plugin();
        ProcessEngine engine = configuration(name, first).buildProcessEngine();
        try {
            ElasticsearchConnectorPlugin second = plugin();
            assertThatThrownBy(() -> configuration(name, second).buildProcessEngine())
                    .hasMessageContaining("already registered for process engine '" + name + "'");
        } finally {
            engine.close();
            first.close();
        }
    }

    @Test
    void theSharedOperationsServeCallsOutsideAnEngine() {
        ElasticsearchOperations operations = new ElasticsearchOperations(new ElasticsearchClientRegistry(Map.of()));
        ElasticsearchConnectors.setShared(operations);
        try {
            assertThat(ElasticsearchConnectors.operations()).isSameAs(operations);
        } finally {
            ElasticsearchConnectors.clearShared(operations);
        }
        assertThatThrownBy(ElasticsearchConnectors::operations).hasMessageContaining("outside a process engine");
    }

    @Test
    void anOperationWithoutConnectionsFailsNamingTheConnector() {
        ElasticsearchOperations operations = new ElasticsearchOperations(new ElasticsearchClientRegistry(Map.of()));

        assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.SEARCH, Map.of("index", "x")))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageStartingWith("elasticsearch-search: No Elasticsearch connections are configured");
    }

    @Test
    void anEngineWithoutRegistrationNeverUsesTheSharedOperations() {
        ElasticsearchOperations shared = new ElasticsearchOperations(new ElasticsearchClientRegistry(Map.of()));
        ElasticsearchConnectors.setShared(shared);
        // an engine with no ElasticsearchConnectorPlugin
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
                            .execute(commandContext -> ElasticsearchConnectors.operations()))
                    .hasMessageContaining("for process engine '" + name + "'");
        } finally {
            engine.close();
            ElasticsearchConnectors.clearShared(shared);
        }
    }
}
