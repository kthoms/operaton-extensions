/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Plugin lifecycle without a server: registration, duplicates, invalid settings and an idempotent close. */
class CassandraConnectorPluginTest {

    private static StandaloneInMemProcessEngineConfiguration configuration(String name) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        return configuration;
    }

    @Test
    void aSecondPluginForTheSameEngineFailsAndTheFirstKeepsItsRegistration() {
        CassandraSessionRegistry firstRegistry = new CassandraSessionRegistry(Map.of(), Map.of());
        CassandraSessionRegistry secondRegistry = new CassandraSessionRegistry(Map.of(), Map.of());
        CassandraConnectorPlugin first = new CassandraConnectorPlugin(firstRegistry);
        CassandraConnectorPlugin second = new CassandraConnectorPlugin(secondRegistry);
        StandaloneInMemProcessEngineConfiguration configuration = configuration("plugin-duplicate-test");
        first.postInit(configuration);
        try {
            assertThatThrownBy(() -> second.postInit(configuration))
                    .isExactlyInstanceOf(CassandraConnectorException.class)
                    .hasMessageContaining("already registered for process engine 'plugin-duplicate-test'");
            second.close();
        } finally {
            first.close();
        }
        // after close the name is free again
        CassandraConnectorPlugin third = new CassandraConnectorPlugin(secondRegistry);
        third.postInit(configuration);
        third.close();
        third.close();
    }

    @Test
    void invalidSettingsStopTheEngineConfiguration() {
        CassandraConnectionProperties properties = new CassandraConnectionProperties();
        properties.setContactPoints(List.of("localhost"));
        CassandraConnectorPlugin plugin = new CassandraConnectorPlugin();
        plugin.setConnections(Map.of("default", properties));

        assertThatThrownBy(() -> plugin.postInit(configuration("plugin-invalid-test")))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("local-datacenter is required");
        plugin.close();
    }

    @Test
    void closeBeforeInitDoesNothing() {
        new CassandraConnectorPlugin().close();
    }
}
