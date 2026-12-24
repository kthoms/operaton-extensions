/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** A plugin instance that is registered with a second engine after {@code close()} gets working servers. */
class FtpConnectorPluginLifecycleTest {

    private static FtpServerConfig config() {
        FtpTestSupport.ensureStarted();
        return FtpTestSupport.demo();
    }

    @Test
    void aPluginReusedAfterCloseBuildsNewServers() {
        FtpConnectorPlugin plugin = new FtpConnectorPlugin();
        plugin.setServers(Map.of("demo", config()));
        var configuration = new StandaloneInMemProcessEngineConfiguration();

        plugin.preInit(configuration);
        FtpServerRegistry first = plugin.getRegistry();
        try (FtpSession session = first.server("demo").open()) {
            assertThat(session.exists("/data")).isTrue();
        }
        plugin.close();
        assertThat(first.isClosed()).isTrue();
        assertThatThrownBy(() -> first.server("demo")).hasMessageContaining("closed");

        plugin.preInit(configuration);
        FtpServerRegistry second = plugin.getRegistry();
        assertThat(second).isNotSameAs(first);
        try (FtpSession session = second.server("demo").open()) {
            assertThat(session.exists("/data")).isTrue();
        }
        plugin.close();
    }

    @Test
    void aClosedRegistryThatWasPassedInStopsTheEngineStartup() {
        FtpServerRegistry registry = new FtpServerRegistry(Map.of("demo", config()), "demo");
        registry.close();
        FtpConnectorPlugin plugin = new FtpConnectorPlugin(registry);
        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining("is closed");
    }

    @Test
    void aRegistryThatWasPassedInIsNotClosedByThePlugin() {
        FtpServerRegistry registry = new FtpServerRegistry(Map.of("demo", config()), "demo");
        FtpConnectorPlugin plugin = new FtpConnectorPlugin(registry);
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        plugin.close();
        assertThat(registry.isClosed()).isFalse();
        registry.close();
    }
}
