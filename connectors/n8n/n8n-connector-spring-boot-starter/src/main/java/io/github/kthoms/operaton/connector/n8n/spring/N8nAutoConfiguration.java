/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n.spring;

import io.github.kthoms.operaton.connector.n8n.N8nCallbackHandler;
import io.github.kthoms.operaton.connector.n8n.N8nPlugin;
import io.github.kthoms.operaton.connector.n8n.N8nRegistry;
import io.github.kthoms.operaton.connector.n8n.delegate.N8nDelegate;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.beans.factory.ObjectProvider;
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
 * Registers the n8n configuration from {@code operaton.extensions.connector.n8n.*}, the engine
 * plugin that hands it to the {@code n8n} connector, the delegate bean {@code n8nDelegate} and, when
 * {@code callback.enabled=true} in a servlet web application, the signed callback endpoint. Invalid or
 * missing configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.n8n.enabled=false} to switch it off.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(N8nPlugin.class)
@ConditionalOnProperty(prefix = N8nProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(N8nProperties.class)
public class N8nAutoConfiguration {

    /**
     * The registry, validated at startup.
     *
     * @param properties the bound properties
     * @return the registry
     */
    @Bean
    @ConditionalOnMissingBean
    public N8nRegistry n8nRegistry(N8nProperties properties) {
        return new N8nRegistry(properties.toConfig());
    }

    /**
     * The engine plugin that hands the registry to the {@code n8n} connector.
     *
     * @param registry the registry
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public N8nPlugin n8nPlugin(N8nRegistry registry) {
        return new N8nPlugin(registry);
    }

    /**
     * The delegate for service tasks.
     *
     * @param registry the registry
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public N8nDelegate n8nDelegate(N8nRegistry registry) {
        return new N8nDelegate(registry);
    }

    /** The callback endpoint, in a servlet web application with a process engine, when switched on. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
    @ConditionalOnProperty(prefix = N8nProperties.PREFIX + ".callback", name = "enabled", havingValue = "true")
    static class CallbackEndpoint {

        @Bean
        @ConditionalOnMissingBean
        N8nCallbackHandler n8nCallbackHandler(ObjectProvider<ProcessEngine> processEngines, N8nProperties properties) {
            ProcessEngine processEngine = processEngines.getIfAvailable();
            if (processEngine == null) {
                throw new IllegalStateException(
                        "operaton.extensions.connector.n8n.callback.enabled=true needs a ProcessEngine bean to correlate"
                                + " and start with, but the application context has none");
            }
            String path = properties.getCallback().getPath();
            if (path == null || !path.startsWith("/") || path.endsWith("/")) {
                throw new IllegalArgumentException(
                        "operaton.extensions.connector.n8n.callback.path must start with '/' and not end with '/'");
            }
            return new N8nCallbackHandler(
                    processEngine.getRuntimeService(), properties.getCallback().toConfig());
        }

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBean(N8nCallbackHandler.class)
        N8nCallbackController n8nCallbackController(N8nCallbackHandler handler) {
            return new N8nCallbackController(handler);
        }
    }
}
