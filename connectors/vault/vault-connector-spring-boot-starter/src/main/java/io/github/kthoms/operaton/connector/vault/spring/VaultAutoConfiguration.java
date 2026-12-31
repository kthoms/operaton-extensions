/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.spring;

import io.github.kthoms.operaton.connector.vault.VaultConnectorPlugin;
import io.github.kthoms.operaton.connector.vault.VaultRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Vault connections from {@code operaton.extensions.connector.vault.*} and the engine
 * plugin that hands them to the {@code vault-*} connectors; the Operaton Spring Boot starter adds
 * every {@code ProcessEnginePlugin} bean to the engine. Active as soon as the starter is on the
 * classpath; an invalid or missing connection stops the application at startup. Set {@code
 * operaton.extensions.connector.vault.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(VaultConnectorPlugin.class)
@ConditionalOnProperty(prefix = VaultProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(VaultProperties.class)
public class VaultAutoConfiguration {

    /**
     * The validated connections; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the registry, closed with the application context
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public VaultRegistry vaultRegistry(VaultProperties properties) {
        return new VaultRegistry(properties.getConnections(), properties.getDefaultConnection());
    }

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param registry the connections
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public VaultConnectorPlugin vaultConnectorPlugin(VaultRegistry registry) {
        return new VaultConnectorPlugin(registry);
    }
}
