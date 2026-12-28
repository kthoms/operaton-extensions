/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.spring;

import io.github.kthoms.operaton.connector.graphql.GraphqlPlugin;
import io.github.kthoms.operaton.connector.graphql.GraphqlRegistry;
import io.github.kthoms.operaton.connector.graphql.delegate.GraphqlDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the GraphQL endpoints from {@code operaton.extensions.connector.graphql.*}, the engine
 * plugin that hands them to the {@code graphql} connector, and the delegate bean {@code
 * graphqlDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.graphql.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(GraphqlPlugin.class)
@ConditionalOnProperty(prefix = GraphqlProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GraphqlProperties.class)
public class GraphqlAutoConfiguration {

    /**
     * The validated endpoints; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the registry, closed with the application context
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public GraphqlRegistry graphqlRegistry(GraphqlProperties properties) {
        return new GraphqlRegistry(properties.getEndpoints(), properties.getDefaultEndpoint());
    }

    /**
     * The engine plugin; the Operaton Spring Boot starter adds every {@code ProcessEnginePlugin} bean to the engine.
     *
     * @param registry the endpoints
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public GraphqlPlugin graphqlPlugin(GraphqlRegistry registry) {
        return new GraphqlPlugin(registry);
    }

    /**
     * The delegate for service tasks with {@code operaton:delegateExpression="${graphqlDelegate}"}.
     *
     * @param registry the endpoints
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public GraphqlDelegate graphqlDelegate(GraphqlRegistry registry) {
        return new GraphqlDelegate(registry);
    }
}
