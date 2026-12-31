/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The plugin registers the connections with its engine and with no other; nothing here needs a server. */
class CouchDbConnectorPluginTest {

    private static CouchDbConnectorPlugin plugin() {
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl("http://127.0.0.1:1");
        CouchDbConnectorPlugin plugin = new CouchDbConnectorPlugin();
        plugin.setConnections(Map.of("default", p));
        return plugin;
    }

    private static StandaloneInMemProcessEngineConfiguration configuration(String name, CouchDbConnectorPlugin plugin) {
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
        for (CouchDbOperation operation : CouchDbOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    void connectorIdsAreUniqueAndPrefixed() {
        assertThat(java.util.Arrays.stream(CouchDbOperation.values()).map(CouchDbOperation::connectorId))
                .doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("couchdb-"));
    }

    @Test
    void theEngineGetsItsOperationsAndLosesThemOnClose() {
        String name = "couch-" + UUID.randomUUID();
        CouchDbConnectorPlugin plugin = plugin();
        ProcessEngine engine = configuration(name, plugin).buildProcessEngine();
        try {
            // a command of this engine sees the registration
            CouchDbOperations[] seen = new CouchDbOperations[1];
            ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine)
                    .getProcessEngineConfiguration()
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> {
                        seen[0] = CouchDbConnectors.operations();
                        return null;
                    });
            assertThat(seen[0]).isNotNull();
        } finally {
            engine.close();
            plugin.close();
        }

        assertThatThrownBy(CouchDbConnectors::operations).hasMessageContaining("No CouchDB connections are configured");
    }

    @Test
    void thePluginClosesTheRegistryItBuiltButNotOneItWasGiven() {
        CouchDbConnectorPlugin owning = plugin();
        assertThatThrownBy(owning::registry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not been initialised");
        ProcessEngine engine =
                configuration("couch-" + UUID.randomUUID(), owning).buildProcessEngine();
        CouchDbClientRegistry built = owning.registry();
        engine.close();
        owning.close();
        assertThat(built.isClosed()).isTrue();
        assertThatThrownBy(() -> built.connection(null)).isInstanceOf(IllegalStateException.class);
        owning.close();

        CouchDbClientRegistry given = new CouchDbClientRegistry(Map.of());
        CouchDbConnectorPlugin borrowing = new CouchDbConnectorPlugin(given);
        assertThat(borrowing.registry()).isSameAs(given);
        ProcessEngine second =
                configuration("couch-" + UUID.randomUUID(), borrowing).buildProcessEngine();
        second.close();
        borrowing.close();
        borrowing.close();
        assertThat(given.isClosed()).isFalse();
    }

    @Test
    void closeIsIdempotentAndAPrebuiltRegistryStaysWithItsOwner() {
        CouchDbConnectorPlugin plugin = plugin();
        plugin.close();
        plugin.close();

        CouchDbClientRegistry registry = new CouchDbClientRegistry(Map.of());
        String name = "couch-" + UUID.randomUUID();
        CouchDbConnectorPlugin withRegistry = new CouchDbConnectorPlugin(registry);
        ProcessEngine engine = configuration(name, withRegistry).buildProcessEngine();
        engine.close();
        withRegistry.close();
        withRegistry.close();
        assertThat(registry.names()).isEmpty();
    }

    @Test
    void anInvalidConnectionStopsTheEngineFromStarting() {
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl("http://couch.example.org:5984");
        CouchDbConnectorPlugin plugin = new CouchDbConnectorPlugin();
        plugin.setConnections(Map.of("default", p));

        assertThatThrownBy(() ->
                        configuration("couch-" + UUID.randomUUID(), plugin).buildProcessEngine())
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("allow-insecure-http");
    }

    @Test
    void aSecondPluginOnTheSameEngineNameFails() {
        String name = "couch-" + UUID.randomUUID();
        CouchDbConnectorPlugin first = plugin();
        ProcessEngine engine = configuration(name, first).buildProcessEngine();
        try {
            CouchDbConnectorPlugin second = plugin();
            assertThatThrownBy(() -> configuration(name, second).buildProcessEngine())
                    .hasMessageContaining("already registered for process engine '" + name + "'");
        } finally {
            engine.close();
            first.close();
        }
    }

    @Test
    void theSharedOperationsServeCallsOutsideAnEngine() {
        CouchDbOperations operations = new CouchDbOperations(new CouchDbClientRegistry(Map.of()));
        CouchDbConnectors.setShared(operations);
        try {
            assertThat(CouchDbConnectors.operations()).isSameAs(operations);
        } finally {
            CouchDbConnectors.clearShared(operations);
        }
        assertThatThrownBy(CouchDbConnectors::operations).hasMessageContaining("outside a process engine");
    }

    @Test
    void anOperationWithoutConnectionsFailsNamingTheConnector() {
        CouchDbOperations operations = new CouchDbOperations(new CouchDbClientRegistry(Map.of()));

        assertThatThrownBy(() -> operations.execute(CouchDbOperation.GET, Map.of("id", "x")))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageStartingWith("couchdb-get: No CouchDB connections are configured");
    }

    @Test
    void anEngineWithoutRegistrationNeverUsesTheSharedOperations() {
        CouchDbOperations shared = new CouchDbOperations(new CouchDbClientRegistry(Map.of()));
        CouchDbConnectors.setShared(shared);
        // an engine with no CouchDbConnectorPlugin
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        String name = "couch-bare-" + UUID.randomUUID();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        ProcessEngine engine = cfg.buildProcessEngine();
        try {
            assertThatThrownBy(() -> ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine)
                            .getProcessEngineConfiguration()
                            .getCommandExecutorTxRequired()
                            .execute(commandContext -> CouchDbConnectors.operations()))
                    .hasMessageContaining("for process engine '" + name + "'");
        } finally {
            engine.close();
            CouchDbConnectors.clearShared(shared);
        }
    }
}
