/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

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
 * instantiates by its class name.
 */
class SmbSharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class PartnerSmbPlugin extends SmbConnectorPlugin {
        public PartnerSmbPlugin() {
            setServers(Map.of("partner", SmbContainerSupport.demo()));
        }
    }

    @BeforeAll
    static void container() {
        SmbContainerSupport.ensureStarted();
    }

    @Test
    void bpmPlatformXmlCannotSetTheServersProperty() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(new SmbConnectorPlugin(), Map.of("servers", "partner")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngine() throws Exception {
        // what the container does with <plugin><class>...</class><properties>...</properties></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(PartnerSmbPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(plugin, Map.of("defaultServer", "partner"));

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("smb-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:smb-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            boolean exists = configuration.getCommandExecutorTxRequired().execute(context -> {
                try (SmbSession session =
                        SmbServerRegistry.current().server(null).open()) {
                    return session.exists("/");
                }
            });
            assertThat(exists).isTrue();
        } finally {
            engine.close();
            ((SmbConnectorPlugin) plugin).close();
        }
    }
}
