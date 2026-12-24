/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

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
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text, number and boolean
 * plugin properties, so the connections come from a subclass that the container instantiates by its class name, with the
 * credentials read from the environment there.
 */
class SharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class PartnerQueuePlugin extends AzureStorageQueueConnectorPlugin {
        public PartnerQueuePlugin() {
            setConnections(Map.of("partner", AzuriteSupport.config()));
        }
    }

    @BeforeAll
    static void container() {
        AzuriteSupport.ensureStarted();
    }

    @Test
    void bpmPlatformXmlCannotSetTheConnectionsProperty() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(
                        new AzureStorageQueueConnectorPlugin(), Map.of("connections", "partner")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngineWithoutProperties() throws Exception {
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(PartnerQueuePlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(plugin, Map.of("defaultConnection", "partner", "stringVariableLimit", "2000"));
        ((AzureStorageQueueConnectorPlugin) plugin).setAutoStartConsumers(false);

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("queue-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:queue-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            String queue = AzuriteSupport.newQueue();
            AzuriteSupport.admin(queue).sendMessage("shared");
            int count = configuration.getCommandExecutorTxRequired().execute(context -> {
                var connection = QueueConnectionRegistry.current().connection(null);
                return connection
                        .receive(queue, 5, java.time.Duration.ofSeconds(5))
                        .size();
            });
            assertThat(count).isEqualTo(1);
        } finally {
            engine.close();
            ((AzureStorageQueueConnectorPlugin) plugin).close();
        }
    }
}
