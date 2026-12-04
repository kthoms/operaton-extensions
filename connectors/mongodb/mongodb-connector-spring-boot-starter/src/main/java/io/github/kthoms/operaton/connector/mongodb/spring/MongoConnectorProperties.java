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
package io.github.kthoms.operaton.connector.mongodb.spring;

import io.github.kthoms.operaton.connector.mongodb.MongoConnectionProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code operaton.extensions.connector.mongodb.*}. Connections are named; a call selects one with its
 * {@code connection} input (default {@code default}).
 */
@ConfigurationProperties(prefix = "operaton.extensions.connector.mongodb")
public class MongoConnectorProperties {

    /** Enables the MongoDB connector. */
    private boolean enabled = true;

    /**
     * The connections by name. Each has a {@code uri} (the connector builds a client) or a {@code bean-name} (an
     * existing {@code MongoClient} bean).
     */
    private Map<String, MongoConnectionProperties> connections = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, MongoConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, MongoConnectionProperties> connections) {
        this.connections = connections;
    }
}
