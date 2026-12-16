/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.spring;

import io.github.kthoms.operaton.connector.chat.ChatChannelConfig;
import io.github.kthoms.operaton.connector.chat.ChatClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.chat.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.chat")
public class ChatConnectorProperties {

    /** Channel configuration used when a call names none; optional when exactly one channel is configured. */
    private String defaultConfig;

    /**
     * Length the responseBody result is cut to (1 to 4000), so it fits a string variable. Default 2000, the
     * engine's text column on Oracle; 4000 fits the other databases.
     */
    private int stringVariableLimit = ChatClient.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named channel configurations. */
    private Map<String, ChatChannelConfig> channels = new LinkedHashMap<>();

    public String getDefaultConfig() {
        return defaultConfig;
    }

    public void setDefaultConfig(String defaultConfig) {
        this.defaultConfig = defaultConfig;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, ChatChannelConfig> getChannels() {
        return channels;
    }

    public void setChannels(Map<String, ChatChannelConfig> channels) {
        this.channels = channels;
    }
}
