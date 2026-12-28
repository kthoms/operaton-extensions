/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.spring;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link InfluxdbPlugin} as a bean, configured from {@code
 * operaton.extensions.connector.influxdb.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.connector.influxdb.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(InfluxdbPlugin.class)
@ConditionalOnProperty(prefix = InfluxdbProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(InfluxdbProperties.class)
public class InfluxdbAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public InfluxdbPlugin influxdbPlugin(InfluxdbProperties properties) {
        return properties.toPlugin();
    }
}
