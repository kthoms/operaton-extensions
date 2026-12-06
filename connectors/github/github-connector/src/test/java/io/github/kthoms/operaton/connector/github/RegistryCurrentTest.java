/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.interceptor.Command;

/**
 * {@link GithubAccountRegistry#current()} on every declared Operaton minor: outside a command the engine
 * answers differently (2.0 and 2.1 return {@code null}, 2.2 throws {@link IllegalStateException}), and inside
 * one the plugin is found directly or inside the composite plugin that Spring Boot wraps plugins in.
 */
class RegistryCurrentTest {

    private static ProcessEngine engine(ProcessEnginePlugin... plugins) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("registry-current-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(plugins));
        return configuration.buildProcessEngine();
    }

    private static <T> T inCommand(ProcessEngine engine, Command<T> command) {
        return ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .getCommandExecutorTxRequired()
                .execute(command);
    }

    private static GithubConnectorPlugin plugin() {
        GithubConnectorPlugin plugin = new GithubConnectorPlugin();
        plugin.setAccounts(Map.of("main", GithubStub.token()));
        return plugin;
    }

    @Test
    void outsideACommandItFailsLoudlyWhateverTheEngineVersionDoes() {
        assertThatThrownBy(GithubAccountRegistry::current)
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("must run inside a process engine command");
    }

    @Test
    void withoutThePluginItNamesTheEngineAndTheFix() {
        ProcessEngine engine = engine();
        try {
            assertThatThrownBy(() -> inCommand(engine, c -> GithubAccountRegistry.current()))
                    .isInstanceOf(GithubException.class)
                    .hasMessageContaining("GithubConnectorPlugin is not registered with process engine")
                    .hasMessageContaining(engine.getName());
        } finally {
            engine.close();
        }
    }

    @Test
    void itFindsThePluginRegisteredDirectly() {
        GithubConnectorPlugin plugin = plugin();
        ProcessEngine engine = engine(plugin);
        try {
            GithubAccountRegistry found = inCommand(engine, c -> GithubAccountRegistry.current());
            assertThat(found).isSameAs(plugin.getRegistry());
            assertThat(found.account(null).account()).isEqualTo("main");
        } finally {
            engine.close();
        }
    }

    @Test
    void itFindsThePluginInsideACompositePlugin() {
        GithubConnectorPlugin plugin = plugin();
        ProcessEngine engine = engine(new CompositeProcessEnginePlugin(plugin));
        try {
            GithubAccountRegistry found = inCommand(engine, c -> GithubAccountRegistry.current());
            assertThat(found).isSameAs(plugin.getRegistry());
        } finally {
            engine.close();
        }
    }

    @Test
    void thePluginRefusesToServeBeforeTheEngineInitialisedIt() {
        assertThatThrownBy(() -> new GithubConnectorPlugin().getRegistry())
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("was not initialised by a process engine yet");
    }
}
