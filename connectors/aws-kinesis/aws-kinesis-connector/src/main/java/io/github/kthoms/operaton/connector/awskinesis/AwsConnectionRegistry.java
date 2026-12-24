/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import io.github.kthoms.operaton.connector.awskinesis.internal.Closer;
import io.github.kthoms.operaton.connector.awskinesis.internal.LongText;
import io.github.kthoms.operaton.connector.awskinesis.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.awskinesis.outbound.RecordSender;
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
 * The named AWS connections of one process engine and the {@link RecordSender} that uses them. Validated when
 * constructed; the SDK clients are created on first use of a connection and closed by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and never modified, connections are created atomically.
 */
public final class AwsConnectionRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, AwsConnectionConfig> configs;
    private final String defaultConnection;
    private final RecordSender sender;
    private final int stringVariableLimit;
    private final Map<String, AwsConnection> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     * @param failureHandler what happens when an after-commit send fails
     * @throws AwsKinesisException for an invalid configuration
     */
    public AwsConnectionRegistry(
            Map<String, AwsConnectionConfig> configs, String defaultConnection, DeliveryFailureHandler failureHandler) {
        this(configs, defaultConnection, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     * @param failureHandler what happens when an after-commit send fails
     * @param dispatcher the sender threads of after-commit sends; owned by this registry from now on (closed by {@link
     *     #close()}, also when the configuration is invalid)
     * @throws AwsKinesisException for an invalid configuration
     */
    public AwsConnectionRegistry(
            Map<String, AwsConnectionConfig> configs,
            String defaultConnection,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this(configs, defaultConnection, failureHandler, dispatcher, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     * @param failureHandler what happens when an after-commit send fails
     * @param dispatcher the sender threads of after-commit sends; owned by this registry from now on (closed by {@link
     *     #close()}, also when the configuration is invalid)
     * @param stringVariableLimit the longest text a delegate or an inbound subscription stores as a string variable, 1 to
     *     4000: 2000 is the width of the engine's text column on Oracle, 4000 on the other databases; longer text is
     *     stored as a JSON object value (needs Spin JSON in the engine)
     * @throws AwsKinesisException for an invalid configuration or a limit outside 1 to 4000
     */
    public AwsConnectionRegistry(
            Map<String, AwsConnectionConfig> configs,
            String defaultConnection,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            int stringVariableLimit) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        try {
            this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
            this.configs = validated(configs, defaultConnection);
        } catch (RuntimeException e) {
            // the dispatcher is owned by the registry that is not going to exist
            dispatcher.close();
            throw e;
        }
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
        this.sender = new RecordSender(Objects.requireNonNull(failureHandler, "failureHandler"), dispatcher);
    }

    private static Map<String, AwsConnectionConfig> validated(
            Map<String, AwsConnectionConfig> configs, String defaultConnection) {
        if (configs == null || configs.isEmpty()) {
            throw new AwsKinesisException("No AWS connection configured: define at least one connection under"
                    + " operaton.extensions.connector.aws-kinesis.connections");
        }
        Map<String, AwsConnectionConfig> snapshots = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new AwsKinesisException("An AWS connection needs a non-blank name");
            }
            if (config == null) {
                throw new AwsKinesisException("AWS connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            AwsConnectionConfig snapshot = config.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !configs.containsKey(defaultConnection)) {
            throw new AwsKinesisException("The default AWS connection '" + defaultConnection
                    + "' is not configured; configured: " + configs.keySet());
        }
        return snapshots;
    }

    /** The longest text a delegate or an inbound subscription stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws AwsKinesisException when called outside a command or when {@link AwsKinesisConnectorPlugin} is not
     *     registered with the engine
     */
    public static AwsConnectionRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new AwsKinesisException(
                    "No AWS connection registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new AwsKinesisException(
                    "No AWS connection registry: the connector must run inside a process engine command");
        }
        AwsKinesisConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new AwsKinesisException("AwsKinesisConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static AwsKinesisConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof AwsKinesisConnectorPlugin found) {
                return found;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                AwsKinesisConnectorPlugin nested = find(composite.getPlugins());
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
     * @throws AwsKinesisException for an unknown name, or when no default can be determined
     */
    public AwsConnection connection(String name) {
        if (closed) {
            throw new AwsKinesisException("The AWS connection registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new AwsKinesisException("No 'connection' given and no default connection configured;"
                        + " configured connections: " + configs.keySet());
            }
        }
        AwsConnectionConfig config = configs.get(resolved);
        if (config == null) {
            throw new AwsKinesisException(
                    "Unknown AWS connection (the name is not shown, it may be process data); configured connections: "
                            + configs.keySet());
        }
        return connections.computeIfAbsent(resolved, n -> new AwsConnection(n, config));
    }

    /** Whether a connection with this name is configured. */
    public boolean hasConnection(String name) {
        return configs.containsKey(name);
    }

    /** The sender for outbound records, shared by all connections. */
    public RecordSender sender() {
        return sender;
    }

    /**
     * Sends the queued after-commit messages (bounded by the dispatcher's shutdown timeout), then closes the
     * connections. Later use fails.
     */
    @Override
    public void close() {
        closed = true;
        try {
            sender.close();
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                closeConnections();
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        closeConnections();
    }

    /** Closes every connection, also when one fails: the first failure is rethrown, the others are suppressed. */
    private void closeConnections() {
        try {
            Closer.closeAll("AWS connections", List.copyOf(connections.values()));
        } finally {
            connections.clear();
        }
    }
}
