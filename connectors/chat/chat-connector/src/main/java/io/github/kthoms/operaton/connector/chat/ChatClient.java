/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends {@link ChatMessage}s through one configured channel. Obtain it from
 * {@link ChatChannelRegistry#channel(String)}, or create one directly for use outside the engine.
 *
 * <p>Thread-safe: the configuration is not modified, and the underlying HTTP client is shared by
 * all callers. A call blocks for the HTTP round trip and, on HTTP 429, for the provider's
 * {@code Retry-After} up to {@code max-retry-wait}, {@code max-retries} times.
 */
public final class ChatClient {

    private static final Logger LOG = LoggerFactory.getLogger(ChatClient.class);

    private final String name;
    private final ChatChannelConfig config;
    private final ChatProvider provider;
    private final ChatAdapter adapter;

    /**
     * @param name the channel name, used in log and error messages
     * @param config the validated configuration
     * @throws ChatException when the configuration is invalid
     */
    public ChatClient(String name, ChatChannelConfig config) {
        this(name, config, Sleeper.real());
    }

    ChatClient(String name, ChatChannelConfig config, Sleeper sleeper) {
        config.validate(name);
        this.name = name;
        this.config = config;
        this.provider = config.providerType();
        HttpTransport transport = new HttpTransport(name, config, provider, sleeper);
        this.adapter = switch (provider) {
            case SLACK_WEBHOOK, SLACK_API -> new SlackAdapter(config, provider, transport);
            case TEAMS_WEBHOOK -> new TeamsAdapter(config, transport);
            case MATTERMOST_WEBHOOK, MATTERMOST_API -> new MattermostAdapter(config, provider, transport);
            case GENERIC_WEBHOOK -> new GenericAdapter(config, transport);
        };
    }

    /** The channel name. */
    public String name() {
        return name;
    }

    /** The provider of this channel. */
    public ChatProvider provider() {
        return provider;
    }

    /**
     * Posts the message.
     *
     * @return the provider's answer for an accepted message
     * @throws ChatSendException when the chat system rejects it (HTTP 4xx/5xx, Slack {@code ok:false})
     * @throws ChatRateLimitedException when HTTP 429 persists after the bounded retries
     * @throws ChatException for a message the provider cannot express, or a transport failure
     */
    public ChatResult send(ChatMessage message) {
        String channel = message.channel() != null ? message.channel() : config.getDefaultChannel();
        ChatResult result = adapter.send(message, channel);
        LOG.debug("Posted a message through chat channel '{}' ({}): HTTP {}", name, provider.id(), result.status());
        return result;
    }
}
