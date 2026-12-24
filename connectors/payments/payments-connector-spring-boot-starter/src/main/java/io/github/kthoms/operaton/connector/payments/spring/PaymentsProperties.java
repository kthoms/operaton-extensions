/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.spring;

import io.github.kthoms.operaton.connector.payments.PaymentsConfig;
import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.payments.*}; they only map onto the registry's configuration, which
 * validates it (CFG-2).
 */
@ConfigurationProperties(prefix = PaymentsProperties.PREFIX)
public class PaymentsProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.payments";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** Connection used when a call names none; optional when exactly one connection is configured. */
    private String defaultConnection;

    /**
     * Longest text a delegate stores as a string variable (1 to 4000). Default 2000, the engine's text column on
     * Oracle; 4000 fits the other databases.
     */
    private int stringVariableLimit = PaymentsRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named connections (one provider and its credentials each). */
    private Map<String, PaymentsConfig> connections = new LinkedHashMap<>();

    /** The endpoint that receives the providers' notifications. */
    private final Notification notification = new Notification();

    /** The notification endpoint. */
    public static class Notification {

        /** Whether the endpoint is registered in a servlet web application. Off by default. */
        private boolean enabled;

        /** The path prefix; the connection name is appended: {@code <path>/<connection>}. */
        private String path = "/operaton-payments/notifications";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }
    }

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

    public Map<String, PaymentsConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, PaymentsConfig> connections) {
        this.connections = connections;
    }

    public Notification getNotification() {
        return notification;
    }

    /**
     * Maps the properties onto a new registry; the values are only copied, validation is the registry's.
     *
     * @return the registry
     */
    public PaymentsRegistry toRegistry() {
        return new PaymentsRegistry(connections, defaultConnection, stringVariableLimit);
    }
}
