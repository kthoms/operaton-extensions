/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.spring;

import io.github.kthoms.operaton.connector.solr.SolrPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link SolrPlugin} as a bean, configured from {@code
 * operaton.extensions.connector.solr.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.connector.solr.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(SolrPlugin.class)
@ConditionalOnProperty(prefix = SolrProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SolrProperties.class)
public class SolrAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public SolrPlugin solrPlugin(SolrProperties properties) {
        return properties.toPlugin();
    }
}
