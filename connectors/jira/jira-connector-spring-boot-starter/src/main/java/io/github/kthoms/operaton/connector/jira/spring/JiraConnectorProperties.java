/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.spring;

import io.github.kthoms.operaton.connector.jira.JiraInstanceConfig;
import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.jira.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.jira")
public class JiraConnectorProperties {

    /** Instance used when a call names none; optional when exactly one instance is configured. */
    private String defaultInstance;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object
     * value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = JiraInstanceRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named Jira instances. */
    private Map<String, JiraInstanceConfig> instances = new LinkedHashMap<>();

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

    public Map<String, JiraInstanceConfig> getInstances() {
        return instances;
    }

    public void setInstances(Map<String, JiraInstanceConfig> instances) {
        this.instances = instances;
    }
}
