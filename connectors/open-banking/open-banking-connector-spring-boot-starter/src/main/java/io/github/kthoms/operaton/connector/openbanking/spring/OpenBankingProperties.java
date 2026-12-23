/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.spring;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingConfig;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.open-banking.*}; they only map onto the registry's configuration,
 * which validates it (CFG-2).
 */
@ConfigurationProperties(prefix = OpenBankingProperties.PREFIX)
public class OpenBankingProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.open-banking";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** Connection used when a call names none; optional when exactly one connection is configured. */
    private String defaultConnection;

    /**
     * Longest text a delegate stores as a string variable (1 to 4000). Default 2000, the engine's text column on
     * Oracle; 4000 fits the other databases.
     */
    private int stringVariableLimit = OpenBankingRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named connections (one provider and its credentials each). */
    private Map<String, OpenBankingConfig> connections = new LinkedHashMap<>();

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

    public Map<String, OpenBankingConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, OpenBankingConfig> connections) {
        this.connections = connections;
    }

    /**
     * Maps the properties onto a new registry; the values are only copied, validation is the registry's.
     *
     * @return the registry
     */
    public OpenBankingRegistry toRegistry() {
        return new OpenBankingRegistry(connections, defaultConnection, stringVariableLimit);
    }
}
