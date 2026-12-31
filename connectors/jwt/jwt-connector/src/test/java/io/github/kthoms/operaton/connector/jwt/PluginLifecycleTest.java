/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * TEST-10: the plugin owns and closes the registry it created, never one it was given; close is
 * idempotent; a closed registry refuses calls; the registry is not available before the engine
 * initialised the plugin.
 */
class PluginLifecycleTest {

    private static JwtKeyConfig hmac() {
        JwtKeyConfig config = new JwtKeyConfig();
        config.setSecret(TestKeys.SECRET);
        config.setAlgorithms(List.of("HS256"));
        return config;
    }

    private static ProcessEngine build(String name, JwtPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration.buildProcessEngine();
    }

    private static Map<String, Object> sign(JwtKeyRegistry registry) {
        return registry.execute("sign", Map.of("claims", Map.of("sub", "s")), true);
    }

    @Test
    void theRegistryIsNotAvailableBeforeTheEngineInitialisedThePlugin() {
        JwtPlugin plugin = new JwtPlugin();
        assertThatThrownBy(plugin::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The plugin was not initialised by a process engine yet");
    }

    @Test
    void thePluginClosesTheRegistryItCreatedAndCloseIsIdempotent() {
        JwtPlugin plugin = new JwtPlugin();
        plugin.setKeys(Map.of("k", hmac()));
        ProcessEngine engine = build("jwt-lifecycle-owned", plugin);
        JwtKeyRegistry registry = plugin.getRegistry();
        assertThat(sign(registry)).containsKey("token");
        engine.close();

        plugin.close();
        assertThatCode(plugin::close).doesNotThrowAnyException();
        assertThatCode(registry::close).doesNotThrowAnyException();
        assertThatThrownBy(() -> sign(registry))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessage("The JWT key registry is closed");
    }

    @Test
    void aRegistryPassedInStaysOpenWhenThePluginCloses() {
        JwtKeyRegistry shared = new JwtKeyRegistry(Map.of("k", hmac()), null, 2000);
        JwtPlugin plugin = new JwtPlugin(shared);
        ProcessEngine engine = build("jwt-lifecycle-given", plugin);
        assertThat(plugin.getRegistry()).isSameAs(shared);
        engine.close();

        plugin.close();
        assertThat(sign(shared)).containsKey("token");
        shared.close();
    }

    @Test
    void theRegistryIsCreatedOnceAndKeepsTheConfigurationOfTheStart() {
        JwtPlugin plugin = new JwtPlugin();
        plugin.setKeys(Map.of("k", hmac()));
        ProcessEngine engine = build("jwt-lifecycle-snapshot", plugin);
        try {
            JwtKeyRegistry registry = plugin.getRegistry();
            plugin.setKeys(Map.of("other", hmac()));
            assertThat(plugin.getRegistry()).isSameAs(registry);
            assertThat(registry.names()).containsExactly("k");
        } finally {
            engine.close();
            plugin.close();
        }
    }
}
