/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The plugin's lifecycle, the registry's defaults and the refusal of an invalid configuration at startup. */
class VaultConnectorPluginTest {

    private static VaultConnectionProperties connection() {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress("http://127.0.0.1:1");
        config.setToken("t");
        return config;
    }

    private static ProcessEngineConfigurationImpl engineConfiguration() {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("vault-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        return configuration;
    }

    @Test
    void anInvalidConfigurationStopsTheEngine() {
        VaultConnectionProperties broken = connection();
        broken.setKvMount("../sys");
        VaultConnectorPlugin plugin = new VaultConnectorPlugin();
        plugin.setConnections(Map.of("crm", broken));
        ProcessEngineConfigurationImpl configuration = engineConfiguration();
        configuration.getProcessEnginePlugins().add(plugin);

        assertThatThrownBy(configuration::buildProcessEngine)
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage("Vault connection 'crm': kv-mount must be a path of letters, digits, '_', '.' and '-'"
                        + " segments separated by '/', without a"
                        + " '.' or '..' segment");
    }

    @Test
    void noConnectionStopsTheEngine() {
        ProcessEngineConfigurationImpl configuration = engineConfiguration();
        configuration.getProcessEnginePlugins().add(new VaultConnectorPlugin());

        assertThatThrownBy(configuration::buildProcessEngine)
                .hasMessage("No Vault connection configured: define at least one under"
                        + " operaton.extensions.connector.vault.connections");
    }

    @Test
    void theRegistryIsFoundThroughTheEngineThatRunsTheCommand() {
        VaultConnectorPlugin plugin = new VaultConnectorPlugin();
        plugin.setConnections(Map.of("default", connection()));
        ProcessEngineConfigurationImpl configuration = engineConfiguration();
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            VaultRegistry found = configuration.getCommandExecutorTxRequired().execute((Command<VaultRegistry>)
                    c -> VaultRegistry.current());
            assertThat(found).isSameAs(plugin.getRegistry());
        } finally {
            engine.close();
            plugin.close();
            plugin.close();
        }
        assertThatThrownBy(() -> plugin.getRegistry().connection(null))
                .hasMessage("The Vault connection registry is closed");
    }

    @Test
    void withoutThePluginTheConnectorExplainsWhatIsMissing() {
        ProcessEngineConfigurationImpl configuration = engineConfiguration();
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThatThrownBy(
                            () -> configuration.getCommandExecutorTxRequired().execute((Command<VaultRegistry>)
                                    c -> VaultRegistry.current()))
                    .hasMessage("VaultConnectorPlugin is not registered with process engine '"
                            + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
        } finally {
            engine.close();
        }
        assertThatThrownBy(VaultRegistry::current)
                .hasMessage("No Vault connections: the vault connectors must run inside a process engine command");
    }

    @Test
    void aRegistryPassedInIsNotClosedByThePlugin() {
        VaultRegistry registry = new VaultRegistry(Map.of("default", connection()), null);
        VaultConnectorPlugin plugin = new VaultConnectorPlugin(registry);
        plugin.preInit(engineConfiguration());
        plugin.close();

        assertThat(plugin.getRegistry()).isSameAs(registry);
        assertThat(registry.connection(null).name()).isEqualTo("default");
        assertThatThrownBy(() -> new VaultConnectorPlugin().getRegistry())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The plugin was not initialised by a process engine yet");
    }

    @Test
    void theDefaultConnectionIsTheConfiguredOneThenDefaultThenTheOnlyOne() {
        Map<String, VaultConnectionProperties> two = new LinkedHashMap<>();
        two.put("a", connection());
        two.put("b", connection());
        assertThat(new VaultRegistry(two, "b").connection(" ").name()).isEqualTo("b");
        assertThat(new VaultRegistry(two, null).connection("a").name()).isEqualTo("a");
        assertThatThrownBy(() -> new VaultRegistry(two, null).connection(null))
                .hasMessage("No 'connection' given and no default Vault connection configured; configured"
                        + " connections: [a, b]");
        two.put("default", connection());
        assertThat(new VaultRegistry(two, null).connection(null).name()).isEqualTo("default");
        assertThat(new VaultRegistry(Map.of("only", connection()), "")
                        .connection(null)
                        .name())
                .isEqualTo("only");
        assertThatThrownBy(() -> new VaultRegistry(two, "c"))
                .hasMessage("The default Vault connection 'c' is not configured; configured: [a, b, default]");
        assertThatThrownBy(() -> new VaultRegistry(two, null)
                        .execute(
                                VaultOperation.HMAC,
                                inputs("connection", 7, "key", "k", "input", "x"),
                                (o, n, v) -> {}))
                .hasMessage("vault-hmac: input 'connection' must be text, was Integer");
        Map<String, VaultConnectionProperties> blank = new LinkedHashMap<>();
        blank.put(" ", connection());
        assertThatThrownBy(() -> new VaultRegistry(blank, null))
                .hasMessage("A Vault connection needs a non-blank name");
        Map<String, VaultConnectionProperties> none = new LinkedHashMap<>();
        none.put("x", null);
        assertThatThrownBy(() -> new VaultRegistry(none, null)).hasMessage("Vault connection 'x' has no configuration");
    }
}
