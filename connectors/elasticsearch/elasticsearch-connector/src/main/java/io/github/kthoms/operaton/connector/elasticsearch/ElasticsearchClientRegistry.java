/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The named connections of an engine. A call that names no connection uses {@value #DEFAULT_NAME}, or the only
 * connection when there is exactly one. Immutable after construction; thread-safe.
 */
public final class ElasticsearchClientRegistry implements AutoCloseable {

    public static final String DEFAULT_NAME = "default";

    private final Map<String, ElasticsearchConnection> connections = new LinkedHashMap<>();

    /**
     * @param properties the connections by name; every entry is copied and the copy validated now, so later changes
     *     to the caller's objects do not reach the connections
     * @throws ElasticsearchConnectorException when a connection is invalid
     */
    public ElasticsearchClientRegistry(Map<String, ElasticsearchConnectionProperties> properties) {
        try {
            properties.forEach((name, p) -> {
                if (p == null) {
                    throw new ElasticsearchConnectorException("Connection '" + name + "' has no settings");
                }
                connections.put(name, new ElasticsearchConnection(name, p.copy()));
            });
        } catch (RuntimeException e) {
            // one invalid connection must not leak the clients of the ones built before it
            closeAll(e);
            throw e;
        }
    }

    public Set<String> names() {
        return connections.keySet();
    }

    /**
     * The connection called {@code name}.
     *
     * @param name the name, or {@code null} for the default connection
     * @throws ElasticsearchConnectorException when there is no such connection
     */
    public ElasticsearchConnection connection(String name) {
        if (connections.isEmpty()) {
            throw new ElasticsearchConnectorException("No Elasticsearch connections are configured");
        }
        String wanted = name;
        if (wanted == null || wanted.isBlank()) {
            if (connections.containsKey(DEFAULT_NAME)) {
                wanted = DEFAULT_NAME;
            } else if (connections.size() == 1) {
                wanted = connections.keySet().iterator().next();
            } else {
                throw new ElasticsearchConnectorException(
                        "No 'connection' given and there is no connection called 'default'; configured: "
                                + connections.keySet());
            }
        }
        ElasticsearchConnection connection = connections.get(wanted);
        if (connection == null) {
            throw new ElasticsearchConnectorException(
                    "Unknown Elasticsearch connection '" + wanted + "'; configured: " + connections.keySet());
        }
        return connection;
    }

    /** Releases the connections (their HTTP clients and threads). Idempotent. */
    @Override
    public void close() {
        closeAll(null);
    }

    private void closeAll(RuntimeException primary) {
        ElasticsearchConnectorException failure = null;
        for (ElasticsearchConnection connection : connections.values()) {
            try {
                connection.close();
            } catch (ElasticsearchConnectorException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            if (primary != null) {
                primary.addSuppressed(failure);
            } else {
                throw failure;
            }
        }
    }
}
