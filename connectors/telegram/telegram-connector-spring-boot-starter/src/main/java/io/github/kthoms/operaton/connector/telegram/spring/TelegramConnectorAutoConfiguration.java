/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.spring;

import io.github.kthoms.operaton.connector.telegram.TelegramBotRegistry;
import io.github.kthoms.operaton.connector.telegram.TelegramConnectorPlugin;
import io.github.kthoms.operaton.connector.telegram.delegate.TelegramDelegate;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Registers the bots from {@code operaton.extensions.connector.telegram.*}, the engine plugin that hands them to the
 * {@code telegram} connector, the delegate bean {@code telegramDelegate}, a lifecycle that starts the inbound side after
 * the context is complete and, in a servlet web application, the webhook endpoint. Active unless {@code enabled=false};
 * invalid configuration (including no bot at all) stops the application at startup.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(TelegramConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.telegram", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(TelegramConnectorProperties.class)
public class TelegramConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    TelegramBotRegistry telegramBotRegistry(TelegramConnectorProperties properties) {
        return new TelegramBotRegistry(
                properties.getBots(), properties.getDefaultBot(), properties.getStringVariableLimit());
    }

    /** The registry is owned (and closed) by its own bean; the lifecycle below stops what the plugin started. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    TelegramConnectorPlugin telegramConnectorPlugin(
            TelegramBotRegistry registry, TelegramConnectorProperties properties) {
        TelegramConnectorPlugin plugin = new TelegramConnectorPlugin(registry);
        plugin.setRoutes(properties.getRoutes());
        plugin.setShutdownTimeout(properties.getShutdownTimeout());
        plugin.setAutoStartInbound(false);
        return plugin;
    }

    @Bean
    @ConditionalOnMissingBean
    TelegramDelegate telegramDelegate(TelegramBotRegistry registry) {
        return new TelegramDelegate(registry);
    }

    @Bean
    TelegramInboundLifecycle telegramInboundLifecycle(TelegramConnectorPlugin plugin, ProcessEngine processEngine) {
        return new TelegramInboundLifecycle(plugin, processEngine);
    }

    /** The webhook endpoint, only in a servlet web application. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(DispatcherServlet.class)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class WebhookEndpoint {

        @Bean
        @ConditionalOnMissingBean
        TelegramWebhookController telegramWebhookController(
                TelegramConnectorPlugin plugin, TelegramConnectorProperties properties) {
            String basePath = properties.getWebhook().getBasePath();
            if (basePath == null || !basePath.startsWith("/") || basePath.endsWith("/")) {
                throw new IllegalArgumentException(
                        "operaton.extensions.connector.telegram.webhook.base-path must start with '/' and not end with '/'");
            }
            return new TelegramWebhookController(plugin);
        }
    }
}
