/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static io.github.kthoms.operaton.connector.vault.EngineSupport.outputs;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The shared-engine variant of the README (DOC-14): {@code bpm-platform.xml} cannot set the
 * connection map, so a subclass of the plugin builds it and is registered by its class name with no
 * properties, as {@code bpm-platform.xml} does.
 */
@Testcontainers
class SharedEnginePluginIT {

    @Container
    static VaultContainer vault = VaultContainer.vault();

    /** The subclass of the README, reading system properties where the README reads environment variables. */
    public static class KycVaultConnectorPlugin extends VaultConnectorPlugin {
        public KycVaultConnectorPlugin() {
            VaultConnectionProperties vaultConnection = new VaultConnectionProperties();
            vaultConnection.setAddress(System.getProperty("test.vault.addr"));
            vaultConnection.setToken(System.getProperty("test.vault.token"));
            setConnections(Map.of("default", vaultConnection));
        }
    }

    @Test
    void theSubclassRegisteredByClassNameServesTheConnectors() throws Exception {
        vault.withTransitKeys();
        System.setProperty("test.vault.addr", vault.address());
        System.setProperty("test.vault.token", VaultContainer.ROOT_TOKEN);
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(KycVaultConnectorPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            Processes.process("shared")
                    .connector("vault-hmac", inputs("key", "kyc", "input", "x"), outputs("h", "${hmac}"))
                    .deploy(engine);
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("shared");

            assertThat((String) engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("h")
                            .singleResult()
                            .getValue())
                    .startsWith("vault:v1:");
        } finally {
            engine.close();
            ((KycVaultConnectorPlugin) plugin).close();
            System.clearProperty("test.vault.addr");
            System.clearProperty("test.vault.token");
        }
    }
}
