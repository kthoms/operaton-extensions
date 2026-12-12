/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.spring;

import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchClientRegistry;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectorPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the connections configured under {@code operaton.extensions.connector.elasticsearch.connections} with the
 * engine. The Operaton Spring Boot starter picks up every {@code ProcessEnginePlugin} bean.
 */
@AutoConfiguration
@ConditionalOnClass(ElasticsearchConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.elasticsearch", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ElasticsearchConnectorProperties.class)
public class ElasticsearchConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ElasticsearchClientRegistry elasticsearchClientRegistry(ElasticsearchConnectorProperties properties) {
        return new ElasticsearchClientRegistry(properties.getConnections());
    }

    @Bean
    @ConditionalOnMissingBean
    public ElasticsearchConnectorPlugin elasticsearchConnectorPlugin(ElasticsearchClientRegistry registry) {
        return new ElasticsearchConnectorPlugin(registry);
    }
}
