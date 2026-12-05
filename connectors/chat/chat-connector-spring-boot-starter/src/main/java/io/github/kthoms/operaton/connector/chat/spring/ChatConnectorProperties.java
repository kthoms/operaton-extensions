/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.spring;

import io.github.kthoms.operaton.connector.chat.ChatChannelConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.chat.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.chat")
public class ChatConnectorProperties {

    /** Channel configuration used when a call names none; optional when exactly one channel is configured. */
    private String defaultConfig;

    /** The named channel configurations. */
    private Map<String, ChatChannelConfig> channels = new LinkedHashMap<>();

    public String getDefaultConfig() {
        return defaultConfig;
    }

    public void setDefaultConfig(String defaultConfig) {
        this.defaultConfig = defaultConfig;
    }

    public Map<String, ChatChannelConfig> getChannels() {
        return channels;
    }

    public void setChannels(Map<String, ChatChannelConfig> channels) {
        this.channels = channels;
    }
}
