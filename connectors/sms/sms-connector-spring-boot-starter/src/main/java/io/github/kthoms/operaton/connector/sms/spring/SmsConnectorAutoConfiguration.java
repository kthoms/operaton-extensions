/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.spring;

import io.github.kthoms.operaton.connector.sms.SmsConnectorPlugin;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.delegate.SmsSendDelegate;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the providers from {@code operaton.extensions.connector.sms.*}, the engine plugin that
 * hands them to the {@code sms-send} connector, the delegate bean {@code smsSendDelegate} and, in a
 * servlet web application, the delivery-status callback endpoint. Invalid configuration stops the
 * application at startup.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(SmsConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.sms", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SmsConnectorProperties.class)
public class SmsConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public SmsProviderRegistry smsProviderRegistry(SmsConnectorProperties properties) {
        return new SmsProviderRegistry(
                properties.getProviders(), properties.getDefaultConfig(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public SmsConnectorPlugin smsConnectorPlugin(SmsProviderRegistry registry, SmsConnectorProperties properties) {
        SmsConnectorPlugin plugin = new SmsConnectorPlugin(registry);
        plugin.setJobRetryTimeCycle(properties.getJobRetryTimeCycle());
        plugin.setJobPriority(properties.getJobPriority());
        return plugin;
    }

    @Bean
    @ConditionalOnMissingBean
    public SmsSendDelegate smsSendDelegate(SmsProviderRegistry registry) {
        return new SmsSendDelegate(registry);
    }

    /** The callback endpoint, in a servlet web application with a process engine. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
    @ConditionalOnProperty(
            prefix = "operaton.extensions.connector.sms.callback",
            name = "enabled",
            matchIfMissing = true)
    static class CallbackEndpoint {

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBean(ProcessEngine.class)
        SmsCallbackHandler smsCallbackHandler(
                ProcessEngine processEngine, SmsProviderRegistry registry, SmsConnectorProperties properties) {
            String basePath = properties.getCallback().getBasePath();
            if (basePath == null || !basePath.startsWith("/") || basePath.endsWith("/")) {
                throw new IllegalArgumentException(
                        "operaton.extensions.connector.sms.callback.base-path must start with '/' and not end with '/'");
            }
            return new SmsCallbackHandler(
                    processEngine, registry, properties.getCallback().getRememberedReferences());
        }

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBean(SmsCallbackHandler.class)
        SmsCallbackController smsCallbackController(SmsCallbackHandler handler) {
            return new SmsCallbackController(handler);
        }
    }
}
