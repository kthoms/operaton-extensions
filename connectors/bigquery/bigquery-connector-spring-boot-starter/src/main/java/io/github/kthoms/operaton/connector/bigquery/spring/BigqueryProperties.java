/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.spring;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionConfig;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.bigquery.*}; they only map onto the plugin's settings, which the
 * registry validates (CFG-2).
 */
@ConfigurationProperties(prefix = BigqueryProperties.PREFIX)
public class BigqueryProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.bigquery";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** Connection used when a call names none; optional when exactly one connection is configured. */
    private String defaultConnection;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object value
     * (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = BigqueryConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named connections. */
    private Map<String, BigqueryConnectionConfig> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultConnection() {
        return defaultConnection;
    }

    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, BigqueryConnectionConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, BigqueryConnectionConfig> connections) {
        this.connections = connections;
    }
}
