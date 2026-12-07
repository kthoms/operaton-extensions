/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.spring;

import io.github.kthoms.operaton.connector.salesforce.SalesforcePlugin;
import io.github.kthoms.operaton.connector.salesforce.SalesforceRegistry;
import io.github.kthoms.operaton.connector.salesforce.delegate.SalesforceDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Salesforce orgs from {@code operaton.extensions.connector.salesforce.*}, the engine
 * plugin that hands them to the {@code salesforce} connector, and the delegate bean {@code
 * salesforceDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.salesforce.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(SalesforcePlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.salesforce", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SalesforceProperties.class)
public class SalesforceAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public SalesforceRegistry salesforceRegistry(SalesforceProperties properties) {
        return new SalesforceRegistry(properties.getOrgs(), properties.getDefaultOrg());
    }

    @Bean
    @ConditionalOnMissingBean
    public SalesforcePlugin salesforcePlugin(SalesforceRegistry registry) {
        return new SalesforcePlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SalesforceDelegate salesforceDelegate(SalesforceRegistry registry) {
        return new SalesforceDelegate(registry);
    }
}
