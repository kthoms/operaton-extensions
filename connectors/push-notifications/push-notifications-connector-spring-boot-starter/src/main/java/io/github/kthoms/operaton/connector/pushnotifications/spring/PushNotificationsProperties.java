/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.spring;

import io.github.kthoms.operaton.connector.pushnotifications.PushProviderConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.push-notifications.*}; they only map onto the connector's configuration. */
@ConfigurationProperties(prefix = PushNotificationsProperties.PREFIX)
public class PushNotificationsProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.push-notifications";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** Provider configuration used when a task names none; optional when exactly one is configured. */
    private String defaultConfig;

    /** The named provider configurations. */
    private Map<String, PushProviderConfig> providers = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultConfig() {
        return defaultConfig;
    }

    public void setDefaultConfig(String defaultConfig) {
        this.defaultConfig = defaultConfig;
    }

    public Map<String, PushProviderConfig> getProviders() {
        return providers;
    }

    public void setProviders(Map<String, PushProviderConfig> providers) {
        this.providers = providers;
    }
}
