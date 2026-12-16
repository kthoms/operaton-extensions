/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

class DynamoDbRegistryAndPluginTest {

    private static DynamoDbConnectionConfig config() {
        DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
        config.setRegion("eu-west-1");
        config.setAccessKey("a");
        config.setSecretKey("b");
        return config;
    }

    @Test
    void anEmptyOrUnnamedConfigurationStopsTheStartup() {
        assertThatThrownBy(() -> new DynamoDbConnectionRegistry(Map.of(), null))
                .hasMessageContaining("No DynamoDB connection configured")
                .hasMessageContaining("operaton.extensions.connector.aws-dynamodb.connections");
        assertThatThrownBy(() -> new DynamoDbConnectionRegistry(Map.of(" ", config()), null))
                .hasMessageContaining("needs a non-blank name");
        assertThatThrownBy(() -> new DynamoDbConnectionRegistry(Map.of("a", config()), "b"))
                .hasMessageContaining("The default DynamoDB connection 'b' is not configured; configured: [a]");
    }

    @Test
    void stringVariableLimitIsCheckedAtStartup() {
        assertThatThrownBy(() -> new DynamoDbConnectionRegistry(Map.of("a", config()), null, 0))
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was 0");
        assertThatThrownBy(() -> new DynamoDbConnectionRegistry(Map.of("a", config()), null, 4001))
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was 4001");
        for (int limit : new int[] {1, 2000, 4000}) {
            try (DynamoDbConnectionRegistry registry =
                    new DynamoDbConnectionRegistry(Map.of("a", config()), null, limit)) {
                assertThat(registry.stringVariableLimit()).isEqualTo(limit);
            }
        }
    }

    @Test
    void aCallWithoutAConnectionNeedsADefaultWhenSeveralAreConfigured() {
        try (DynamoDbConnectionRegistry one = new DynamoDbConnectionRegistry(Map.of("a", config()), null);
                DynamoDbConnectionRegistry two =
                        new DynamoDbConnectionRegistry(Map.of("a", config(), "b", config()), null);
                DynamoDbConnectionRegistry withDefault =
                        new DynamoDbConnectionRegistry(Map.of("a", config(), "b", config()), "b")) {
            assertThat(one.connection(null).name()).isEqualTo("a");
            assertThat(withDefault.connection(" ").name()).isEqualTo("b");
            assertThatThrownBy(() -> two.connection(null))
                    .hasMessageContaining("No 'connection' given and no default connection configured");
            assertThatThrownBy(() -> two.connection("c")).hasMessageContaining("Unknown DynamoDB connection 'c'");
        }
    }

    @Test
    void closeIsIdempotentAndRefusesFurtherUse() {
        DynamoDbConnectionRegistry registry = new DynamoDbConnectionRegistry(Map.of("a", config()), null);
        registry.connection("a");

        registry.close();
        registry.close();

        assertThatThrownBy(() -> registry.connection("a")).hasMessageContaining("registry is closed");
    }

    @Test
    void theCurrentRegistryNeedsAnEngineCommandAndTheRegisteredPlugin() {
        assertThatThrownBy(DynamoDbConnectionRegistry::current)
                .isInstanceOf(DynamoDbConnectorException.class)
                .hasMessageContaining("must run inside a process engine command");
    }

    @Test
    void theEngineWithoutThePluginRefusesTheConnectorWithAnExplanation() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("no-dynamodb-plugin");
        configuration.setJdbcUrl("jdbc:h2:mem:no-dynamodb-plugin;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin());
        var engine = configuration.buildProcessEngine();
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/dynamodb-missing-key.bpmn")
                    .deploy();

            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "dynamodb-missing-key", Map.of("tracking", "t", "shipmentId", "S-1")))
                    .hasStackTraceContaining(
                            "DynamoDbConnectorPlugin is not registered with process engine 'no-dynamodb-plugin'");
        } finally {
            engine.close();
        }
    }

    @Test
    void thePluginBuildsItsRegistryOnPreInitAndClosesIt() {
        DynamoDbConnectorPlugin plugin = new DynamoDbConnectorPlugin();
        assertThatThrownBy(plugin::getRegistry).isInstanceOf(IllegalStateException.class);
        plugin.setConnections(Map.of("a", config()));
        plugin.setStringVariableLimit(3000);

        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(3000);
        assertThat(plugin.getStringVariableLimit()).isEqualTo(3000);
        plugin.close();
        plugin.close();
        assertThatThrownBy(() -> plugin.getRegistry().connection("a")).hasMessageContaining("registry is closed");
    }

    @Test
    void aPluginGivenARegistryRefusesAConflictingLimit() {
        DynamoDbConnectionRegistry registry = new DynamoDbConnectionRegistry(Map.of("a", config()), null, 2000);
        DynamoDbConnectorPlugin plugin = new DynamoDbConnectorPlugin(registry);
        plugin.setStringVariableLimit(4000);

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .hasMessageContaining("The plugin's string-variable-limit 4000 differs from the limit 2000");
        registry.close();
    }
}
