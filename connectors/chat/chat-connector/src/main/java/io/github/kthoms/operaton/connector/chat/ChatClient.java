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

    /** Default length the response body is cut to: 2000, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed limit: 4000, the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private final String name;
    private final ChatChannelConfig config;
    private final ChatProvider provider;
    private final ChatAdapter adapter;
    private final int stringVariableLimit;

    /**
     * @param name the channel name, used in log and error messages
     * @param config the validated configuration
     * @throws ChatException when the configuration is invalid
     */
    public ChatClient(String name, ChatChannelConfig config) {
        this(name, config, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param name the channel name, used in log and error messages
     * @param config the validated configuration
     * @param stringVariableLimit length {@link ChatResult#responseBody()} is cut to, 1 to 4000, so it fits
     *     a string variable
     * @throws ChatException when the configuration is invalid or the limit is outside 1 to 4000
     */
    public ChatClient(String name, ChatChannelConfig config, int stringVariableLimit) {
        this(name, config, stringVariableLimit, Sleeper.real());
    }

    ChatClient(String name, ChatChannelConfig config, Sleeper sleeper) {
        this(name, config, DEFAULT_STRING_VARIABLE_LIMIT, sleeper);
    }

    ChatClient(String name, ChatChannelConfig callerConfig, int stringVariableLimit, Sleeper sleeper) {
        this.stringVariableLimit = checkStringVariableLimit(stringVariableLimit);
        // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
        ChatChannelConfig config = callerConfig.copy();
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

    /** The length {@link ChatResult#responseBody()} is cut to. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * Checks a configured string-variable limit.
     *
     * @return the limit
     * @throws ChatException unless it is between 1 and {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    static int checkStringVariableLimit(int limit) {
        if (limit < 1 || limit > MAX_STRING_VARIABLE_LIMIT) {
            throw new ChatException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + ", was " + limit + ": the engine stores a string variable in ACT_RU_VARIABLE.TEXT_, "
                    + "2000 characters on Oracle and 4000 on the other databases; no supported database stores more");
        }
        return limit;
    }

    /**
     * The first {@code limit} characters of {@code text}, one fewer when the last of them is a high surrogate: the
     * result never ends in half a surrogate pair. Package-private for the test.
     */
    static String cut(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        return text.substring(0, end);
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
        ChatResult answer = adapter.send(message, channel);
        ChatResult result = answer.responseBody().length() <= stringVariableLimit
                ? answer
                : new ChatResult(
                        answer.ok(),
                        answer.messageId(),
                        answer.threadId(),
                        answer.channel(),
                        answer.status(),
                        answer.provider(),
                        cut(answer.responseBody(), stringVariableLimit));
        LOG.debug("Posted a message through chat channel '{}' ({}): HTTP {}", name, provider.id(), result.status());
        return result;
    }
}
