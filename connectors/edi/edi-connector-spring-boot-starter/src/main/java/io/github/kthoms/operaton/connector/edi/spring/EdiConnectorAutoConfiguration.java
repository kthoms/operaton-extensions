/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.spring;

import io.github.kthoms.operaton.connector.edi.EdiConnectorPlugin;
import io.github.kthoms.operaton.connector.edi.connector.EdiDelegate;
import io.github.kthoms.operaton.connector.edi.message.EdiService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link EdiConnectorPlugin} as a bean, configured from {@code operaton.extensions.connector.edi.*};
 * the Operaton Spring Boot starter adds every {@code ProcessEnginePlugin} bean to the engine. Also declares the
 * {@code edi} delegate bean ({@code operaton:delegateExpression="${edi}"}) and the
 * {@link EdiService}. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.connector.edi.enabled=false} to switch it off.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(EdiConnectorPlugin.class)
@ConditionalOnProperty(prefix = EdiConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(EdiConnectorProperties.class)
public class EdiConnectorAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public EdiConnectorPlugin ediPlugin(EdiConnectorProperties properties) {
        return properties.toPlugin();
    }

    /**
     * The delegate for {@code ${edi}}.
     *
     * @param plugin the plugin that holds the configuration
     * @return the delegate
     */
    @Bean(name = EdiConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = EdiConnectorPlugin.DELEGATE_BEAN)
    public EdiDelegate edi(EdiConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    /**
     * The service, for application code that generates or reads messages directly.
     *
     * @param plugin the plugin that holds the configuration
     * @return the service
     */
    @Bean
    @ConditionalOnMissingBean
    public EdiService ediService(EdiConnectorPlugin plugin) {
        return plugin.getService();
    }
}
