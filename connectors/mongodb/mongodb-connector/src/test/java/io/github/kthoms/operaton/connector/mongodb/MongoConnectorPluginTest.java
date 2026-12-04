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
package io.github.kthoms.operaton.connector.mongodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mongodb.client.MongoClient;
import java.lang.reflect.Field;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Plugin lifecycle; nothing here connects to a server (the driver connects lazily). */
class MongoConnectorPluginTest {

    private static MongoConnectorPlugin plugin() {
        MongoConnectionProperties properties = new MongoConnectionProperties();
        properties.setUri("mongodb://localhost:27999/shop");
        MongoConnectorPlugin plugin = new MongoConnectorPlugin();
        plugin.setConnections(Map.of("default", properties));
        return plugin;
    }

    private static MongoClient clientOf(MongoConnectorPlugin plugin) throws ReflectiveOperationException {
        Field field = MongoConnectorPlugin.class.getDeclaredField("registry");
        field.setAccessible(true);
        return ((MongoClientRegistry) field.get(plugin)).connection("default").client();
    }

    @Test
    void aFailedRegistrationClosesTheClientsThePluginBuilt() throws ReflectiveOperationException {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("plugin-duplicate-test");
        MongoConnectorPlugin first = plugin();
        MongoConnectorPlugin second = plugin();
        first.postInit(configuration);
        try {
            assertThatThrownBy(() -> second.postInit(configuration))
                    .isInstanceOf(MongoConnectorException.class)
                    .hasMessageContaining("already registered");

            MongoClient leaked = clientOf(second);
            assertThatThrownBy(() -> leaked.listDatabaseNames().first())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("open");
            // the registered plugin keeps its open client
            assertThat(clientOf(first)).isNotSameAs(leaked);
        } finally {
            first.close();
        }
    }
}
