/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.spring;

import io.github.kthoms.operaton.connector.shopify.ShopifyPlugin;
import io.github.kthoms.operaton.connector.shopify.ShopifyRegistry;
import io.github.kthoms.operaton.connector.shopify.delegate.ShopifyDelegate;
import io.github.kthoms.operaton.connector.shopify.delegate.ShopifyWebhookDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Shopify shops from {@code operaton.extensions.connector.shopify.*}, the engine plugin that
 * hands them to the {@code shopify} connector (the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine), and the delegate beans {@code shopifyDelegate} and {@code
 * shopifyWebhookDelegate}. Active as soon as the starter is on the classpath; invalid or missing
 * configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.shopify.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(ShopifyPlugin.class)
@ConditionalOnProperty(prefix = ShopifyProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ShopifyProperties.class)
public class ShopifyAutoConfiguration {

    /**
     * The validated shops; closed with the application context.
     *
     * @param properties the bound properties
     * @return the registry
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public ShopifyRegistry shopifyRegistry(ShopifyProperties properties) {
        return new ShopifyRegistry(properties.getShops(), properties.getDefaultShop());
    }

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param registry the shops
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public ShopifyPlugin shopifyPlugin(ShopifyRegistry registry) {
        return new ShopifyPlugin(registry);
    }

    /**
     * The delegate for {@code operaton:delegateExpression="${shopifyDelegate}"}.
     *
     * @param registry the shops
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public ShopifyDelegate shopifyDelegate(ShopifyRegistry registry) {
        return new ShopifyDelegate(registry);
    }

    /**
     * The webhook delegate for {@code operaton:delegateExpression="${shopifyWebhookDelegate}"}.
     *
     * @param registry the shops
     * @return the delegate
     */
    @Bean
    @ConditionalOnMissingBean
    public ShopifyWebhookDelegate shopifyWebhookDelegate(ShopifyRegistry registry) {
        return new ShopifyWebhookDelegate(registry);
    }
}
