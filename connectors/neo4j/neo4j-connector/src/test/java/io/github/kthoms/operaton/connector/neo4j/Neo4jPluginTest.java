/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Plugin lifecycle; nothing here connects to a server (the driver connects lazily). */
class Neo4jPluginTest {

    private static Neo4jPlugin plugin() {
        Neo4jConnectionProperties properties = new Neo4jConnectionProperties();
        properties.setUri("bolt://localhost:27999");
        Neo4jPlugin plugin = new Neo4jPlugin();
        plugin.setConnections(Map.of("default", properties));
        return plugin;
    }

    private static Neo4jDriverRegistry registryOf(Neo4jPlugin plugin) throws ReflectiveOperationException {
        Field field = Neo4jPlugin.class.getDeclaredField("registry");
        field.setAccessible(true);
        return (Neo4jDriverRegistry) field.get(plugin);
    }

    private static StandaloneInMemProcessEngineConfiguration configuration(String name) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        return configuration;
    }

    @Test
    void aFailedRegistrationClosesTheDriversThePluginBuilt() throws ReflectiveOperationException {
        StandaloneInMemProcessEngineConfiguration configuration = configuration("neo4j-plugin-duplicate-test");
        Neo4jPlugin first = plugin();
        Neo4jPlugin second = plugin();
        first.postInit(configuration);
        try {
            assertThatThrownBy(() -> second.postInit(configuration))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("already registered");

            Driver leaked = registryOf(second).connection("default").driver();
            assertThatThrownBy(() -> leaked.session().run("RETURN 1").consume())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("closed");
            // the registered plugin keeps its open driver
            assertThat(registryOf(first).connection("default").driver()).isNotSameAs(leaked);
        } finally {
            first.close();
        }
    }

    @Test
    void closeUnregistersAndClosesTheDriversItBuiltAndIsIdempotent() throws ReflectiveOperationException {
        Neo4jPlugin plugin = plugin();
        plugin.postInit(configuration("neo4j-plugin-close-test"));
        Driver driver = registryOf(plugin).connection("default").driver();

        plugin.close();
        plugin.close();

        assertThatThrownBy(() -> driver.session().run("RETURN 1").consume()).isInstanceOf(IllegalStateException.class);
        // the engine name is free again
        Neo4jPlugin again = plugin();
        again.postInit(configuration("neo4j-plugin-close-test"));
        again.close();
    }

    @Test
    void aRegistryOfTheCallerIsNeverClosedByThePlugin() {
        Neo4jConnectionProperties properties = new Neo4jConnectionProperties();
        properties.setUri("bolt://localhost:27999");
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(Map.of("default", properties), Map.of())) {
            Neo4jPlugin plugin = new Neo4jPlugin(registry);
            plugin.postInit(configuration("neo4j-plugin-borrowed-test"));
            plugin.close();
            // still open: sessions can be created
            registry.connection("default").driver().session().close();
        }
    }

    @Test
    void readyDriversAreBorrowed() {
        try (Driver driver = GraphDatabase.driver("bolt://localhost:27999", AuthTokens.none())) {
            Neo4jPlugin plugin = new Neo4jPlugin();
            plugin.setDrivers(Map.of("default", driver));
            plugin.postInit(configuration("neo4j-plugin-driver-test"));
            plugin.close();
            driver.session().close();
        }
    }

    @Test
    void anInvalidConnectionStopsTheEngineStartup() {
        Neo4jConnectionProperties properties = new Neo4jConnectionProperties();
        properties.setUri("ftp://localhost");
        Neo4jPlugin plugin = new Neo4jPlugin();
        plugin.setConnections(Map.of("default", properties));
        assertThatThrownBy(() -> plugin.postInit(configuration("neo4j-plugin-invalid-test")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("scheme");
    }
}
