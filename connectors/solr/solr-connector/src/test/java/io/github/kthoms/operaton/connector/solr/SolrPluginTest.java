/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.ProcessEngineImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The plugin registers the connections with its engine and with no other; nothing here needs a server. */
class SolrPluginTest {

    private static SolrPlugin plugin() {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl("http://127.0.0.1:1/solr");
        SolrPlugin plugin = new SolrPlugin();
        plugin.setConnections(Map.of("default", p));
        return plugin;
    }

    private static StandaloneInMemProcessEngineConfiguration configuration(String name, SolrPlugin plugin) {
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
        for (SolrOperation operation : SolrOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    void connectorIdsAreUniqueAndPrefixed() {
        assertThat(Arrays.stream(SolrOperation.values()).map(SolrOperation::connectorId))
                .doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("solr-"));
    }

    @Test
    void theEngineGetsItsOperationsAndLosesThemOnClose() {
        String name = "solr-" + UUID.randomUUID();
        SolrPlugin plugin = plugin();
        ProcessEngine engine = configuration(name, plugin).buildProcessEngine();
        try {
            // a command of this engine sees the registration
            SolrOperations[] seen = new SolrOperations[1];
            ((ProcessEngineImpl) engine)
                    .getProcessEngineConfiguration()
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> {
                        seen[0] = SolrConnectors.operations();
                        return null;
                    });
            assertThat(seen[0]).isNotNull();
        } finally {
            engine.close();
            plugin.close();
        }

        assertThatThrownBy(SolrConnectors::operations).hasMessageContaining("No Solr connections are configured");
    }

    @Test
    void aSecondPluginOnTheSameEngineNameFails() {
        String name = "solr-" + UUID.randomUUID();
        SolrPlugin first = plugin();
        ProcessEngine engine = configuration(name, first).buildProcessEngine();
        try {
            SolrPlugin second = plugin();
            assertThatThrownBy(() -> configuration(name, second).buildProcessEngine())
                    .hasMessageContaining("already registered for process engine '" + name + "'");
        } finally {
            engine.close();
            first.close();
        }
    }

    @Test
    void theSharedOperationsServeCallsOutsideAnEngine() {
        SolrOperations operations = new SolrOperations(new SolrClientRegistry(Map.of()));
        SolrConnectors.setShared(operations);
        try {
            assertThat(SolrConnectors.operations()).isSameAs(operations);
        } finally {
            SolrConnectors.clearShared(operations);
        }
        assertThatThrownBy(SolrConnectors::operations).hasMessageContaining("outside a process engine");
    }

    @Test
    void anOperationWithoutConnectionsFailsNamingTheConnector() {
        SolrOperations operations = new SolrOperations(new SolrClientRegistry(Map.of()));

        assertThatThrownBy(() -> operations.execute(SolrOperation.QUERY, Map.of("collection", "x")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("No Solr connections are configured");
    }

    @Test
    void anEngineWithoutRegistrationNeverUsesTheSharedOperations() {
        SolrOperations shared = new SolrOperations(new SolrClientRegistry(Map.of()));
        SolrConnectors.setShared(shared);
        // an engine with no SolrPlugin
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        String name = "solr-bare-" + UUID.randomUUID();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        ProcessEngine engine = cfg.buildProcessEngine();
        try {
            assertThatThrownBy(() -> ((ProcessEngineImpl) engine)
                            .getProcessEngineConfiguration()
                            .getCommandExecutorTxRequired()
                            .execute(commandContext -> SolrConnectors.operations()))
                    .hasMessageContaining("for process engine '" + name + "'");
        } finally {
            engine.close();
            SolrConnectors.clearShared(shared);
        }
    }

    @Test
    void closeIsIdempotent() {
        String name = "solr-" + UUID.randomUUID();
        SolrPlugin plugin = plugin();
        ProcessEngine engine = configuration(name, plugin).buildProcessEngine();
        engine.close();
        plugin.close();
        plugin.close();
        assertThatThrownBy(SolrConnectors::operations).hasMessageContaining("No Solr connections are configured");
    }

    private static SolrOperations operationsSeenBy(ProcessEngine engine) {
        SolrOperations[] seen = new SolrOperations[1];
        ((ProcessEngineImpl) engine)
                .getProcessEngineConfiguration()
                .getCommandExecutorTxRequired()
                .execute(commandContext -> {
                    seen[0] = SolrConnectors.operations();
                    return null;
                });
        return seen[0];
    }

    private static SolrOperations someOtherOperations() {
        return new SolrOperations(new SolrClientRegistry(Map.of()));
    }

    @Test
    void aPluginInstanceStartsAgainAfterItWasClosed() {
        String name = "solr-" + UUID.randomUUID();
        SolrPlugin plugin = plugin();
        ProcessEngine first = configuration(name, plugin).buildProcessEngine();
        SolrOperations before = operationsSeenBy(first);
        first.close();
        plugin.close();
        assertThatThrownBy(SolrConnectors::operations).hasMessageContaining("No Solr connections are configured");

        // the same plugin instance, the same engine name
        StandaloneInMemProcessEngineConfiguration again = configuration(name, plugin);
        again.setJdbcUrl("jdbc:h2:mem:" + name + "-again;DB_CLOSE_DELAY=1000");
        ProcessEngine second = again.buildProcessEngine();
        try {
            SolrOperations after = operationsSeenBy(second);
            assertThat(after).isNotNull().isNotSameAs(before);
            // the connections of the second start are open: the call reaches the network and fails there
            assertThatThrownBy(() -> after.execute(SolrOperation.QUERY, Map.of("collection", "x")))
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("cannot connect");
        } finally {
            second.close();
            plugin.close();
        }
    }

    @Test
    void aSecondPostInitOfThePluginInstanceWithoutCloseDoesNotFailAsAlreadyRegistered() {
        String name = "solr-" + UUID.randomUUID();
        SolrPlugin plugin = plugin();
        StandaloneInMemProcessEngineConfiguration cfg = configuration(name, plugin);
        try {
            plugin.postInit(cfg);
            plugin.postInit(cfg);

            // the name is registered (by the plugin), and unregistered again by one close
            assertThatThrownBy(() -> SolrConnectors.register(name, someOtherOperations()))
                    .hasMessageContaining("already registered for process engine '" + name + "'");
        } finally {
            plugin.close();
        }
        SolrOperations other = someOtherOperations();
        SolrConnectors.register(name, other);
        SolrConnectors.unregister(name, other);
    }

    @Test
    void anInvalidConnectionFailsTheEngineStartup() {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl("http://solr.example.org:8983/solr");
        p.setUsername("app");
        p.setPassword("throwaway-secret");
        SolrPlugin plugin = new SolrPlugin();
        plugin.setConnections(Map.of("remote", p));

        assertThatThrownBy(
                        () -> configuration("solr-" + UUID.randomUUID(), plugin).buildProcessEngine())
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("Connection 'remote': base-url (host solr.example.org) uses plain http")
                .hasMessageNotContaining("throwaway-secret");
        plugin.close();
    }

    @Test
    void aRegistryOfTheCallerIsNotClosedByThePlugin() {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl("http://127.0.0.1:1/solr");
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("default", p))) {
            String name = "solr-" + UUID.randomUUID();
            SolrPlugin plugin = new SolrPlugin(registry);
            ProcessEngine engine = configuration(name, plugin).buildProcessEngine();
            engine.close();
            plugin.close();
            // still open: a call reaches the network (and fails there), it is not refused as closed
            assertThatThrownBy(
                            () -> new SolrOperations(registry).execute(SolrOperation.QUERY, Map.of("collection", "x")))
                    .hasMessageContaining("cannot connect");
        }
    }
}
