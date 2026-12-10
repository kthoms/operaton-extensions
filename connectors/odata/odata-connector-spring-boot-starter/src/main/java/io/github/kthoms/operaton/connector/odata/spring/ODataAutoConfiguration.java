/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.spring;

import io.github.kthoms.operaton.connector.odata.ODataPlugin;
import io.github.kthoms.operaton.connector.odata.ODataRegistry;
import io.github.kthoms.operaton.connector.odata.delegate.ODataDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the OData services from {@code operaton.extensions.connector.odata.*}, the engine
 * plugin that hands them to the {@code odata} connector, and the delegate bean {@code
 * odataDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.odata.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(ODataPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.odata", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ODataProperties.class)
public class ODataAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public ODataRegistry odataRegistry(ODataProperties properties) {
        return new ODataRegistry(properties.getServices(), properties.getDefaultService());
    }

    @Bean
    @ConditionalOnMissingBean
    public ODataPlugin odataPlugin(ODataRegistry registry) {
        return new ODataPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ODataDelegate odataDelegate(ODataRegistry registry) {
        return new ODataDelegate(registry);
    }
}
