/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.spring;

import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.neo4j.*}; they only map onto the settings of
 * {@link Neo4jConnectionProperties}, which the registry validates (CFG-2).
 */
@ConfigurationProperties(prefix = Neo4jProperties.PREFIX)
public class Neo4jProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.neo4j";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /**
     * The connections by name. Each has a {@code uri} (the connector builds a driver) or a {@code bean-name} (an
     * existing {@code Driver} bean).
     */
    private Map<String, Neo4jConnectionProperties> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, Neo4jConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, Neo4jConnectionProperties> connections) {
        this.connections = connections;
    }
}
