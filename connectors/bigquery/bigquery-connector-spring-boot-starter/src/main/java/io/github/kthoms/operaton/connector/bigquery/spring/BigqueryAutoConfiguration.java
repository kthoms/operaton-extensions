/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.spring;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import io.github.kthoms.operaton.connector.bigquery.BigqueryPlugin;
import io.github.kthoms.operaton.connector.bigquery.delegate.BigqueryInsertDelegate;
import io.github.kthoms.operaton.connector.bigquery.delegate.BigqueryLoadDelegate;
import io.github.kthoms.operaton.connector.bigquery.delegate.BigqueryQueryDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the BigQuery connections from {@code operaton.extensions.connector.bigquery.*}, the engine plugin that
 * hands them to the connectors, and the delegate beans {@code bigqueryQueryDelegate}, {@code
 * bigqueryInsertDelegate} and {@code bigqueryLoadDelegate}. Active whenever the starter is on the classpath: without
 * at least one connection, or with an invalid one, the application refuses to start. Set {@code
 * operaton.extensions.connector.bigquery.enabled=false} to keep the jar without connections.
 */
@AutoConfiguration
@ConditionalOnClass(BigqueryPlugin.class)
@ConditionalOnProperty(prefix = BigqueryProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(BigqueryProperties.class)
public class BigqueryAutoConfiguration {

    /**
     * The validated connections.
     *
     * @param properties the bound properties
     * @return the registry; closed with the application context
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public BigqueryConnectionRegistry bigqueryConnectionRegistry(BigqueryProperties properties) {
        return new BigqueryConnectionRegistry(
                properties.getConnections(), properties.getDefaultConnection(), properties.getStringVariableLimit());
    }

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param registry the connections
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public BigqueryPlugin bigqueryPlugin(BigqueryConnectionRegistry registry) {
        return new BigqueryPlugin(registry);
    }

    /**
     * Delegate bean of {@code bigquery-query}.
     *
     * @param registry the connections
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public BigqueryQueryDelegate bigqueryQueryDelegate(BigqueryConnectionRegistry registry) {
        return new BigqueryQueryDelegate(registry);
    }

    /**
     * Delegate bean of {@code bigquery-insert}.
     *
     * @param registry the connections
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public BigqueryInsertDelegate bigqueryInsertDelegate(BigqueryConnectionRegistry registry) {
        return new BigqueryInsertDelegate(registry);
    }

    /**
     * Delegate bean of {@code bigquery-load}.
     *
     * @param registry the connections
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public BigqueryLoadDelegate bigqueryLoadDelegate(BigqueryConnectionRegistry registry) {
        return new BigqueryLoadDelegate(registry);
    }
}
