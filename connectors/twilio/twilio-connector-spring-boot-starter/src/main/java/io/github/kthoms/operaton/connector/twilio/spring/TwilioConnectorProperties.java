/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.spring;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountConfig;
import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.twilio.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.twilio")
public class TwilioConnectorProperties {

    /** Account used when a call names none; optional when exactly one account is configured. */
    private String defaultAccount;

    /**
     * Longest text a delegate stores as a string variable, 1 to 4000: 2000 is the width of the text column on
     * Oracle, 4000 fits the other databases. A longer text is stored as a JSON object value (Spin JSON needed).
     */
    private int stringVariableLimit = TwilioAccountRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named Twilio accounts. */
    private Map<String, TwilioAccountConfig> accounts = new LinkedHashMap<>();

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

    public Map<String, TwilioAccountConfig> getAccounts() {
        return accounts;
    }

    public void setAccounts(Map<String, TwilioAccountConfig> accounts) {
        this.accounts = accounts;
    }
}
