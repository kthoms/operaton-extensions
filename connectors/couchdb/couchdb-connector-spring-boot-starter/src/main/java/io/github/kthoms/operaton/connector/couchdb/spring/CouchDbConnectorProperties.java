/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.spring;

import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties under {@code operaton.extensions.connector.couchdb}. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.couchdb")
public class CouchDbConnectorProperties {

    /** Enables the CouchDB connector. */
    private boolean enabled = true;

    /** The connections by name; a call that names none uses "default", or the only one. */
    private Map<String, CouchDbConnectionProperties> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, CouchDbConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, CouchDbConnectionProperties> connections) {
        this.connections = connections;
    }
}
