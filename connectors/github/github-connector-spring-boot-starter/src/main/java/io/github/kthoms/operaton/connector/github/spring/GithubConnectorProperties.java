/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.spring;

import io.github.kthoms.operaton.connector.github.GithubAccountConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.github.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.github")
public class GithubConnectorProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /** The named accounts (a token, or a GitHub App installation). */
    private Map<String, GithubAccountConfig> accounts = new LinkedHashMap<>();

    public String getDefaultAccount() {
        return defaultAccount;
    }

    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    public Map<String, GithubAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, GithubAccountConfig> accounts) {
        this.accounts = accounts;
    }
}
