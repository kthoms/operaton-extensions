/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import io.github.kthoms.operaton.connector.zendesk.internal.LongText;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named Zendesk instances of one process engine. Validated when constructed; the HTTP clients are
 * created on first use of an instance.
 *
 * <p>Thread-safe: the validated configuration is copied (later changes to the beans have no effect) and never mutated, clients are created atomically.
 */
public final class ZendeskInstanceRegistry implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ZendeskInstanceRegistry.class);

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, ZendeskInstanceConfig> configs;
    private final String defaultInstance;
    private final int stringVariableLimit;
    private final Map<String, ZendeskClient> clients = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #ZendeskInstanceRegistry(Map, String, int)
     */
    public ZendeskInstanceRegistry(Map<String, ZendeskInstanceConfig> configs, String defaultInstance) {
        this(configs, defaultInstance, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the instances by name; at least one
     * @param defaultInstance the instance used when a call names none; may be {@code null} when there
     *     is exactly one instance
     * @param stringVariableLimit the longest text a delegate stores as a string variable, 1 to 4000: 2000
     *     is the width of the engine's text column on Oracle, 4000 on the other databases; longer text is
     *     stored as a JSON object value
     * @throws ZendeskException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public ZendeskInstanceRegistry(
            Map<String, ZendeskInstanceConfig> configs, String defaultInstance, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new ZendeskException(
                    "No Zendesk instance configured: define at least one under operaton.extensions.connector.zendesk.instances");
        }
        Map<String, ZendeskInstanceConfig> snapshot = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new ZendeskException("A Zendesk instance needs a non-blank name");
            }
            if (config == null) {
                throw new ZendeskException("Zendesk instance '" + name + "' has no configuration");
            }
            // validate and keep one snapshot: a later change of the caller's bean must not bypass validation
            ZendeskInstanceConfig copy = config.copy();
            copy.validate(name);
            if (copy.usesInsecureHttp()) {
                LOG.warn(
                        "Zendesk instance '{}': allow-insecure-http is on and the base URL is plain http; credentials"
                                + " and ticket data travel unencrypted",
                        name);
            }
            snapshot.put(name, copy);
        });
        if (defaultInstance != null && !defaultInstance.isBlank() && !snapshot.containsKey(defaultInstance)) {
            throw new ZendeskException("The default Zendesk instance '" + defaultInstance
                    + "' is not configured; configured: " + snapshot.keySet());
        }
        this.configs = snapshot;
        this.defaultInstance = defaultInstance == null || defaultInstance.isBlank() ? null : defaultInstance;
    }

    /** The longest text a delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws ZendeskException when called outside a command or when {@link ZendeskConnectorPlugin} is
     *     not registered with the engine
     */
    public static ZendeskInstanceRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new ZendeskException(
                    "No Zendesk instance registry: the Zendesk connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new ZendeskException(
                    "No Zendesk instance registry: the Zendesk connector must run inside a process engine command");
        }
        ZendeskConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new ZendeskException("ZendeskConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static ZendeskConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof ZendeskConnectorPlugin zendeskPlugin) {
                return zendeskPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                ZendeskConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The client of the instance with the given name, or of the default instance when {@code name}
     * is {@code null}.
     *
     * @throws ZendeskException for an unknown name, or when no default can be determined
     */
    public ZendeskClient instance(String name) {
        if (closed) {
            throw new ZendeskException("The Zendesk instance registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultInstance;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new ZendeskException(
                        "No 'instance' given and no default Zendesk instance configured; configured instances: "
                                + configs.keySet());
            }
        }
        ZendeskInstanceConfig config = configs.get(resolved);
        if (config == null) {
            throw new ZendeskException("Unknown Zendesk instance '" + resolved + "'; configured: " + configs.keySet());
        }
        return clients.computeIfAbsent(resolved, n -> new ZendeskClient(n, config));
    }

    /** The names of the configured instances, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(configs.keySet());
    }

    /**
     * Refuses further calls. The JDK's {@link java.net.http.HttpClient} of an instance cannot be
     * closed before Java 21 and this extension is built for Java 17: it has no threads of its own
     * that outlive the calls (its selector thread ends when the client is garbage collected), so
     * dropping the instance releases it.
     */
    @Override
    public void close() {
        closed = true;
        clients.clear();
    }
}
