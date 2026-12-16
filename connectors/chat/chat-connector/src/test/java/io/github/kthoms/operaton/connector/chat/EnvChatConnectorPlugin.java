/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its channels from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvChatConnectorPlugin extends ChatConnectorPlugin {

    public EnvChatConnectorPlugin() {
        this(System::getenv);
    }

    EnvChatConnectorPlugin(UnaryOperator<String> env) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("slack-webhook");
        config.setWebhookUrl(env.apply("CHAT_WEBHOOK_URL"));
        setChannels(Map.of("default", config));
    }
}
