/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.spring;

import io.github.kthoms.operaton.connector.rss.RssPlugin;
import io.github.kthoms.operaton.connector.rss.delegate.RssDelegate;
import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the RSS and Atom Feeds connector: the {@link RssPlugin} (a process engine plugin, picked up by the
 * Operaton starter), the {@code rss} delegate bean and the {@link FeedService}, from {@code
 * operaton.extensions.connector.rss.*}. Switched off with {@code operaton.extensions.connector.rss.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(RssPlugin.class)
@ConditionalOnProperty(prefix = RssProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(RssProperties.class)
public class RssAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public RssPlugin rssPlugin(RssProperties properties) {
        RssPlugin plugin = properties.toPlugin();
        // Spring resolves ${rss} from the context
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    /**
     * The delegate for {@code operaton:delegateExpression="${rss}"}; a bean named {@code rss} of the application's own
     * replaces it.
     *
     * @param plugin the plugin
     * @return the delegate
     */
    @Bean(name = RssPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = RssPlugin.DELEGATE_BEAN)
    public RssDelegate rss(RssPlugin plugin) {
        return plugin.getDelegate();
    }

    /**
     * The feed service, for reading feeds from Java code with the same settings.
     *
     * @param plugin the plugin
     * @return the service
     */
    @Bean
    @ConditionalOnMissingBean
    public FeedService rssFeedService(RssPlugin plugin) {
        return plugin.getService();
    }
}
