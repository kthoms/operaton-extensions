/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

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
class SftpSharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class PartnerSftpPlugin extends SftpConnectorPlugin {
        public PartnerSftpPlugin() {
            setServers(Map.of("partner", SftpContainerSupport.demo()));
        }
    }

    @BeforeAll
    static void container() {
        SftpContainerSupport.ensureStarted();
    }

    @Test
    void bpmPlatformXmlCannotSetTheServersProperty() {
        assertThatThrownBy(
                        () -> PropertyHelper.applyProperties(new SftpConnectorPlugin(), Map.of("servers", "partner")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngine() throws Exception {
        // what the container does with <plugin><class>...</class><properties>...</properties></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(PartnerSftpPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(plugin, Map.of("defaultServer", "partner"));

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("sftp-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:sftp-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            boolean exists = configuration.getCommandExecutorTxRequired().execute(context -> {
                try (SftpSession session =
                        SftpServerRegistry.current().server(null).open()) {
                    return session.exists("/data");
                }
            });
            assertThat(exists).isTrue();
        } finally {
            engine.close();
            ((SftpConnectorPlugin) plugin).close();
        }
    }
}
