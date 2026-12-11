/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.spring;

import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties under {@code operaton.extensions.connector.elasticsearch}. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.elasticsearch")
public class ElasticsearchConnectorProperties {

    /** Enables the Elasticsearch connector. */
    private boolean enabled = true;

    /** The connections by name; a call that names none uses "default", or the only one. */
    private Map<String, ElasticsearchConnectionProperties> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, ElasticsearchConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, ElasticsearchConnectionProperties> connections) {
        this.connections = connections;
    }
}
