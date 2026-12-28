/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling.spring;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountConfig;
import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.stripe-billing.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.stripe-billing")
public class StripeBillingProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /**
     * Longest text a delegate stores as a string variable (1 to 4000). Default 2000, the engine's text column on
     * Oracle; 4000 fits the other databases.
     */
    private int stringVariableLimit = StripeAccountRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named accounts (one API key each). */
    private Map<String, StripeAccountConfig> accounts = new LinkedHashMap<>();

    public String getDefaultAccount() {
        return defaultAccount;
    }

    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    public Map<String, StripeAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, StripeAccountConfig> accounts) {
        this.accounts = accounts;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }
}
