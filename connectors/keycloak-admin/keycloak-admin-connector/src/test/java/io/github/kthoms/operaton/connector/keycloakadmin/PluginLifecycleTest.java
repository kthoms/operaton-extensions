/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * The plugin's lifecycle (CODE-5, TEST-10): it owns and closes the registry it built, leaves a registry passed in
 * to its owner, closes idempotently, refuses use before the engine initialised it and a second registration.
 */
class PluginLifecycleTest {

    private static KeycloakAdminConnectionConfig config() {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl("https://sso.example.org");
        config.setRealm("acme");
        config.setClientId("operaton");
        config.setClientSecret("test-secret-not-real");
        return config;
    }

    @Test
    void usingThePluginBeforeTheEngineInitialisedItFails() {
        assertThatThrownBy(() -> new KeycloakAdminPlugin().getRegistry())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The KeycloakAdminPlugin was not initialised by a process engine yet");
    }

    @Test
    void thePluginOwnsAndClosesTheRegistryItBuiltIdempotently() {
        KeycloakAdminPlugin plugin = new KeycloakAdminPlugin();
        plugin.setConnections(Map.of("hr", config()));
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        KeycloakAdminRegistry registry = plugin.getRegistry();
        assertThat(registry.connection("hr").realm()).isEqualTo("acme");

        plugin.close();
        plugin.close();

        assertThat(registry.isClosed()).isTrue();
        assertThatThrownBy(() -> registry.connection("hr"))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessage("The Keycloak connection registry is closed");
    }

    @Test
    void aRegistryPassedInStaysOpenWhenThePluginCloses() {
        KeycloakAdminRegistry registry = new KeycloakAdminRegistry(Map.of("hr", config()), null);
        KeycloakAdminPlugin plugin = new KeycloakAdminPlugin(registry);
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        plugin.close();

        assertThat(registry.isClosed()).isFalse();
        assertThat(plugin.getRegistry()).isSameAs(registry);
        registry.close();
        registry.close();
        assertThat(registry.isClosed()).isTrue();
    }

    @Test
    void aSecondRegistrationFails() {
        KeycloakAdminPlugin plugin = new KeycloakAdminPlugin();
        plugin.setConnections(Map.of("hr", config()));
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("This KeycloakAdminPlugin is already registered with a process engine");
    }

    @Test
    void aLimitThatDiffersFromThePassedInRegistryFails() {
        KeycloakAdminPlugin plugin =
                new KeycloakAdminPlugin(new KeycloakAdminRegistry(Map.of("hr", config()), null, 2000));
        plugin.setStringVariableLimit(4000);

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageStartingWith("The plugin's string-variable-limit 4000 differs from the limit 2000");
    }

    @Test
    void anEmptyConfigurationStopsTheEngineStart() {
        assertThatThrownBy(() -> new KeycloakAdminPlugin().preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageStartingWith("No Keycloak connection configured");
    }
}
