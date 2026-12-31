/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.spring;

import io.github.kthoms.operaton.connector.shopify.ShopifyShopConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.shopify.*}; they only map onto the shop configurations,
 * which the registry validates (CFG-2).
 */
@ConfigurationProperties(prefix = ShopifyProperties.PREFIX)
public class ShopifyProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.shopify";

    /**
     * Whether the starter registers the plugin and the delegates; default {@code true}. Read by the
     * auto-configuration's {@code @ConditionalOnProperty}; declared here for the configuration metadata.
     */
    private boolean enabled = true;

    /** Shop used when a call names none; optional when exactly one shop is configured. */
    private String defaultShop;

    /** The named shop configurations. */
    private Map<String, ShopifyShopConfig> shops = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultShop() {
        return defaultShop;
    }

    public void setDefaultShop(String defaultShop) {
        this.defaultShop = defaultShop;
    }

    public Map<String, ShopifyShopConfig> getShops() {
        return shops;
    }

    public void setShops(Map<String, ShopifyShopConfig> shops) {
        this.shops = shops;
    }
}
