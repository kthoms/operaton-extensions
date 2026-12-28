/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.spring;

import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectionProperties;
import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectorException;
import io.github.kthoms.operaton.connector.neo4j.Neo4jDriverRegistry;
import io.github.kthoms.operaton.connector.neo4j.Neo4jPlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import org.neo4j.driver.Driver;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link Neo4jPlugin} as a bean, configured from {@code operaton.extensions.connector.neo4j.*}; the
 * Operaton Spring Boot starter adds every {@code ProcessEnginePlugin} bean to the engine. The connections live in a
 * {@link Neo4jDriverRegistry} bean that Spring closes on shutdown. Active as soon as the starter is on the classpath;
 * set {@code operaton.extensions.connector.neo4j.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(Neo4jPlugin.class)
@ConditionalOnProperty(prefix = Neo4jProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(Neo4jProperties.class)
public class Neo4jAutoConfiguration {

    /**
     * The named connections; a connection with a {@code bean-name} uses that {@code Driver} bean.
     *
     * @param properties the bound properties
     * @param beanFactory where the named {@code Driver} beans are looked up
     * @return the registry
     */
    @Bean
    @ConditionalOnMissingBean
    public Neo4jDriverRegistry neo4jDriverRegistry(Neo4jProperties properties, BeanFactory beanFactory) {
        Map<String, Driver> drivers = new LinkedHashMap<>();
        for (Map.Entry<String, Neo4jConnectionProperties> e :
                properties.getConnections().entrySet()) {
            String beanName = e.getValue().getBeanName();
            if (beanName != null && !beanName.isBlank()) {
                try {
                    drivers.put(e.getKey(), beanFactory.getBean(beanName, Driver.class));
                } catch (NoSuchBeanDefinitionException ex) {
                    throw new Neo4jConnectorException(
                            "Connection '" + e.getKey() + "': no Driver bean named '" + beanName
                                    + "' (operaton.extensions.connector.neo4j.connections." + e.getKey()
                                    + ".bean-name)",
                            ex);
                }
            }
        }
        return new Neo4jDriverRegistry(properties.getConnections(), drivers);
    }

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param registry the connections
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public Neo4jPlugin neo4jPlugin(Neo4jDriverRegistry registry) {
        return new Neo4jPlugin(registry);
    }
}
