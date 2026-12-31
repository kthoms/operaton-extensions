/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.rss.feed.Settings;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The plugin's settings: defaults, bounds at their edges, freezing, and an engine that refuses an invalid value. */
class PluginConfigurationTest {

    private static Settings settingsOf(Consumer<RssPlugin> configure) {
        RssPlugin plugin = new RssPlugin();
        configure.accept(plugin);
        return plugin.getService().settings();
    }

    private static void refused(Consumer<RssPlugin> configure, String message) {
        RssPlugin plugin = new RssPlugin();
        configure.accept(plugin);
        assertThatThrownBy(plugin::getService)
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(message);
    }

    @Test
    void theDefaultsAllowNoDownload() {
        assertThat(settingsOf(p -> {}))
                .isEqualTo(Settings.defaults())
                .isEqualTo(new Settings(
                        5L * 1024 * 1024,
                        1000,
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(30),
                        List.of(),
                        false,
                        2000));
    }

    @Test
    void everySetterReachesTheSettings() {
        Settings settings = settingsOf(p -> {
            p.setMaxFeedBytes(1024);
            p.setMaxEntries(50);
            p.setConnectTimeoutMillis(2000);
            p.setRequestTimeoutMillis(4000);
            p.setAllowedHosts(" Feeds.Example.org , *.regulator.example:8443");
            p.setAllowInsecureHttp(true);
            p.setStringVariableLimit(4000);
        });

        assertThat(settings)
                .isEqualTo(new Settings(
                        1024,
                        50,
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(4),
                        List.of("feeds.example.org", "*.regulator.example:8443"),
                        true,
                        4000));
    }

    @Test
    void theLimitsAreCheckedAtTheirEdges() {
        assertThat(settingsOf(p -> p.setMaxFeedBytes(1)).maxFeedBytes()).isEqualTo(1);
        assertThat(settingsOf(p -> p.setMaxFeedBytes(Settings.MAX_FEED_BYTES)).maxFeedBytes())
                .isEqualTo(268_435_456L);
        refused(p -> p.setMaxFeedBytes(0), "maxFeedBytes must be between 1 and 268435456, was 0");
        refused(p -> p.setMaxFeedBytes(-1), "maxFeedBytes must be between 1 and 268435456, was -1");
        refused(
                p -> p.setMaxFeedBytes(Settings.MAX_FEED_BYTES + 1),
                "maxFeedBytes must be between 1 and 268435456, was 268435457");

        assertThat(settingsOf(p -> p.setMaxEntries(1)).maxEntries()).isEqualTo(1);
        assertThat(settingsOf(p -> p.setMaxEntries(100_000)).maxEntries()).isEqualTo(100_000);
        refused(p -> p.setMaxEntries(0), "maxEntries must be between 1 and 100000, was 0");
        refused(p -> p.setMaxEntries(100_001), "maxEntries must be between 1 and 100000, was 100001");

        assertThat(settingsOf(p -> p.setRequestTimeoutMillis(600_000)).requestTimeout())
                .isEqualTo(Duration.ofMinutes(10));
        refused(
                p -> p.setRequestTimeoutMillis(0),
                "requestTimeout must be a duration between 1 millisecond and PT10M, was PT0S");
        refused(
                p -> p.setConnectTimeoutMillis(600_001),
                "connectTimeout must be a duration between 1 millisecond and PT10M, was PT10M0.001S");

        assertThat(settingsOf(p -> p.setStringVariableLimit(1)).stringVariableLimit())
                .isEqualTo(1);
        refused(
                p -> p.setStringVariableLimit(0),
                "string-variable-limit must be between 1 and 4000, was 0: the engine stores a string variable in ACT_RU_VARIABLE.TEXT_, 2000 characters on Oracle and 4000 on the other databases; no supported database stores more");
        assertThatThrownBy(() -> settingsOf(p -> p.setStringVariableLimit(4001)))
                .hasMessageStartingWith("string-variable-limit must be between 1 and 4000, was 4001");
        refused(
                p -> p.setAllowedHosts("feeds.example.org/path"),
                "allowedHosts entry 'feeds.example.org/path' is neither a host name nor '*.suffix', each with an optional ':port' (no scheme or path)");
    }

    @Test
    void theConfigurationIsFrozenOnceTheServiceExists() {
        RssPlugin plugin = new RssPlugin();
        plugin.getService();

        assertThatThrownBy(() -> plugin.setAllowedHosts("feeds.example.org"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("The RSS connector configuration is frozen after the engine started");
        assertThat(plugin.getService()).isSameAs(plugin.getService());
        assertThat(plugin.getDelegate()).isSameAs(plugin.getDelegate());
    }

    @Test
    void anEngineWithAnInvalidSettingDoesNotStart() {
        RssPlugin plugin = new RssPlugin();
        plugin.setMaxEntries(0);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setJdbcUrl("jdbc:h2:mem:rss-invalid;DB_CLOSE_DELAY=-1");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));

        assertThatThrownBy(() -> {
                    ProcessEngine engine = configuration.buildProcessEngine();
                    engine.close();
                })
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("maxEntries must be between 1 and 100000, was 0");
    }

    @Test
    void aPluginWithBpmPlatformStylePropertiesOnlyRunsAnEngine() {
        // the shared engine sets only text and primitive properties (bpm-platform.xml): no subclass is needed
        RssPlugin plugin = new RssPlugin();
        plugin.setAllowedHosts("feeds.example.org");
        plugin.setMaxFeedBytes(1_048_576L);
        plugin.setRequestTimeoutMillis(20_000L);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setJdbcUrl("jdbc:h2:mem:rss-shared;DB_CLOSE_DELAY=-1");
        configuration.setProcessEngineName("rss-shared");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(configuration.getBeans()).containsEntry(RssPlugin.DELEGATE_BEAN, plugin.getDelegate());
            assertThat(plugin.getService().settings().allowedHosts()).containsExactly("feeds.example.org");
        } finally {
            engine.close();
        }
    }
}
