/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.spring;

import io.github.kthoms.operaton.connector.graphql.GraphqlEndpointConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.graphql.*}; they only map onto the plugin's
 * configuration, which the registry validates at startup (CFG-2).
 */
@ConfigurationProperties(prefix = GraphqlProperties.PREFIX)
public class GraphqlProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.graphql";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** Endpoint used when a call names none; optional when exactly one endpoint is configured. */
    private String defaultEndpoint;

    /** The named endpoint configurations. */
    private Map<String, GraphqlEndpointConfig> endpoints = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultEndpoint() {
        return defaultEndpoint;
    }

    public void setDefaultEndpoint(String defaultEndpoint) {
        this.defaultEndpoint = defaultEndpoint;
    }

    public Map<String, GraphqlEndpointConfig> getEndpoints() {
        return endpoints;
    }

    public void setEndpoints(Map<String, GraphqlEndpointConfig> endpoints) {
        this.endpoints = endpoints;
    }
}
