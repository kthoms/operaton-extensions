/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** CFG-7: a limit set on a plugin that was given a ready registry is refused at startup, not ignored. */
class SshConnectorPluginLimitTest {

    private static SshServerConfig unreachable() {
        SshServerConfig config = new SshServerConfig();
        config.setHost("unreachable.invalid");
        config.setUsername("u");
        config.setPassword("p");
        config.setHostKeyFingerprint("SHA256:nFc1IDLkUNJYCtbPpd3+B5bJY7u/7b1IeVn6MSpf6aU");
        config.setConnectTimeout(Duration.ofSeconds(5));
        return config;
    }

    @Test
    void aLimitThatDiffersFromTheReadyRegistrysIsRefusedAtStartup() {
        try (SshServerRegistry registry = new SshServerRegistry(Map.of("main", unreachable()), null, 3000)) {
            SshConnectorPlugin plugin = new SshConnectorPlugin(registry);
            plugin.setStringVariableLimit(1000);

            assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("string-variable-limit 1000 was set on the plugin")
                    .hasMessageContaining("ready registry with string-variable-limit 3000");
        }
    }

    @Test
    void aLimitThatEqualsTheReadyRegistrysOrNoLimitAtAllStarts() {
        try (SshServerRegistry registry = new SshServerRegistry(Map.of("main", unreachable()), null, 3000)) {
            SshConnectorPlugin same = new SshConnectorPlugin(registry);
            same.setStringVariableLimit(3000);
            assertThatCode(() -> same.preInit(new StandaloneInMemProcessEngineConfiguration()))
                    .doesNotThrowAnyException();

            SshConnectorPlugin unset = new SshConnectorPlugin(registry);
            assertThatCode(() -> unset.preInit(new StandaloneInMemProcessEngineConfiguration()))
                    .doesNotThrowAnyException();
            assertThat(registry.stringVariableLimit()).isEqualTo(3000);
        }
    }

    @Test
    void aPluginThatBuildsItsOwnRegistryUsesTheLimitItWasGiven() {
        SshConnectorPlugin plugin = new SshConnectorPlugin();
        plugin.setServers(Map.of("main", unreachable()));
        plugin.setStringVariableLimit(1234);
        try {
            plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(1234);
        } finally {
            plugin.close();
        }
    }
}
