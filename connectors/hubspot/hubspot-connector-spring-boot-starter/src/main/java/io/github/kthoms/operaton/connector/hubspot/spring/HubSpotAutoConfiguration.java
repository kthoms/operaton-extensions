/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.spring;

import io.github.kthoms.operaton.connector.hubspot.HubSpotPlugin;
import io.github.kthoms.operaton.connector.hubspot.HubSpotRegistry;
import io.github.kthoms.operaton.connector.hubspot.delegate.HubSpotDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the HubSpot accounts from {@code operaton.extensions.connector.hubspot.*}, the engine
 * plugin that hands them to the {@code hubspot} connector, and the delegate bean {@code
 * hubspotDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.hubspot.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(HubSpotPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.hubspot", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(HubSpotProperties.class)
public class HubSpotAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public HubSpotRegistry hubspotRegistry(HubSpotProperties properties) {
        return new HubSpotRegistry(properties.getAccounts(), properties.getDefaultAccount());
    }

    @Bean
    @ConditionalOnMissingBean
    public HubSpotPlugin hubspotPlugin(HubSpotRegistry registry) {
        return new HubSpotPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public HubSpotDelegate hubspotDelegate(HubSpotRegistry registry) {
        return new HubSpotDelegate(registry);
    }
}
