/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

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
class SolrSharedEnginePluginIT {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}, as in the README. */
    public static class DocumentSearchPlugin extends SolrPlugin {
        public DocumentSearchPlugin() {
            SolrConnectionProperties documents = new SolrConnectionProperties();
            documents.setBaseUrl(System.getProperty("test.solr.url"));
            documents.setCollection(SolrSupport.COLLECTION);
            setConnections(Map.of("default", documents));
        }
    }

    @Test
    void bpmPlatformXmlCannotSetTheConnectionsProperty() {
        // what the container does with <property name="connections">...</property>: only text and primitives
        assertThatThrownBy(() -> PropertyHelper.applyProperties(new SolrPlugin(), Map.of("connections", "default")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngine() throws Exception {
        System.setProperty("test.solr.url", SolrSupport.url());
        // what the container does with <plugin><class>...</class></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(DocumentSearchPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("solr-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:solr-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            Object numFound = configuration
                    .getCommandExecutorTxRequired()
                    .execute(context -> SolrOperations.current()
                            .execute(SolrOperation.QUERY, Map.of("query", "id:none-such", "rows", 0))
                            .get(SolrParameters.NUM_FOUND));
            assertThat(numFound).isEqualTo(0L);
        } finally {
            engine.close();
            ((SolrPlugin) plugin).close();
            System.clearProperty("test.solr.url");
        }
    }
}
