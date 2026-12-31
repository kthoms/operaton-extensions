/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The named connections of an engine. A call that names no connection uses {@value #DEFAULT_NAME}, or the only
 * connection when there is exactly one. Immutable after construction; thread-safe.
 */
public final class CouchDbClientRegistry implements AutoCloseable {

    public static final String DEFAULT_NAME = "default";

    private volatile boolean closed;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, CouchDbConnection> connections = new LinkedHashMap<>();

    /**
     * @param properties the connections by name; every entry is copied and the copy validated now, so later changes
     *     to the caller's objects do not reach the connections
     * @throws CouchDbConnectorException when a connection is invalid
     */
    public CouchDbClientRegistry(Map<String, CouchDbConnectionProperties> properties) {
        properties.forEach((name, p) -> {
            if (p == null) {
                throw new CouchDbConnectorException("Connection '" + name + "' has no settings");
            }
            connections.put(name, new CouchDbConnection(name, p.copy(), JSON));
        });
    }

    public Set<String> names() {
        return connections.keySet();
    }

    /**
     * The connection called {@code name}.
     *
     * @param name the name, or {@code null} for the default connection
     * @throws CouchDbConnectorException when there is no such connection
     */
    public CouchDbConnection connection(String name) {
        if (closed) {
            throw new IllegalStateException("The CouchDB client registry is closed (its plugin or owner closed it)");
        }
        if (connections.isEmpty()) {
            throw new CouchDbConnectorException("No CouchDB connections are configured");
        }
        String wanted = name;
        if (wanted == null || wanted.isBlank()) {
            if (connections.containsKey(DEFAULT_NAME)) {
                wanted = DEFAULT_NAME;
            } else if (connections.size() == 1) {
                wanted = connections.keySet().iterator().next();
            } else {
                throw new CouchDbConnectorException(
                        "No 'connection' given and there is no connection called 'default'; configured: "
                                + connections.keySet());
            }
        }
        CouchDbConnection connection = connections.get(wanted);
        if (connection == null) {
            throw new CouchDbConnectorException(
                    "Unknown CouchDB connection '" + wanted + "'; configured: " + connections.keySet());
        }
        return connection;
    }

    /** Releases the connections. The JDK HTTP client holds no resources that need closing; idempotent. */
    @Override
    public void close() {
        // no socket to release: java.net.http.HttpClient has no close on the Java 17 baseline; a closed registry
        // refuses further calls instead of serving them after its owner shut it down
        closed = true;
    }

    /** Whether {@link #close()} was called. */
    public boolean isClosed() {
        return closed;
    }
}
