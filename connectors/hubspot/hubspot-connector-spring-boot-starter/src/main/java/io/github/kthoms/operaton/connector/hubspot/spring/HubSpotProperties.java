/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.spring;

import io.github.kthoms.operaton.connector.hubspot.HubSpotAccountConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.hubspot.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.hubspot")
public class HubSpotProperties {

    /**
     * Whether the starter registers the plugin and the delegate; default {@code true}. Read by the
     * auto-configuration's {@code @ConditionalOnProperty}; declared here for the configuration metadata.
     */
    private boolean enabled = true;

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /** The named account configurations. */
    private Map<String, HubSpotAccountConfig> accounts = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultAccount() {
        return defaultAccount;
    }

    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    public Map<String, HubSpotAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, HubSpotAccountConfig> accounts) {
        this.accounts = accounts;
    }
}
