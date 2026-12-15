/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connection;

import io.github.kthoms.operaton.connector.redis.delivery.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.redis.internal.LongText;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The named connections of one engine. {@link #get(String)} resolves the connection of a BPMN task or subscription:
 * by name, or, when no name is given, the default connection (the only one, or the one named by
 * {@code defaultConnection}). Immutable map; the connections open lazily. Thread-safe.
 */
public final class RedisConnections implements AutoCloseable {

    private final Map<String, RedisConnection> connections;
    private final String defaultName;
    private final AfterCommitDispatcher dispatcher;
    private final int stringVariableLimit;

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * @param configs the connection settings by logical name
     * @param defaultName the connection used when none is named; may be {@code null} when there is exactly one
     * @param failureHandler handles failed after-commit publishes and stream appends
     * @throws IllegalArgumentException when there is no connection, the default is unknown or ambiguous
     */
    public RedisConnections(
            Map<String, RedisConnectionConfig> configs, String defaultName, DeliveryFailureHandler failureHandler) {
        this(configs, defaultName, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param configs the connection settings by logical name
     * @param defaultName the connection used when none is named; may be {@code null} when there is exactly one
     * @param failureHandler handles failed after-commit publishes and stream appends
     * @param dispatcher the sender threads of after-commit commands, shared by all connections; owned by this object
     *     from now on (drained by {@link #close()} before the connections close, also closed when the configuration is
     *     invalid)
     * @throws IllegalArgumentException when there is no connection, the default is unknown or ambiguous
     */
    public RedisConnections(
            Map<String, RedisConnectionConfig> configs,
            String defaultName,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this(configs, defaultName, failureHandler, dispatcher, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connection settings by logical name
     * @param defaultName the connection used when none is named; may be {@code null} when there is exactly one
     * @param failureHandler handles failed after-commit publishes and stream appends
     * @param dispatcher the sender threads of after-commit commands, shared by all connections; owned by this object
     *     from now on (drained by {@link #close()} before the connections close, also closed when the configuration is
     *     invalid)
     * @param stringVariableLimit the longest text the delegate stores as a string variable, 1 to 4000: 2000 is the
     *     width of the engine's text column on Oracle, 4000 on the other databases; longer text is stored as a JSON
     *     object value (needs Spin JSON in the engine)
     * @throws IllegalArgumentException when there is no connection, the default is unknown or ambiguous, or the limit is
     *     outside 1 to 4000
     */
    public RedisConnections(
            Map<String, RedisConnectionConfig> configs,
            String defaultName,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            int stringVariableLimit) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        try {
            this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
            Objects.requireNonNull(configs, "configs");
            if (configs.isEmpty()) {
                throw new IllegalArgumentException("Redis connector: at least one connection must be configured");
            }
            Map<String, RedisConnection> created = new LinkedHashMap<>();
            configs.forEach((name, config) -> {
                if (!name.equals(config.name())) {
                    throw new IllegalArgumentException("Redis connector: connection key '%s' differs from its name '%s'"
                            .formatted(name, config.name()));
                }
                created.put(name, new RedisConnection(config, failureHandler, dispatcher));
            });
            if (defaultName != null && !defaultName.isBlank()) {
                if (!created.containsKey(defaultName)) {
                    throw new IllegalArgumentException(
                            "Redis connector: default connection '%s' is not configured; connections: %s"
                                    .formatted(defaultName, created.keySet()));
                }
                this.defaultName = defaultName;
            } else if (created.size() == 1) {
                this.defaultName = created.keySet().iterator().next();
            } else {
                this.defaultName = null;
            }
            this.connections = Map.copyOf(created);
        } catch (RuntimeException e) {
            // the dispatcher is owned by the object that is not going to exist
            dispatcher.close();
            throw e;
        }
        this.dispatcher = dispatcher;
    }

    /**
     * The connection with this name, or the default connection for a {@code null} or blank name.
     *
     * @throws IllegalArgumentException when the name is unknown, or no name is given and there is no default
     */
    public RedisConnection get(String name) {
        if (name == null || name.isBlank()) {
            if (defaultName == null) {
                throw new IllegalArgumentException(
                        "Redis connector: several connections are configured %s: name one (parameter 'connection') or set the default connection"
                                .formatted(names()));
            }
            return connections.get(defaultName);
        }
        RedisConnection connection = connections.get(name);
        if (connection == null) {
            throw new IllegalArgumentException(
                    "Redis connector: unknown connection '%s'; configured: %s".formatted(name, names()));
        }
        return connection;
    }

    /** The longest text the delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    public List<String> names() {
        return connections.keySet().stream().sorted().toList();
    }

    public Collection<RedisConnection> all() {
        return connections.values();
    }

    /**
     * Sends the queued after-commit commands (at most the dispatcher's shutdown timeout; the rest is reported to the
     * failure handler), then closes every connection.
     */
    @Override
    public void close() {
        try {
            dispatcher.close();
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                connections.values().forEach(RedisConnection::close);
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        connections.values().forEach(RedisConnection::close);
    }
}
