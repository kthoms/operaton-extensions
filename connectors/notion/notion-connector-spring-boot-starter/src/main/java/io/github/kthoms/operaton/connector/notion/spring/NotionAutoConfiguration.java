/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.spring;

import io.github.kthoms.operaton.connector.notion.NotionPlugin;
import io.github.kthoms.operaton.connector.notion.NotionRegistry;
import io.github.kthoms.operaton.connector.notion.delegate.NotionDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Notion workspaces from {@code operaton.extensions.connector.notion.*}, the engine
 * plugin that hands them to the {@code notion} connector, and the delegate bean {@code
 * notionDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.notion.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(NotionPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.notion", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(NotionProperties.class)
public class NotionAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public NotionRegistry notionRegistry(NotionProperties properties) {
        return new NotionRegistry(properties.getWorkspaces(), properties.getDefaultWorkspace());
    }

    @Bean
    @ConditionalOnMissingBean
    public NotionPlugin notionPlugin(NotionRegistry registry) {
        return new NotionPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public NotionDelegate notionDelegate(NotionRegistry registry) {
        return new NotionDelegate(registry);
    }
}
