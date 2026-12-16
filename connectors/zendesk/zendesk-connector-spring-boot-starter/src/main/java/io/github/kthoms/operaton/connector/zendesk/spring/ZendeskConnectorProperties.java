/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.spring;

import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceConfig;
import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.zendesk.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.zendesk")
public class ZendeskConnectorProperties {

    /** Instance used when a call names none; optional when exactly one instance is configured. */
    private String defaultInstance;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object
     * value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = ZendeskInstanceRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named Zendesk instances. */
    private Map<String, ZendeskInstanceConfig> instances = new LinkedHashMap<>();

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

    public Map<String, ZendeskInstanceConfig> getInstances() {
        return instances;
    }

    public void setInstances(Map<String, ZendeskInstanceConfig> instances) {
        this.instances = instances;
    }
}
