/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** The plugin registers with an engine, fails loudly at startup on bad configuration and releases its registry (TEST-10). */
class PluginLifecycleTest {

    private static GraphqlEndpointConfig endpoint() {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl("https://api.acme.example/graphql");
        config.setAuthentication("none");
        return config;
    }

    private static StandaloneInMemProcessEngineConfiguration engineConfiguration(GraphqlPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("graphql-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration;
    }

    @Test
    void theRegistryExistsAfterTheEngineStartedAndIsClosedWithThePlugin() {
        GraphqlPlugin plugin = new GraphqlPlugin();
        plugin.setEndpoints(Map.of("main", endpoint()));
        ProcessEngine engine = engineConfiguration(plugin).buildProcessEngine();
        try {
            assertThat(plugin.getRegistry().names()).containsExactly("main");
        } finally {
            engine.close();
        }
        GraphqlRegistry registry = plugin.getRegistry();
        plugin.close();
        plugin.close();
        assertThatThrownBy(() -> registry.endpoint("main")).hasMessageContaining("closed");
    }

    @Test
    void theRegistryIsNotAvailableBeforeTheEngineInitialisedThePlugin() {
        assertThatThrownBy(() -> new GraphqlPlugin().getRegistry())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialised by a process engine yet");
    }

    @Test
    void aPluginWithoutEndpointsStopsTheEngineStartup() {
        GraphqlPlugin plugin = new GraphqlPlugin();
        assertThatThrownBy(() -> engineConfiguration(plugin).buildProcessEngine())
                .hasStackTraceContaining("No GraphQL endpoint configured");
    }

    @Test
    void anInvalidEndpointStopsTheEngineStartupNamingTheEndpoint() {
        GraphqlEndpointConfig bad = endpoint();
        bad.setStringVariableLimit(5000);
        GraphqlPlugin plugin = new GraphqlPlugin();
        plugin.setEndpoints(Map.of("crm", bad));
        assertThatThrownBy(() -> engineConfiguration(plugin).buildProcessEngine())
                .hasStackTraceContaining("GraphQL endpoint 'crm': string-variable-limit must be between 1 and 4000");
    }

    @Test
    void aRegistryPassedInStaysItsOwnersAndIsNotClosedByThePlugin() {
        GraphqlRegistry registry = new GraphqlRegistry(Map.of("main", endpoint()), null);
        try {
            GraphqlPlugin plugin = new GraphqlPlugin(registry);
            ProcessEngine engine = engineConfiguration(plugin).buildProcessEngine();
            try {
                assertThat(plugin.getRegistry()).isSameAs(registry);
            } finally {
                engine.close();
            }
            plugin.close();
            assertThat(registry.endpoint("main").name()).isEqualTo("main");
        } finally {
            registry.close();
        }
    }
}
