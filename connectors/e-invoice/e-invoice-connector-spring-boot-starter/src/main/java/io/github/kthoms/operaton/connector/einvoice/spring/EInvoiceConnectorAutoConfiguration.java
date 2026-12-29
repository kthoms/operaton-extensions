/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.spring;

import io.github.kthoms.operaton.connector.einvoice.EInvoiceConnectorPlugin;
import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceDelegate;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link EInvoiceConnectorPlugin} as a bean, configured from {@code operaton.extensions.connector.e-invoice.*};
 * the Operaton Spring Boot starter adds every {@code ProcessEnginePlugin} bean to the engine. Also declares the
 * {@code einvoice} delegate bean ({@code operaton:delegateExpression="${einvoice}"}) and the
 * {@link EInvoiceService}. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.connector.e-invoice.enabled=false} to switch it off.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(EInvoiceConnectorPlugin.class)
@ConditionalOnProperty(prefix = EInvoiceConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(EInvoiceConnectorProperties.class)
public class EInvoiceConnectorAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public EInvoiceConnectorPlugin einvoicePlugin(EInvoiceConnectorProperties properties) {
        return properties.toPlugin();
    }

    /**
     * The delegate for {@code ${einvoice}}.
     *
     * @param plugin the plugin that holds the configuration
     * @return the delegate
     */
    @Bean(name = EInvoiceConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = EInvoiceConnectorPlugin.DELEGATE_BEAN)
    public EInvoiceDelegate einvoice(EInvoiceConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    /**
     * The service, for application code that reads, creates and validates invoices directly.
     *
     * @param plugin the plugin that holds the configuration
     * @return the service; the plugin owns it and closes it, so Spring does not infer {@code close()} as destroy method
     *     (that would stop the parse threads before the engine and its job executor stop)
     */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    public EInvoiceService einvoiceService(EInvoiceConnectorPlugin plugin) {
        return plugin.getService();
    }
}
