/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.spring;

import io.github.kthoms.operaton.connector.servicenow.ServiceNowPlugin;
import io.github.kthoms.operaton.connector.servicenow.ServiceNowRegistry;
import io.github.kthoms.operaton.connector.servicenow.delegate.ServiceNowDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the ServiceNow instances from {@code operaton.extensions.connector.servicenow.*}, the engine
 * plugin that hands them to the {@code servicenow} connector, and the delegate bean {@code
 * servicenowDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.servicenow.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(ServiceNowPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.servicenow", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ServiceNowProperties.class)
public class ServiceNowAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public ServiceNowRegistry servicenowRegistry(ServiceNowProperties properties) {
        return new ServiceNowRegistry(properties.getInstances(), properties.getDefaultInstance());
    }

    @Bean
    @ConditionalOnMissingBean
    public ServiceNowPlugin servicenowPlugin(ServiceNowRegistry registry) {
        return new ServiceNowPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ServiceNowDelegate servicenowDelegate(ServiceNowRegistry registry) {
        return new ServiceNowDelegate(registry);
    }
}
