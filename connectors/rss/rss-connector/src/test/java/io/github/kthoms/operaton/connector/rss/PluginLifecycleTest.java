/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import io.github.kthoms.operaton.connector.rss.feed.FetchRequest;
import io.github.kthoms.operaton.connector.rss.feed.Settings;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * TEST-10: the plugin owns and closes the service (and the HTTP client threads) it created, closing is idempotent, a
 * closed plugin refuses use, and a service the application created itself is not affected.
 */
class PluginLifecycleTest {

    @Test
    void closingThePluginClosesTheServiceItCreated() {
        RssPlugin plugin = new RssPlugin();
        plugin.setAllowedHosts("feeds.example.org");
        FeedService service = plugin.getService();

        plugin.close();

        assertThat(service.isClosed()).isTrue();
        assertThatThrownBy(() -> service.fetch(FetchRequest.of("https://feeds.example.org/feed.xml")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The feed service is closed: its plugin or owner closed it");
    }

    @Test
    void closeIsIdempotentAndAClosedPluginRefusesUse() {
        RssPlugin plugin = new RssPlugin();
        plugin.getService();

        plugin.close();

        assertThatCode(plugin::close).doesNotThrowAnyException();
        assertThatThrownBy(plugin::getService)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The RSS connector plugin is closed");
        assertThatThrownBy(plugin::getDelegate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The RSS connector plugin is closed");
    }

    @Test
    void aPluginThatNeverCreatedItsServiceClosesWithoutCreatingOne() {
        RssPlugin plugin = new RssPlugin();

        assertThatCode(plugin::close).doesNotThrowAnyException();
        assertThatThrownBy(plugin::getService).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aServiceTheApplicationCreatedIsNotClosedByThePlugin() {
        RssPlugin plugin = new RssPlugin();
        plugin.getService();
        FeedService own = new FeedService(Settings.defaults());

        plugin.close();

        assertThat(own.isClosed()).isFalse();
        own.close();
        assertThat(own.isClosed()).isTrue();
        assertThatCode(own::close).doesNotThrowAnyException();
    }

    @Test
    void thePluginIsClosedAfterItsEngine() {
        RssPlugin plugin = new RssPlugin();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("rss-lifecycle");
        configuration.setJdbcUrl("jdbc:h2:mem:rss-lifecycle;DB_CLOSE_DELAY=-1");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
        ProcessEngine engine = configuration.buildProcessEngine();
        FeedService service = plugin.getService();
        assertThat(configuration.getBeans()).containsEntry(RssPlugin.DELEGATE_BEAN, plugin.getDelegate());

        engine.close();
        assertThat(service.isClosed()).isFalse();
        plugin.close();
        assertThat(service.isClosed()).isTrue();
    }
}
