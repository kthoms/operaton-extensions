/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.spring;

import io.github.kthoms.operaton.connector.a2a.A2aPlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link A2aPlugin} as a {@link ProcessEnginePlugin} bean, which the Operaton Spring Boot
 * starter adds to the engine. The connections come from {@link A2aConnectorProperties}. The Connect
 * plugin is registered by the Operaton starter when {@code operaton-engine-plugin-connect} is on the
 * class path.
 */
@AutoConfiguration(beforeName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(ProcessEnginePlugin.class)
@ConditionalOnProperty(prefix = A2aConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(A2aConnectorProperties.class)
public class A2aConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public A2aPlugin a2aPlugin(A2aConnectorProperties properties) {
        A2aPlugin plugin = new A2aPlugin();
        plugin.setConnections(properties.getConnections());
        plugin.setAllowedUrls(properties.getAllowedUrls());
        plugin.setDefaultWaitTimeout(properties.getDefaultWaitTimeout());
        plugin.setDefaultPollInterval(properties.getDefaultPollInterval());
        plugin.setCardCacheTtl(properties.getCardCacheTtl());
        plugin.setMaxResultChars(properties.getMaxResultChars());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        return plugin;
    }
}
