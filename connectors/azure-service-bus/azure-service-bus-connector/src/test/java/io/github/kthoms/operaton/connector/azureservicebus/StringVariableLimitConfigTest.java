/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** The {@code string-variable-limit} setting: default 2000, 1 to 4000, anything else stops the engine (ERR-5). */
class StringVariableLimitConfigTest {

    private static AzureConnectionConfig connection() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(
                "Endpoint=sb://localhost;SharedAccessKeyName=n;SharedAccessKey=k;UseDevelopmentEmulator=true;");
        config.setEmulator(true);
        return config;
    }

    @Test
    void theDefaultIs2000AndTheBoundsAreAccepted() {
        try (AzureConnectionRegistry registry =
                new AzureConnectionRegistry(Map.of("a", connection()), null, DeliveryFailureHandler.logging())) {
            assertThat(registry.stringVariableLimit()).isEqualTo(2000);
        }
        for (int limit : new int[] {1, 4000}) {
            try (AzureConnectionRegistry registry = new AzureConnectionRegistry(
                    Map.of("a", connection()), null, DeliveryFailureHandler.logging(), limit)) {
                assertThat(registry.stringVariableLimit()).isEqualTo(limit);
            }
        }
        assertThat(new AzureServiceBusConnectorPlugin().getStringVariableLimit())
                .isEqualTo(2000);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aRegistryRefusesALimitOutsideOneTo4000NamingTheSetting(int limit) {
        assertThatThrownBy(() -> new AzureConnectionRegistry(
                        Map.of("a", connection()), null, DeliveryFailureHandler.logging(), limit))
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void anEngineWithALimitOutsideOneTo4000DoesNotStart(int limit) {
        AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin();
        plugin.setConnections(Map.of("a", connection()));
        plugin.setStringVariableLimit(limit);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("azure-limit-config-" + limit);
        configuration.setJdbcUrl("jdbc:h2:mem:azure-limit-config-" + limit + ";DB_CLOSE_DELAY=1000");
        configuration.setProcessEnginePlugins(List.of(plugin));
        try {
            assertThatThrownBy(configuration::buildProcessEngine)
                    .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit);
        } finally {
            plugin.close();
        }
    }

    @Test
    void aLimitSetOnThePluginCannotChangeAReadyRegistry() {
        try (AzureConnectionRegistry registry =
                new AzureConnectionRegistry(Map.of("a", connection()), null, DeliveryFailureHandler.logging())) {
            AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin(registry);
            plugin.setStringVariableLimit(3000);
            StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("azure-limit-config-ready");
            configuration.setJdbcUrl("jdbc:h2:mem:azure-limit-config-ready;DB_CLOSE_DELAY=1000");
            configuration.setProcessEnginePlugins(List.of(plugin));

            assertThatThrownBy(configuration::buildProcessEngine)
                    .hasStackTraceContaining("string-variable-limit 3000 was set on the plugin")
                    .hasStackTraceContaining("string-variable-limit 2000");
        }
    }
}
