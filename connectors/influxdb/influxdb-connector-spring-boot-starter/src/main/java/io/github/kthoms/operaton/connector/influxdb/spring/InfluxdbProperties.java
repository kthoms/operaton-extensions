/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.spring;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbInstance;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbPlugin;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.influxdb.*}; they only map onto the plugin's
 * settings, which the plugin validates when the engine starts. Connections are named; a call selects
 * one with its {@code connection} input (default {@code default}).
 */
@ConfigurationProperties(prefix = InfluxdbProperties.PREFIX)
public class InfluxdbProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.influxdb";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The longest text a delegate stores as a plain string variable (1 to 4000, default 2000). */
    private int stringVariableLimit = InfluxdbRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * The connections by name; each has a {@code url}, a {@code token}, an {@code org} and optional
     * settings (bucket, timeouts, size limits, TLS).
     */
    private Map<String, InfluxdbInstance> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, InfluxdbInstance> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, InfluxdbInstance> connections) {
        this.connections = connections;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the
     * plugin's.
     *
     * @return the plugin
     */
    public InfluxdbPlugin toPlugin() {
        InfluxdbPlugin plugin = new InfluxdbPlugin();
        plugin.setConnections(connections);
        plugin.setStringVariableLimit(stringVariableLimit);
        return plugin;
    }
}
