/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.spring;

import io.github.kthoms.operaton.connector.servicenow.ServiceNowInstanceConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.servicenow.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.servicenow")
public class ServiceNowProperties {

    /** Instance used when a call names none; optional when exactly one instance is configured. */
    private String defaultInstance;

    /** The named instance configurations. */
    private Map<String, ServiceNowInstanceConfig> instances = new LinkedHashMap<>();

    public String getDefaultInstance() {
        return defaultInstance;
    }

    public void setDefaultInstance(String defaultInstance) {
        this.defaultInstance = defaultInstance;
    }

    public Map<String, ServiceNowInstanceConfig> getInstances() {
        return instances;
    }

    public void setInstances(Map<String, ServiceNowInstanceConfig> instances) {
        this.instances = instances;
    }
}
