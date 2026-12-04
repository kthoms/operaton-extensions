/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.spring;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.msgraph.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.msgraph")
public class GraphConnectorProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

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
}
