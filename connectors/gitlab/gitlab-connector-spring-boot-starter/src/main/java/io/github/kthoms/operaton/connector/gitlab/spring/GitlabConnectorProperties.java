/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.spring;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountConfig;
import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.gitlab.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.gitlab")
public class GitlabConnectorProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object value
     * (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = GitlabAccountRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named accounts (an instance, a token and the limits). */
    private Map<String, GitlabAccountConfig> accounts = new LinkedHashMap<>();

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

    public Map<String, GitlabAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, GitlabAccountConfig> accounts) {
        this.accounts = accounts;
    }
}
