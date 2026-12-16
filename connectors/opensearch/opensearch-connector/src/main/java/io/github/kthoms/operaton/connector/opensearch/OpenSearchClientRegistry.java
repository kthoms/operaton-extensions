/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The named connections of an engine. A call that names no connection uses {@value #DEFAULT_NAME}, or the only
 * connection when there is exactly one. Immutable after construction; thread-safe.
 */
public final class OpenSearchClientRegistry implements AutoCloseable {

    public static final String DEFAULT_NAME = "default";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, OpenSearchConnection> connections = new LinkedHashMap<>();

    /**
     * @param properties the connections by name; every entry is copied and the copy validated now, so later changes
     *     to the caller's objects do not reach the connections
     * @throws OpenSearchConnectorException when a connection is invalid
     */
    public OpenSearchClientRegistry(Map<String, OpenSearchConnectionProperties> properties) {
        properties.forEach((name, p) -> {
            if (p == null) {
                throw new OpenSearchConnectorException("Connection '" + name + "' has no settings");
            }
            connections.put(name, new OpenSearchConnection(name, p.copy(), JSON));
        });
    }

    public Set<String> names() {
        return connections.keySet();
    }

    /**
     * The connection called {@code name}.
     *
     * @param name the name, or {@code null} for the default connection
     * @throws OpenSearchConnectorException when there is no such connection
     */
    public OpenSearchConnection connection(String name) {
        if (connections.isEmpty()) {
            throw new OpenSearchConnectorException("No OpenSearch connections are configured");
        }
        String wanted = name;
        if (wanted == null || wanted.isBlank()) {
            if (connections.containsKey(DEFAULT_NAME)) {
                wanted = DEFAULT_NAME;
            } else if (connections.size() == 1) {
                wanted = connections.keySet().iterator().next();
            } else {
                throw new OpenSearchConnectorException(
                        "No 'connection' given and there is no connection called 'default'; configured: "
                                + connections.keySet());
            }
        }
        OpenSearchConnection connection = connections.get(wanted);
        if (connection == null) {
            throw new OpenSearchConnectorException(
                    "Unknown OpenSearch connection '" + wanted + "'; configured: " + connections.keySet());
        }
        return connection;
    }

    /** Releases the connections. The JDK HTTP client holds no resources that need closing; idempotent. */
    @Override
    public void close() {
        // nothing to release: java.net.http.HttpClient has no close on the Java 17 baseline
    }
}
