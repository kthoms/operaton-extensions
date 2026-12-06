/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.spring;

import io.github.kthoms.operaton.connector.opensearch.OpenSearchClientRegistry;
import io.github.kthoms.operaton.connector.opensearch.OpenSearchConnectorPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the connections configured under {@code operaton.extensions.connector.opensearch.connections} with the
 * engine. The Operaton Spring Boot starter picks up every {@code ProcessEnginePlugin} bean.
 */
@AutoConfiguration
@ConditionalOnClass(OpenSearchConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.opensearch", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(OpenSearchConnectorProperties.class)
public class OpenSearchConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OpenSearchClientRegistry openSearchClientRegistry(OpenSearchConnectorProperties properties) {
        return new OpenSearchClientRegistry(properties.getConnections());
    }

    @Bean
    @ConditionalOnMissingBean
    public OpenSearchConnectorPlugin openSearchConnectorPlugin(OpenSearchClientRegistry registry) {
        return new OpenSearchConnectorPlugin(registry);
    }
}
