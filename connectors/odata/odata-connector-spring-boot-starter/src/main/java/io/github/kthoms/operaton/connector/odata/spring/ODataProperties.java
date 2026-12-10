/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.spring;

import io.github.kthoms.operaton.connector.odata.ODataServiceConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.odata.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.odata")
public class ODataProperties {

    /** Service used when a call names none; optional when exactly one service is configured. */
    private String defaultService;

    /** The named service configurations. */
    private Map<String, ODataServiceConfig> services = new LinkedHashMap<>();

    public String getDefaultService() {
        return defaultService;
    }

    public void setDefaultService(String defaultService) {
        this.defaultService = defaultService;
    }

    public Map<String, ODataServiceConfig> getServices() {
        return services;
    }

    public void setServices(Map<String, ODataServiceConfig> services) {
        this.services = services;
    }
}
