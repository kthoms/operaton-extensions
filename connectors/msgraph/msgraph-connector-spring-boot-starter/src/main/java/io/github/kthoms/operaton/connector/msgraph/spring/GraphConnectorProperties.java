/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.spring;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountConfig;
import io.github.kthoms.operaton.connector.msgraph.GraphConnectorPlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.msgraph.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.msgraph")
public class GraphConnectorProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /**
     * Longest text result a delegate stores as a string variable (1 to 4000); longer text is stored as a
     * JSON object value. Default 2000, the engine's text column on Oracle; 4000 fits the other databases.
     */
    private int stringVariableLimit = GraphConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named accounts (Entra ID app registrations). */
    private Map<String, GraphAccountConfig> accounts = new LinkedHashMap<>();

    public String getDefaultAccount() {
        return defaultAccount;
    }

    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    public Map<String, GraphAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, GraphAccountConfig> accounts) {
        this.accounts = accounts;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }
}
