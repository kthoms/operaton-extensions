/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.spring;

import io.github.kthoms.operaton.connector.ldap.LdapConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code operaton.extensions.connector.ldap.*}. Connections are named; a call selects one with its {@code connection}
 * input (default {@code default}).
 */
@ConfigurationProperties(prefix = "operaton.extensions.connector.ldap")
public class LdapConnectorProperties {

    /** Enables the LDAP connector. */
    private boolean enabled = true;

    /** The directory connections by name, each with a {@code url}, bind credentials and a base DN. */
    private Map<String, LdapConnectionProperties> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, LdapConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, LdapConnectionProperties> connections) {
        this.connections = connections;
    }
}
