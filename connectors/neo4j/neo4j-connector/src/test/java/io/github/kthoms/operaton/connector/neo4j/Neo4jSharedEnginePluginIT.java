/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} converts plugin properties only to
 * text, {@code int}, {@code long}, {@code float} and {@code boolean}, so the connections (a map of objects) and their
 * secrets come from a subclass that the container instantiates by its class name, with no properties.
 */
class Neo4jSharedEnginePluginIT extends AbstractNeo4jIT {

    static Neo4jConnectionProperties connection;

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class FraudGraphPlugin extends Neo4jPlugin {
        public FraudGraphPlugin() {
            setConnections(Map.of("default", connection));
        }
    }

    @Test
    void bpmPlatformXmlCannotSetTheConnectionsProperty() {
        // what the container does with <property name="connections">...</property>: only text and primitives
        assertThatThrownBy(() -> PropertyHelper.applyProperties(new Neo4jPlugin(), Map.of("connections", "default")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngine() throws Exception {
        connection = properties(neo4j);
        // what the container does with <plugin><class>...</class></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(FraudGraphPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("neo4j-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:neo4j-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            Object value = configuration
                    .getCommandExecutorTxRequired()
                    .execute(context -> Neo4jOperations.current()
                            .execute(Neo4jOperation.VALUE, Map.of("query", "RETURN 7"), Map.of())
                            .get(Neo4jParameters.VALUE));
            assertThat(value).isEqualTo(7L);
        } finally {
            engine.close();
            ((Neo4jPlugin) plugin).close();
        }
    }
}
