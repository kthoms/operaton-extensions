/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text,
 * number and boolean plugin properties, so the servers come from a subclass that the container
 * instantiates by its class name, with no properties for the secrets.
 */
class WebdavSharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class PartnerWebdavPlugin extends WebdavPlugin {
        public PartnerWebdavPlugin() {
            setServers(Map.of("partner", WebdavContainerSupport.demo()));
        }
    }

    @BeforeAll
    static void container() {
        WebdavContainerSupport.ensureStarted();
    }

    @Test
    void bpmPlatformXmlCannotSetTheServersProperty() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(new WebdavPlugin(), Map.of("servers", "partner")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameWithNoPropertiesServesTheEngine() throws Exception {
        // what the container does with <plugin><class>...</class></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(PartnerWebdavPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("webdav-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:webdav-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            boolean exists = configuration
                    .getCommandExecutorTxRequired()
                    .execute(context ->
                            WebdavServerRegistry.current().server(null).open().exists("/"));
            assertThat(exists).isTrue();
        } finally {
            engine.close();
            ((WebdavPlugin) plugin).close();
        }
    }
}
