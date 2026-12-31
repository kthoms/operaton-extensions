/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.spring;

import io.github.kthoms.operaton.connector.airtable.AirtablePlugin;
import io.github.kthoms.operaton.connector.airtable.AirtableRegistry;
import io.github.kthoms.operaton.connector.airtable.delegate.AirtableDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Airtable accounts from {@code operaton.extensions.connector.airtable.*}, the engine
 * plugin that hands them to the {@code airtable} connector, and the delegate bean {@code
 * airtableDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.airtable.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(AirtablePlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.airtable", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(AirtableProperties.class)
public class AirtableAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public AirtableRegistry airtableRegistry(AirtableProperties properties) {
        return new AirtableRegistry(properties.getAccounts(), properties.getDefaultAccount());
    }

    @Bean
    @ConditionalOnMissingBean
    public AirtablePlugin airtablePlugin(AirtableRegistry registry) {
        return new AirtablePlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AirtableDelegate airtableDelegate(AirtableRegistry registry) {
        return new AirtableDelegate(registry);
    }
}
