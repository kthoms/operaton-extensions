/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.spring;

import io.github.kthoms.operaton.connector.opensearch.OpenSearchConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties under {@code operaton.extensions.connector.opensearch}. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.opensearch")
public class OpenSearchConnectorProperties {

    /** Enables the OpenSearch connector. */
    private boolean enabled = true;

    /** The connections by name; a call that names none uses "default", or the only one. */
    private Map<String, OpenSearchConnectionProperties> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, OpenSearchConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, OpenSearchConnectionProperties> connections) {
        this.connections = connections;
    }
}
