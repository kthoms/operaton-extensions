/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.spring;

import io.github.kthoms.operaton.connector.pagerduty.PagerDutyPlugin;
import io.github.kthoms.operaton.connector.pagerduty.PagerDutyRegistry;
import io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the PagerDuty service configuration from {@code
 * operaton.extensions.connector.pagerduty.*}, the engine plugin that hands it to the {@code
 * pagerduty} connector, and the delegate bean {@code pagerDutyDelegate}. Active as soon as the
 * starter is on the classpath; invalid or missing configuration stops the application at startup.
 * Set {@code operaton.extensions.connector.pagerduty.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(PagerDutyPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.pagerduty", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(PagerDutyProperties.class)
public class PagerDutyAutoConfiguration {

    /**
     * The registry, validated at startup.
     *
     * @param properties the bound properties
     * @return the registry
     */
    @Bean
    @ConditionalOnMissingBean
    public PagerDutyRegistry pagerDutyRegistry(PagerDutyProperties properties) {
        return new PagerDutyRegistry(properties.toConfig());
    }

    /**
     * The engine plugin that hands the registry to the {@code pagerduty} connector.
     *
     * @param registry the registry
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public PagerDutyPlugin pagerDutyPlugin(PagerDutyRegistry registry) {
        return new PagerDutyPlugin(registry);
    }

    /**
     * The delegate for service tasks.
     *
     * @param registry the registry
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public PagerDutyDelegate pagerDutyDelegate(PagerDutyRegistry registry) {
        return new PagerDutyDelegate(registry);
    }
}
