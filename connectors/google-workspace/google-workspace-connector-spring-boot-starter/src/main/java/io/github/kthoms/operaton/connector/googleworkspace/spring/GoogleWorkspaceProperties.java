/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.spring;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleAccountConfig;
import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspacePlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.google-workspace.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.google-workspace")
public class GoogleWorkspaceProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /**
     * Longest text result the delegate stores as a string variable (1 to 4000); longer text is stored as a
     * JSON object value. Default 2000, the engine's text column on Oracle; 4000 fits the other databases.
     */
    private int stringVariableLimit = GoogleWorkspacePlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named account configurations. */
    private Map<String, GoogleAccountConfig> accounts = new LinkedHashMap<>();

    public String getDefaultAccount() {
        return defaultAccount;
    }

    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, GoogleAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, GoogleAccountConfig> accounts) {
        this.accounts = accounts;
    }
}
