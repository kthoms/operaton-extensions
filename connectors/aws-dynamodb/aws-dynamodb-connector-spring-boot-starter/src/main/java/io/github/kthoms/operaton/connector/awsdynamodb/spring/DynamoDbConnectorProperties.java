/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.spring;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionConfig;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.aws-dynamodb.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.aws-dynamodb")
public class DynamoDbConnectorProperties {

    /** Connection used when a call names none; optional when exactly one connection is configured. */
    private String defaultConnection;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object
     * value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = DynamoDbConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named connections. */
    private Map<String, DynamoDbConnectionConfig> connections = new LinkedHashMap<>();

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

    public Map<String, DynamoDbConnectionConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, DynamoDbConnectionConfig> connections) {
        this.connections = connections;
    }
}
