/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.spring;

import io.github.kthoms.operaton.connector.jwt.JwtKeyConfig;
import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.jwt.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.jwt")
public class JwtProperties {

    /**
     * Whether the starter registers the plugin and the delegates; default {@code true}. Read by the
     * auto-configuration's {@code @ConditionalOnProperty}; declared here for the configuration metadata.
     */
    private boolean enabled = true;

    /** Key used when a call names none; optional when exactly one key is configured. */
    private String defaultKey;

    /** The longest text a delegate stores as a string variable; default 2000, 1 to 4000. */
    private int stringVariableLimit = JwtKeyRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named key configurations. */
    private Map<String, JwtKeyConfig> keys = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultKey() {
        return defaultKey;
    }

    public void setDefaultKey(String defaultKey) {
        this.defaultKey = defaultKey;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, JwtKeyConfig> getKeys() {
        return keys;
    }

    public void setKeys(Map<String, JwtKeyConfig> keys) {
        this.keys = keys;
    }
}
