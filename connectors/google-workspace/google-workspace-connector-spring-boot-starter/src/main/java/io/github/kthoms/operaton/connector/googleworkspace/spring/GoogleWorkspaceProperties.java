/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.spring;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleAccountConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.google-workspace.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.google-workspace")
public class GoogleWorkspaceProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /** The named account configurations. */
    private Map<String, GoogleAccountConfig> accounts = new LinkedHashMap<>();

    public String getDefaultAccount() {
        return defaultAccount;
    }

    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    public Map<String, GoogleAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, GoogleAccountConfig> accounts) {
        this.accounts = accounts;
    }
}
