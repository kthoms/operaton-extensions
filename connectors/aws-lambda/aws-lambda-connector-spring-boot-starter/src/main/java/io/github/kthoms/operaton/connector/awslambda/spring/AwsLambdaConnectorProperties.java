/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.spring;

import io.github.kthoms.operaton.connector.awslambda.LambdaConfig;
import io.github.kthoms.operaton.connector.awslambda.LambdaRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.aws-lambda.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.aws-lambda")
public class AwsLambdaConnectorProperties {

    /** Connection used when a call names none; optional when exactly one connection is configured. */
    private String defaultConnection;

    /** Longest text stored as a String variable (a longer one becomes a JSON object value), 1 to 4000. */
    private int stringVariableLimit = LambdaRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named connections. */
    private Map<String, LambdaConfig> connections = new LinkedHashMap<>();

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

    public Map<String, LambdaConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, LambdaConfig> connections) {
        this.connections = connections;
    }
}
