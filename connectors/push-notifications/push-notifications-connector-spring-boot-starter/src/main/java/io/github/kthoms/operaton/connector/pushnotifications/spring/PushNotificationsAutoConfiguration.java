/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.spring;

import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsPlugin;
import io.github.kthoms.operaton.connector.pushnotifications.PushRegistry;
import io.github.kthoms.operaton.connector.pushnotifications.delegate.PushSendDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link PushNotificationsPlugin} as a bean, configured from {@code
 * operaton.extensions.connector.push-notifications.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.connector.push-notifications.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(PushNotificationsPlugin.class)
@ConditionalOnProperty(prefix = PushNotificationsProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(PushNotificationsProperties.class)
public class PushNotificationsAutoConfiguration {

    /**
     * The validated provider configurations; invalid configuration stops the application at startup.
     *
     * @param properties the bound properties
     * @return the registry
     */
    @Bean
    @ConditionalOnMissingBean
    public PushRegistry pushRegistry(PushNotificationsProperties properties) {
        return new PushRegistry(properties.getProviders(), properties.getDefaultConfig());
    }

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param registry the provider configurations
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public PushNotificationsPlugin pushNotificationsPlugin(PushRegistry registry) {
        return new PushNotificationsPlugin(registry);
    }

    /**
     * The delegate bean {@code pushSendDelegate}, for {@code operaton:delegateExpression="${pushSendDelegate}"}.
     *
     * @param registry the provider configurations
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public PushSendDelegate pushSendDelegate(PushRegistry registry) {
        return new PushSendDelegate(registry);
    }
}
