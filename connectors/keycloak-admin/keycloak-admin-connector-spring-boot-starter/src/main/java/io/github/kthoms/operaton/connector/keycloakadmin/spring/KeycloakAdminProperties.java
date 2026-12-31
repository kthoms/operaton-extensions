/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.spring;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminConnectionConfig;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.keycloak-admin.*}; they only map onto the plugin's
 * configuration.
 */
@ConfigurationProperties("operaton.extensions.connector.keycloak-admin")
public class KeycloakAdminProperties {

    /** Whether the connector is registered; default {@code true}. */
    private boolean enabled = true;

    /** Connection used when a call names none; optional when exactly one connection is configured. */
    private String defaultConnection;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object
     * value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = KeycloakAdminRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named connections: a Keycloak server, the realm whose users are managed and a service-account client. */
    private Map<String, KeycloakAdminConnectionConfig> connections = new LinkedHashMap<>();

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

    public Map<String, KeycloakAdminConnectionConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, KeycloakAdminConnectionConfig> connections) {
        this.connections = connections;
    }
}
