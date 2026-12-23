/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.spring;

import io.github.kthoms.operaton.connector.iso20022.Iso20022ConnectorPlugin;
import io.github.kthoms.operaton.connector.iso20022.connector.Iso20022Delegate;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022Service;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link Iso20022ConnectorPlugin} as a bean, configured from {@code operaton.extensions.connector.iso20022.*};
 * the Operaton Spring Boot starter adds every {@code ProcessEnginePlugin} bean to the engine. Also declares the
 * {@code iso20022} delegate bean ({@code operaton:delegateExpression="${iso20022}"}) and the
 * {@link Iso20022Service}. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.connector.iso20022.enabled=false} to switch it off.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(Iso20022ConnectorPlugin.class)
@ConditionalOnProperty(prefix = Iso20022ConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(Iso20022ConnectorProperties.class)
public class Iso20022ConnectorAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public Iso20022ConnectorPlugin iso20022Plugin(Iso20022ConnectorProperties properties) {
        return properties.toPlugin();
    }

    /**
     * The delegate for {@code ${iso20022}}.
     *
     * @param plugin the plugin that holds the configuration
     * @return the delegate
     */
    @Bean(name = Iso20022ConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = Iso20022ConnectorPlugin.DELEGATE_BEAN)
    public Iso20022Delegate iso20022(Iso20022ConnectorPlugin plugin) {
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
    public Iso20022Service iso20022Service(Iso20022ConnectorPlugin plugin) {
        return plugin.getService();
    }
}
