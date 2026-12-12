/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import io.github.kthoms.operaton.connector.gcppubsub.internal.LongText;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.MessageSender;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Google Cloud connections of one process engine and the {@link MessageSender} that uses them. Validated when
 * constructed; publishers are created on first use of a connection and closed by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and never modified, connections are created atomically.
 */
public final class GcpConnectionRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, GcpConnectionConfig> configs;
    private final String defaultConnection;
    private final MessageSender sender;
    private final int stringVariableLimit;
    private final Map<String, GcpConnection> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     * @param failureHandler what happens when an after-commit send fails
     * @throws GcpPubSubException for an invalid configuration
     */
    public GcpConnectionRegistry(
            Map<String, GcpConnectionConfig> configs, String defaultConnection, DeliveryFailureHandler failureHandler) {
        this(configs, defaultConnection, failureHandler, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     * @param failureHandler what happens when an after-commit send fails
     * @param stringVariableLimit the longest text a delegate or an inbound subscription stores as a string variable, 1 to
     *     4000: 2000 is the width of the engine's text column on Oracle, 4000 on the other databases; longer text is
     *     stored as a JSON object value (needs Spin JSON in the engine)
     * @throws GcpPubSubException for an invalid configuration or a limit outside 1 to 4000
     */
    public GcpConnectionRegistry(
            Map<String, GcpConnectionConfig> configs,
            String defaultConnection,
            DeliveryFailureHandler failureHandler,
            int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new GcpPubSubException("No Google Cloud connection configured: define at least one connection under"
                    + " operaton.extensions.connector.gcp-pubsub.connections");
        }
        Map<String, GcpConnectionConfig> snapshot = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new GcpPubSubException("A Google Cloud connection needs a non-blank name");
            }
            if (config == null) {
                throw new GcpPubSubException("Google Cloud connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            GcpConnectionConfig copy = config.copy();
            copy.validate(name);
            snapshot.put(name, copy);
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !snapshot.containsKey(defaultConnection)) {
            throw new GcpPubSubException("The default Google Cloud connection '" + defaultConnection
                    + "' is not configured; configured: " + snapshot.keySet());
        }
        this.configs = snapshot;
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
        this.sender = new MessageSender(Objects.requireNonNull(failureHandler, "failureHandler"));
    }

    /** The longest text a delegate or an inbound subscription stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws GcpPubSubException when called outside a command or when {@link GcpPubSubConnectorPlugin} is not
     *     registered with the engine
     */
    public static GcpConnectionRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GcpPubSubException(
                    "No Google Cloud connection registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new GcpPubSubException(
                    "No Google Cloud connection registry: the connector must run inside a process engine command");
        }
        GcpPubSubConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GcpPubSubException("GcpPubSubConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GcpPubSubConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GcpPubSubConnectorPlugin found) {
                return found;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GcpPubSubConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The connection with the given name, or the default connection when {@code name} is {@code null}.
     *
     * @throws GcpPubSubException for an unknown name, or when no default can be determined
     */
    public GcpConnection connection(String name) {
        if (closed) {
            throw new GcpPubSubException("The Google Cloud connection registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new GcpPubSubException("No 'connection' given and no default connection configured;"
                        + " configured connections: " + configs.keySet());
            }
        }
        GcpConnectionConfig config = configs.get(resolved);
        if (config == null) {
            throw new GcpPubSubException(
                    "Unknown Google Cloud connection '" + resolved + "'; configured connections: " + configs.keySet());
        }
        return connections.computeIfAbsent(resolved, n -> new GcpConnection(n, config));
    }

    /** The sender for outbound messages, shared by all connections. */
    public MessageSender sender() {
        return sender;
    }

    @Override
    public void close() {
        closed = true;
        connections.values().forEach(GcpConnection::close);
        connections.clear();
    }
}
