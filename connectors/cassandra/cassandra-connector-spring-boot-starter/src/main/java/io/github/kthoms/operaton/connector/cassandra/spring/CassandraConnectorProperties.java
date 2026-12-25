/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra.spring;

import io.github.kthoms.operaton.connector.cassandra.CassandraConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code operaton.extensions.connector.cassandra.*}. Connections are named; a call selects one with its
 * {@code connection} input (default {@code default}).
 */
@ConfigurationProperties(prefix = "operaton.extensions.connector.cassandra")
public class CassandraConnectorProperties {

    /** Enables the Apache Cassandra connector. */
    private boolean enabled = true;

    /**
     * The connections by name. Each has {@code contact-points} (the connector builds a session) or a {@code bean-name}
     * (an existing {@code CqlSession} bean).
     */
    private Map<String, CassandraConnectionProperties> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, CassandraConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, CassandraConnectionProperties> connections) {
        this.connections = connections;
    }
}
