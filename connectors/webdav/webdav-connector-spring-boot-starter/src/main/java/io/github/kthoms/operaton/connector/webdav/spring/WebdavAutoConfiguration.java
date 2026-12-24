/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.spring;

import io.github.kthoms.operaton.connector.webdav.WebdavPlugin;
import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavCopyDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavDeleteDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavGetDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavListDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavMkcolDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavMoveDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavPutDelegate;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the WebDAV servers from {@code operaton.extensions.connector.webdav.*}, the engine plugin
 * that hands them to the connectors, the delegate beans ({@code webdavPutDelegate}, {@code
 * webdavGetDelegate}, {@code webdavListDelegate}, {@code webdavMoveDelegate}, {@code webdavCopyDelegate},
 * {@code webdavDeleteDelegate}, {@code webdavMkcolDelegate}) and the inbound pollers. Invalid configuration stops the application
 * at startup.
 */
@AutoConfiguration
@ConditionalOnClass(WebdavPlugin.class)
@ConditionalOnProperty(prefix = WebdavProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(WebdavProperties.class)
public class WebdavAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public WebdavServerRegistry webdavServerRegistry(WebdavProperties properties) {
        return new WebdavServerRegistry(
                properties.getServers(), properties.getDefaultServer(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavPlugin webdavPlugin(WebdavServerRegistry registry) {
        return new WebdavPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavPutDelegate webdavPutDelegate(WebdavServerRegistry registry) {
        return new WebdavPutDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavGetDelegate webdavGetDelegate(WebdavServerRegistry registry) {
        return new WebdavGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavListDelegate webdavListDelegate(WebdavServerRegistry registry) {
        return new WebdavListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavCopyDelegate webdavCopyDelegate(WebdavServerRegistry registry) {
        return new WebdavCopyDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavMoveDelegate webdavMoveDelegate(WebdavServerRegistry registry) {
        return new WebdavMoveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavDeleteDelegate webdavDeleteDelegate(WebdavServerRegistry registry) {
        return new WebdavDeleteDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavMkcolDelegate webdavMkcolDelegate(WebdavServerRegistry registry) {
        return new WebdavMkcolDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebdavInboundPollers webdavInboundPollers(
            WebdavServerRegistry registry, WebdavProperties properties, RuntimeService runtimeService) {
        return new WebdavInboundPollers(registry, properties, runtimeService);
    }
}
