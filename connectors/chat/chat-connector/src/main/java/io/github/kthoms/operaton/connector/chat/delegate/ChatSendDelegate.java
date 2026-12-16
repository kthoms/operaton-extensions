/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.delegate;

import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatClient;
import io.github.kthoms.operaton.connector.chat.ChatException;
import io.github.kthoms.operaton.connector.chat.ChatField;
import io.github.kthoms.operaton.connector.chat.ChatLink;
import io.github.kthoms.operaton.connector.chat.ChatMessage;
import io.github.kthoms.operaton.connector.chat.ChatProvider;
import io.github.kthoms.operaton.connector.chat.ChatResult;
import io.github.kthoms.operaton.connector.chat.internal.ChatParams;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link JavaDelegate} alternative to the {@code chat-send} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput}),
 * and writes the results as process variables named {@code <resultPrefix><Name>} (default prefix
 * {@code chat}): {@code chatOk}, {@code chatMessageId}, {@code chatThreadId}, {@code chatChannel},
 * {@code chatStatus}, {@code chatProvider}, {@code chatResponseBody}. A text longer than the registry's
 * string-variable-limit (default 2000) is stored as an object value in the JSON data format that reads back as the
 * same string; that needs Spin JSON in the engine. A post whose result may need it is refused before the call when
 * the engine has no JSON serializer, because a failure to store the result after the post would make the job retry
 * post the message again.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the channels through the engine that runs the task.
 */
public class ChatSendDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(ChatSendDelegate.class);

    private static final int MAX_LOGGED_ID_LENGTH = 200;

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private static final int ASSUMED_WEBHOOK_ANSWER = 255;
    private static final int MAX_ID_LENGTH = 255;
    /** Results the process supplied (the channel, the thread) and the delegate hands back as they are, CFG-9. */
    private static final Set<String> PASS_THROUGH = Set.of("channel", "threadId");

    private static final int ASSUMED_API_OVERHEAD = 1024;

    /** The most characters a JSON string needs for one character of text: a {@code &#92;uXXXX} escape. */
    private static final int MAX_JSON_ESCAPE_LENGTH = 6;

    private final ChatChannelRegistry registry;

    /** Finds the channels through the engine that runs the task. */
    public ChatSendDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public ChatSendDelegate(ChatChannelRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        ChatMessage message = ChatParams.message(parameters, false, Set.of(RESULT_PREFIX));
        ChatChannelRegistry channels = registry != null ? registry : ChatChannelRegistry.current();
        ChatClient client = channels.channel(message.config());
        int limit = client.stringVariableLimit();
        // channel and threadId are stored unconverted (the process supplied them, CFG-9): they must fit as they are
        requireShort("channel", message.channel(), limit);
        requireShort("threadId", message.threadId(), limit);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int resultLength = longestResultText(client.provider(), message);
        if (resultLength > limit) {
            // posting changes the chat: find out that the engine cannot store the result now, not after the post,
            // because the job retry would post the message again
            LongText.requireStorable(
                    configuration,
                    "chat-send",
                    "the result may hold a text of "
                            + (resultLength == Integer.MAX_VALUE ? "unknown length" : resultLength + " characters")
                            + " and the string-variable-limit is only " + limit,
                    resultLength);
        }
        ChatResult result = client.send(message);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "chat"
                : configured.toString().trim();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : ChatParams.resultMap(result).entrySet()) {
            String name = prefix
                    + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                    + entry.getKey().substring(1);
            try {
                variables.put(
                        name,
                        PASS_THROUGH.contains(entry.getKey())
                                ? entry.getValue()
                                : LongText.value(entry.getValue(), limit, configuration));
            } catch (LongText.MissingSerializerException e) {
                // ERR-9: the post is confirmed, a failure now would make the job retry post the message again, so
                // this one variable stays unset (the other results are still set)
                LOG.warn(
                        "chat-send posted to channel '{}' ({}, message id '{}') but cannot store the result variable"
                                + " '{}': {} Leaving it unset.",
                        sanitise(result.channel()),
                        result.provider(),
                        sanitise(result.messageId()),
                        name,
                        e.getMessage());
            }
        }
        variables.forEach(execution::setVariable);
    }

    /**
     * The length of the longest result text of this post, known before the call. The message id and the provider id are
     * assumed to fit 255 characters (the channel and the thread id are stored unconverted and checked before the call). The answer ({@code responseBody}) of a Slack, Teams or Mattermost webhook is
     * documented as {@code ok} or {@code 1}, assumed to fit {@value #ASSUMED_WEBHOOK_ANSWER}. The answer of the Slack
     * and Mattermost APIs echoes the posted message as JSON (Slack: <a
     * href="https://docs.slack.dev/reference/methods/chat.postMessage">chat.postMessage</a>, Mattermost: <a
     * href="https://api.mattermost.com/#tag/posts/operation/CreatePost">create a post</a>; neither documents a
     * maximum for the answer), so it is bounded by {@value #ASSUMED_API_OVERHEAD} characters of metadata (assumed)
     * plus {@value #MAX_JSON_ESCAPE_LENGTH} times the characters sent (text, title, fields, links and mentions), the
     * most a character can take in a JSON string once escaped as {@code &#92;uXXXX}. The answer of a generic webhook is
     * whatever the relay returns, so it has no known bound.
     */
    private static int longestResultText(ChatProvider provider, ChatMessage message) {
        return switch (provider) {
            case SLACK_WEBHOOK, TEAMS_WEBHOOK, MATTERMOST_WEBHOOK -> ASSUMED_WEBHOOK_ANSWER;
            case SLACK_API, MATTERMOST_API -> apiAnswer(message);
            case GENERIC_WEBHOOK -> Integer.MAX_VALUE;
        };
    }

    private static int apiAnswer(ChatMessage message) {
        long bound = ASSUMED_API_OVERHEAD + (long) MAX_JSON_ESCAPE_LENGTH * sent(message);
        return (int) Math.min(Math.max(ASSUMED_WEBHOOK_ANSWER, bound), Integer.MAX_VALUE - 1);
    }

    private static long sent(ChatMessage message) {
        long size = length(message.text()) + length(message.title());
        for (ChatField field : message.fields()) {
            size += length(field.title()) + length(field.value());
        }
        for (ChatLink link : message.links()) {
            size += length(link.label()) + length(link.url());
        }
        for (String mention : message.mentions()) {
            size += length(mention);
        }
        return size;
    }

    private static void requireShort(String input, String value, int limit) {
        int allowed = Math.min(MAX_ID_LENGTH, limit);
        if (value != null && value.length() > allowed) {
            throw new ChatException("chat-send: '" + input + "' has " + value.length() + " characters, more than the "
                    + allowed + " a channel or thread id may have (at most " + MAX_ID_LENGTH
                    + ", and the string-variable-limit " + limit + ": the result stores it unchanged)");
        }
    }

    /** An external id for a log line: control characters replaced, cut to {@value #MAX_LOGGED_ID_LENGTH} characters. */
    private static String sanitise(String id) {
        if (id == null) {
            return "";
        }
        String clean = id.replaceAll("\\p{Cntrl}", "_");
        return clean.length() <= MAX_LOGGED_ID_LENGTH ? clean : clean.substring(0, MAX_LOGGED_ID_LENGTH);
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }
}
