/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring.boot;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link FluxnovaBridgePlugin} as a bean, configured from {@code
 * operaton.extensions.plugin.fluxnova-bridge.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.plugin.fluxnova-bridge.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(FluxnovaBridgePlugin.class)
@ConditionalOnProperty(prefix = FluxnovaBridgeProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(FluxnovaBridgeProperties.class)
public class FluxnovaBridgeAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public FluxnovaBridgePlugin fluxnovaBridgePlugin(FluxnovaBridgeProperties properties) {
        return properties.toPlugin();
    }
}
