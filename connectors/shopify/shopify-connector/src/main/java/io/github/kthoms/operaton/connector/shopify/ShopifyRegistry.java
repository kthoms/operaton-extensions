/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Shopify shops of one process engine. Validated when constructed, so a bad configuration stops the engine at startup; no network
 * call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class ShopifyRegistry implements AutoCloseable {

    private final Map<String, ShopifyClient> clients = new LinkedHashMap<>();
    private final String defaultShop;
    private volatile boolean closed;

    /**
     * @param configs the shops by name; at least one
     * @param defaultShop the shop used when a call names none; may be {@code null} when there is
     *     exactly one shop
     * @throws ShopifyException for an empty or invalid configuration
     */
    public ShopifyRegistry(Map<String, ShopifyShopConfig> configs, String defaultShop) {
        this(configs, defaultShop, Sleeper.real(), Clock.systemUTC());
    }

    ShopifyRegistry(Map<String, ShopifyShopConfig> configs, String defaultShop, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new ShopifyException("No Shopify shop configured: define at least one under"
                    + " operaton.extensions.connector.shopify.shops");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new ShopifyException("A Shopify shop needs a non-blank name");
            }
            if (config == null) {
                throw new ShopifyException("Shopify shop '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            ShopifyShopConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new ShopifyClient(name, snapshot, sleeper, clock));
        });
        if (defaultShop != null && !defaultShop.isBlank() && !clients.containsKey(defaultShop)) {
            throw new ShopifyException("The default Shopify shop '" + defaultShop + "' is not configured; configured: "
                    + clients.keySet());
        }
        this.defaultShop = defaultShop == null || defaultShop.isBlank() ? null : defaultShop;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws ShopifyException when called outside a command or when {@link ShopifyPlugin} is
     *     not registered with the engine
     */
    public static ShopifyRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new ShopifyException(
                    "No Shopify shop registry: the shopify connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new ShopifyException(
                    "No Shopify shop registry: the shopify connector must run inside a process engine command");
        }
        ShopifyPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new ShopifyException("ShopifyPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static ShopifyPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof ShopifyPlugin shopifyPlugin) {
                return shopifyPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                ShopifyPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The shop with the given name, or the default shop when {@code name} is {@code null} or blank.
     *
     * @throws ShopifyException for an unknown name, or when no default can be determined
     */
    public ShopifyClient shop(String name) {
        if (closed) {
            throw new ShopifyException("The Shopify shop registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultShop;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new ShopifyException("No 'shop' given and no default Shopify shop configured; configured shops: "
                        + clients.keySet());
            }
        }
        ShopifyClient client = clients.get(resolved);
        if (client == null) {
            throw new ShopifyException("Unknown Shopify shop (parameter 'shop'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the shop it names ({@code shop}, else the default).
     *
     * @see ShopifyClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object shop = parameters.get("shop");
        if (shop instanceof Map || shop instanceof Iterable || shop instanceof byte[]) {
            throw new ShopifyException("shopify: parameter 'shop' must be text, was " + Params.typeName(shop));
        }
        return shop(shop == null ? null : shop.toString()).execute(parameters, strict);
    }

    /** The names of the configured shops, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
    }
}
