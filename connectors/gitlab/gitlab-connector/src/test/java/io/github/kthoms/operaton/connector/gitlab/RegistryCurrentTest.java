/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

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
 * {@link GitlabAccountRegistry#current()} on every declared Operaton minor: outside a command the engine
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

    private static GitlabConnectorPlugin plugin() {
        GitlabConnectorPlugin plugin = new GitlabConnectorPlugin();
        plugin.setAccounts(Map.of("main", GitlabStub.token()));
        return plugin;
    }

    @Test
    void outsideACommandItFailsLoudlyWhateverTheEngineVersionDoes() {
        assertThatThrownBy(GitlabAccountRegistry::current)
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("must run inside a process engine command");
    }

    @Test
    void withoutThePluginItNamesTheEngineAndTheFix() {
        ProcessEngine engine = engine();
        try {
            assertThatThrownBy(() -> inCommand(engine, c -> GitlabAccountRegistry.current()))
                    .isInstanceOf(GitlabException.class)
                    .hasMessageContaining("GitlabConnectorPlugin is not registered with process engine")
                    .hasMessageContaining(engine.getName());
        } finally {
            engine.close();
        }
    }

    @Test
    void itFindsThePluginRegisteredDirectly() {
        GitlabConnectorPlugin plugin = plugin();
        ProcessEngine engine = engine(plugin);
        try {
            GitlabAccountRegistry found = inCommand(engine, c -> GitlabAccountRegistry.current());
            assertThat(found).isSameAs(plugin.getRegistry());
            assertThat(found.account(null).account()).isEqualTo("main");
        } finally {
            engine.close();
        }
    }

    @Test
    void itFindsThePluginInsideACompositePlugin() {
        GitlabConnectorPlugin plugin = plugin();
        ProcessEngine engine = engine(new CompositeProcessEnginePlugin(plugin));
        try {
            GitlabAccountRegistry found = inCommand(engine, c -> GitlabAccountRegistry.current());
            assertThat(found).isSameAs(plugin.getRegistry());
        } finally {
            engine.close();
        }
    }

    @Test
    void thePluginRefusesToServeBeforeTheEngineInitialisedIt() {
        assertThatThrownBy(() -> new GitlabConnectorPlugin().getRegistry())
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("was not initialised by a process engine yet");
    }
}
