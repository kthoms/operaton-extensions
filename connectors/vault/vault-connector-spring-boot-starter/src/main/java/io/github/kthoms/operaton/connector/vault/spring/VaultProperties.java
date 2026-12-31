/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.spring;

import io.github.kthoms.operaton.connector.vault.VaultConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.vault.*}: named Vault connections and the default
 * one. They only map onto {@link VaultConnectionProperties}; the connector validates every value at
 * startup (CFG-2), and an invalid or missing connection stops the application.
 *
 * <pre>
 * operaton.extensions.connector.vault:
 *   connections:
 *     default:
 *       address: https://vault.example.org:8200
 *       auth-method: approle
 *       approle:
 *         role-id: ${VAULT_ROLE_ID}
 *         secret-id: ${VAULT_SECRET_ID}
 *       string-variable-limit: 2000
 * </pre>
 *
 * <p>Every connection binds onto {@link VaultConnectionProperties}, so each of its properties
 * (including {@code string-variable-limit}, 1 to 4000, default 2000) is available per connection.
 */
@ConfigurationProperties(prefix = VaultProperties.PREFIX)
public class VaultProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.vault";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /**
     * The connection a task uses when it gives no {@code connection} input; unset means the
     * connection named {@code default}, else the only one.
     */
    private String defaultConnection;

    /** The Vault connections by name. */
    private Map<String, VaultConnectionProperties> connections = new LinkedHashMap<>();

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

    public Map<String, VaultConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, VaultConnectionProperties> connections) {
        this.connections = connections;
    }
}
