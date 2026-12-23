/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Lifecycle and lookup of the connection registry and the plugin. */
class BigqueryRegistryTest {

    private static BigqueryConnectionConfig config() {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId("my-project");
        config.setAnonymous(true);
        config.setEndpoint("http://localhost:1");
        return config;
    }

    @Test
    void aRegistryNeedsAtLeastOneConnection() {
        assertThatThrownBy(() -> new BigqueryConnectionRegistry(Map.of(), null))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("No BigQuery connection configured");
        assertThatThrownBy(() -> new BigqueryConnectionRegistry(null, null))
                .isInstanceOf(BigqueryConnectorException.class);
    }

    @Test
    void anInvalidConnectionFailsTheRegistryNamingIt() {
        BigqueryConnectionConfig bad = config();
        bad.setMaxRetries(99);
        assertThatThrownBy(() -> new BigqueryConnectionRegistry(Map.of("broken", bad), "broken"))
                .hasMessageContaining("BigQuery connection 'broken': max-retries");
    }

    @Test
    void theDefaultConnectionMustExist() {
        assertThatThrownBy(() -> new BigqueryConnectionRegistry(Map.of("a", config()), "b"))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("b");
    }

    @Test
    void lookupResolvesNamesDefaultsAndUnknownNames() {
        try (BigqueryConnectionRegistry registry =
                new BigqueryConnectionRegistry(Map.of("a", config(), "b", config()), "a")) {
            assertThat(registry.connection(null)).isSameAs(registry.connection("a"));
            assertThat(registry.connection("b")).isNotSameAs(registry.connection("a"));
            assertThatThrownBy(() -> registry.connection("nope"))
                    .hasMessageContaining("Unknown BigQuery connection 'nope'");
        }
        try (BigqueryConnectionRegistry two =
                new BigqueryConnectionRegistry(Map.of("a", config(), "b", config()), null)) {
            assertThatThrownBy(() -> two.connection(null)).hasMessageContaining("no default connection configured");
        }
    }

    @Test
    void closingIsIdempotentAndRefusesFurtherUse() {
        BigqueryConnectionRegistry registry = new BigqueryConnectionRegistry(Map.of("a", config()), "a");
        registry.connection("a");
        registry.close();
        assertThatCode(registry::close).doesNotThrowAnyException();
        assertThatThrownBy(() -> registry.connection("a")).hasMessageContaining("registry is closed");
    }

    @Test
    void theStringVariableLimitIsCheckedAtItsEdges() {
        assertThat(new BigqueryConnectionRegistry(Map.of("a", config()), "a", 1).stringVariableLimit())
                .isEqualTo(1);
        assertThat(new BigqueryConnectionRegistry(Map.of("a", config()), "a", 4000).stringVariableLimit())
                .isEqualTo(4000);
        for (int bad : new int[] {0, -1, 4001}) {
            assertThatThrownBy(() -> new BigqueryConnectionRegistry(Map.of("a", config()), "a", bad))
                    .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + bad);
        }
    }

    @Test
    void aPluginWithoutConnectionsFailsLoudlyAtEngineStartup() {
        BigqueryPlugin plugin = new BigqueryPlugin();
        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("No BigQuery connection configured");
        assertThatThrownBy(plugin::getRegistry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aPluginClosesTheRegistryItCreatedButNotOneItWasGiven() {
        BigqueryPlugin own = new BigqueryPlugin();
        own.setConnections(Map.of("a", config()));
        own.preInit(null);
        BigqueryConnectionRegistry created = own.getRegistry();
        own.close();
        assertThatThrownBy(() -> created.connection("a")).hasMessageContaining("registry is closed");

        BigqueryConnectionRegistry given = new BigqueryConnectionRegistry(Map.of("a", config()), "a");
        BigqueryPlugin shared = new BigqueryPlugin(given);
        shared.preInit(null);
        shared.close();
        assertThat(given.connection("a")).isNotNull();
        given.close();
    }

    @Test
    void aPluginRefusesALimitThatDiffersFromTheRegistrys() {
        BigqueryConnectionRegistry given = new BigqueryConnectionRegistry(Map.of("a", config()), "a", 2000);
        BigqueryPlugin plugin = new BigqueryPlugin(given);
        plugin.setStringVariableLimit(3000);
        assertThatThrownBy(() -> plugin.preInit(null)).hasMessageContaining("differs from the limit 2000");
        given.close();
    }
}
