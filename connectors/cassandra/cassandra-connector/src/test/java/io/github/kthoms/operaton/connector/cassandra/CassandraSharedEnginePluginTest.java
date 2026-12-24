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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.datastax.oss.driver.api.core.CqlSession;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text, number and boolean
 * plugin properties, so the connections come from a subclass that the container instantiates by its class name.
 */
class CassandraSharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class SensorsCassandraPlugin extends CassandraConnectorPlugin {
        public SensorsCassandraPlugin() {
            setConnections(Map.of("default", TestCluster.properties()));
        }
    }

    @Test
    void bpmPlatformXmlCannotSetTheConnectionsProperty() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(
                        new CassandraConnectorPlugin(), Map.of("connections", "default")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameWithNoPropertiesServesTheEngine() throws Exception {
        // what the container does with <plugin><class>...</class></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(SensorsCassandraPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("cassandra-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:cassandra-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            String version = configuration.getCommandExecutorTxRequired().execute(context -> {
                CqlSession session =
                        CassandraConnectors.current().connection("default").session();
                return session.execute("SELECT release_version FROM system.local")
                        .one()
                        .getString(0);
            });
            assertThat(version).startsWith("5.");
        } finally {
            engine.close();
            ((CassandraConnectorPlugin) plugin).close();
        }
    }
}
