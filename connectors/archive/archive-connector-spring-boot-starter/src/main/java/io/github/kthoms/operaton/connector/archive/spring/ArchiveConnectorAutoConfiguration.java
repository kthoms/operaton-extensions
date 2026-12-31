/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.spring;

import io.github.kthoms.operaton.connector.archive.ArchivePlugin;
import io.github.kthoms.operaton.connector.archive.delegate.ArchiveCreateDelegate;
import io.github.kthoms.operaton.connector.archive.delegate.ArchiveExtractDelegate;
import io.github.kthoms.operaton.connector.archive.delegate.ArchiveListDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link ArchivePlugin} as a bean, configured from {@code operaton.extensions.connector.archive.*}; the
 * Operaton Spring Boot starter adds every {@code ProcessEnginePlugin} bean to the engine, and Spring closes the plugin
 * (its worker threads) with the context. Also registers the delegates {@code archiveCreate}, {@code archiveExtract}
 * and {@code archiveList} for {@code operaton:delegateExpression}. Active as soon as the starter is on the class path;
 * set {@code operaton.extensions.connector.archive.enabled=false} to switch it off.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(ArchivePlugin.class)
@ConditionalOnProperty(prefix = ArchiveConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ArchiveConnectorProperties.class)
public class ArchiveConnectorAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public ArchivePlugin archivePlugin(ArchiveConnectorProperties properties) {
        return properties.toPlugin();
    }

    /**
     * The {@code archive-create} delegate.
     *
     * @param plugin the plugin
     * @return the delegate
     */
    @Bean(name = ArchivePlugin.CREATE_BEAN)
    @ConditionalOnMissingBean(name = ArchivePlugin.CREATE_BEAN)
    public ArchiveCreateDelegate archiveCreate(ArchivePlugin plugin) {
        return plugin.getCreateDelegate();
    }

    /**
     * The {@code archive-extract} delegate.
     *
     * @param plugin the plugin
     * @return the delegate
     */
    @Bean(name = ArchivePlugin.EXTRACT_BEAN)
    @ConditionalOnMissingBean(name = ArchivePlugin.EXTRACT_BEAN)
    public ArchiveExtractDelegate archiveExtract(ArchivePlugin plugin) {
        return plugin.getExtractDelegate();
    }

    /**
     * The {@code archive-list} delegate.
     *
     * @param plugin the plugin
     * @return the delegate
     */
    @Bean(name = ArchivePlugin.LIST_BEAN)
    @ConditionalOnMissingBean(name = ArchivePlugin.LIST_BEAN)
    public ArchiveListDelegate archiveList(ArchivePlugin plugin) {
        return plugin.getListDelegate();
    }
}
