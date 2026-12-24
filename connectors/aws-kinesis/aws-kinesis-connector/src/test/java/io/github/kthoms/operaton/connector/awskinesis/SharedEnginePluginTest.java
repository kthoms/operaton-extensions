/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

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

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text, number and boolean
 * plugin properties, so the connections come from a subclass that the container instantiates by its class name.
 */
class SharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class PartnerKinesisPlugin extends AwsKinesisConnectorPlugin {
        public PartnerKinesisPlugin() {
            AwsConnectionConfig config = new AwsConnectionConfig();
            config.setRegion("eu-central-1");
            config.setAccessKey(System.getenv().getOrDefault("TEST_UNSET_ACCESS", "test"));
            config.setSecretKey(System.getenv().getOrDefault("TEST_UNSET_SECRET", "test"));
            setConnections(Map.of("partner", config));
        }
    }

    @Test
    void bpmPlatformXmlCannotSetTheConnectionsProperty() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(
                        new AwsKinesisConnectorPlugin(), Map.of("connections", "partner")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngine() throws Exception {
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(PartnerKinesisPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        // plain properties the XML can set
        PropertyHelper.applyProperties(plugin, Map.of("defaultConnection", "partner", "stringVariableLimit", "4000"));

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("kinesis-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:kinesis-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            AwsConnectionRegistry registry =
                    configuration.getCommandExecutorTxRequired().execute(context -> AwsConnectionRegistry.current());
            assertThat(registry.stringVariableLimit()).isEqualTo(4000);
            assertThat(registry.connection(null).name()).isEqualTo("partner");
        } finally {
            engine.close();
            ((AwsKinesisConnectorPlugin) plugin).close();
        }
    }
}
