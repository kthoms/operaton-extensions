/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.spring;

import io.github.kthoms.operaton.connector.couchdb.CouchDbClientRegistry;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectorPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the connections configured under {@code operaton.extensions.connector.couchdb.connections} with the
 * engine. The Operaton Spring Boot starter picks up every {@code ProcessEnginePlugin} bean.
 */
@AutoConfiguration
@ConditionalOnClass(CouchDbConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.couchdb", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(CouchDbConnectorProperties.class)
public class CouchDbConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CouchDbClientRegistry couchDbClientRegistry(CouchDbConnectorProperties properties) {
        return new CouchDbClientRegistry(properties.getConnections());
    }

    @Bean
    @ConditionalOnMissingBean
    public CouchDbConnectorPlugin couchDbConnectorPlugin(CouchDbClientRegistry registry) {
        return new CouchDbConnectorPlugin(registry);
    }
}
