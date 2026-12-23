/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags.spring;

import dev.openfeature.sdk.FeatureProvider;
import io.github.kthoms.operaton.plugin.featureflags.FeatureFlagsPlugin;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link FeatureFlagsPlugin} as a bean, configured from {@code
 * operaton.extensions.plugin.feature-flags.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Off by default: set {@code
 * operaton.extensions.plugin.feature-flags.enabled=true}. A single {@link FeatureProvider} bean (or, among several,
 * the {@code @Primary} one) is bound to the plugin's OpenFeature domain; several beans without a primary one fail the
 * context start. Without a bean, the application must have bound a provider to the domain, or set OpenFeature's global
 * default provider, before the engine starts, or the engine refuses to start.
 */
@AutoConfiguration
@ConditionalOnClass(FeatureFlagsPlugin.class)
@ConditionalOnProperty(prefix = FeatureFlagsProperties.PREFIX, name = "enabled", havingValue = "true")
@EnableConfigurationProperties(FeatureFlagsProperties.class)
public class FeatureFlagsAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @param provider the application's OpenFeature provider, if it has exactly one as a bean (or a primary one)
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public FeatureFlagsPlugin featureFlagsPlugin(
            FeatureFlagsProperties properties, ObjectProvider<FeatureProvider> provider) {
        FeatureFlagsPlugin plugin = properties.toPlugin();
        plugin.setProvider(provider.getIfAvailable());
        return plugin;
    }
}
