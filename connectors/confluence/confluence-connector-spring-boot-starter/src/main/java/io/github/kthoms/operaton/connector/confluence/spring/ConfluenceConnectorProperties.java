/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.spring;

import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceConfig;
import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.confluence.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.confluence")
public class ConfluenceConnectorProperties {

    /** Instance used when a call names none; optional when exactly one instance is configured. */
    private String defaultInstance;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object
     * value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = ConfluenceInstanceRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named Confluence instances. */
    private Map<String, ConfluenceInstanceConfig> instances = new LinkedHashMap<>();

    public String getDefaultInstance() {
        return defaultInstance;
    }

    public void setDefaultInstance(String defaultInstance) {
        this.defaultInstance = defaultInstance;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, ConfluenceInstanceConfig> getInstances() {
        return instances;
    }

    public void setInstances(Map<String, ConfluenceInstanceConfig> instances) {
        this.instances = instances;
    }
}
