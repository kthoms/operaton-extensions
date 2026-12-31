/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code shopify} connector and {@link
 * io.github.kthoms.operaton.connector.shopify.delegate.ShopifyDelegate} and {@link
 * io.github.kthoms.operaton.connector.shopify.delegate.ShopifyWebhookDelegate} their named Shopify shops. The connector itself is registered through the Connect SPI and needs no plugin; the plugin
 * only supplies the configuration, per engine.
 *
 * <pre>{@code
 * ShopifyShopConfig shop = new ShopifyShopConfig();
 * shop.setShopDomain("my-store.myshopify.com");
 * shop.setAccessToken(System.getenv("SHOPIFY_ACCESS_TOKEN"));
 * ShopifyPlugin plugin = new ShopifyPlugin();
 * plugin.setShops(Map.of("store", shop));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class ShopifyPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, ShopifyShopConfig> shops = new LinkedHashMap<>();
    private String defaultShop;
    private ShopifyRegistry registry;
    private boolean ownsRegistry;

    public ShopifyPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public ShopifyPlugin(ShopifyRegistry registry) {
        this.registry = registry;
    }

    /** The shop configurations by name. */
    public void setShops(Map<String, ShopifyShopConfig> shops) {
        this.shops = new LinkedHashMap<>(shops);
    }

    /** The shop used when a call names none; optional when exactly one shop is configured. */
    public void setDefaultShop(String defaultShop) {
        this.defaultShop = defaultShop;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new ShopifyRegistry(shops, defaultShop);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized ShopifyRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /**
     * Closes the registry only when the plugin created it itself; a registry passed in stays its owner's. The
     * engine never calls this: a Spring container closes the plugin bean as an {@link AutoCloseable} when the
     * application context closes (see {@code ConfigTest} and the starter's {@code ShopifyAutoConfigurationTest}),
     * and an application that builds the engine by hand calls it after closing the engine. Idempotent.
     */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
