/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.spring;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessConfig;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessPlugin;
import io.github.kthoms.operaton.connector.whatsappbusiness.delegate.WhatsappDelegate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the {@link WhatsappBusinessPlugin} as a bean, configured from {@code
 * operaton.extensions.connector.whatsapp-business.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Also registers the delegate bean {@code whatsappDelegate} and, in a servlet
 * web application with {@code webhook.enabled=true}, the Meta webhook endpoint. Active as soon as the starter is on
 * the classpath; set {@code operaton.extensions.connector.whatsapp-business.enabled=false} to switch it off. Invalid
 * configuration stops the engine at startup.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(WhatsappBusinessPlugin.class)
@ConditionalOnProperty(prefix = WhatsappBusinessProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(WhatsappBusinessProperties.class)
public class WhatsappBusinessAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public WhatsappBusinessPlugin whatsappBusinessPlugin(WhatsappBusinessProperties properties) {
        return properties.toPlugin();
    }

    /**
     * The delegate for {@code operaton:delegateExpression="${whatsappDelegate}"}.
     *
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public WhatsappDelegate whatsappDelegate() {
        return new WhatsappDelegate();
    }

    /** The webhook endpoint, in a servlet web application, opted in with {@code webhook.enabled=true} (CFG-8). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
    @ConditionalOnProperty(prefix = WhatsappBusinessProperties.PREFIX + ".webhook", name = "enabled")
    static class WebhookEndpoint {

        @Bean
        @ConditionalOnMissingBean
        WhatsappWebhookController whatsappWebhookController(WhatsappBusinessPlugin plugin) {
            requireWebhookSecrets(plugin.getConfig());
            return new WhatsappWebhookController(plugin);
        }

        /** The endpoint is useless and would answer every request with an error: stop the start instead. */
        static void requireWebhookSecrets(WhatsappBusinessConfig config) {
            List<String> missing = new ArrayList<>();
            if (config.getAppSecret() == null || config.getAppSecret().isBlank()) {
                missing.add(WhatsappBusinessProperties.PREFIX + ".app-secret");
            }
            if (config.getWebhookVerifyToken() == null
                    || config.getWebhookVerifyToken().isBlank()) {
                missing.add(WhatsappBusinessProperties.PREFIX + ".webhook-verify-token");
            }
            if (!missing.isEmpty()) {
                throw new IllegalStateException(WhatsappBusinessProperties.PREFIX
                        + ".webhook.enabled is true but " + String.join(" and ", missing)
                        + (missing.size() == 1 ? " is" : " are") + " not set: the webhook cannot check a signature or"
                        + " answer Meta's verification without them");
            }
        }
    }
}
