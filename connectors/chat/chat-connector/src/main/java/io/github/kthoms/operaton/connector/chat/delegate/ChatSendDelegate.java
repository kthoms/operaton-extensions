/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.delegate;

import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatClient;
import io.github.kthoms.operaton.connector.chat.ChatException;
import io.github.kthoms.operaton.connector.chat.ChatMessage;
import io.github.kthoms.operaton.connector.chat.ChatResult;
import io.github.kthoms.operaton.connector.chat.internal.ChatParams;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
        // a channel or thread id the process supplied is stored unconverted when the result hands it back (CFG-9):
        // it must fit as it is
        requireShort("channel", message.channel(), limit);
        requireShort("threadId", message.threadId(), limit);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int resultLength = longestResultText(client, message);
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
                        handedBack(entry.getKey(), entry.getValue(), message)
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
     * Whether a result is the value the process passed in, handed back as it is: the {@code channel} result equal to
     * the {@code channel} input, the {@code threadId} result equal to the {@code threadId} input (CFG-9: such values
     * are not converted). Every other value is the provider's (the Slack {@code ts} or answered channel, the
     * Mattermost post id or {@code root_id}) or the configured {@code default-channel}, and goes through
     * {@link LongText}.
     */
    private static boolean handedBack(String result, Object value, ChatMessage message) {
        return switch (result) {
            case "channel" -> Objects.equals(value, message.channel());
            case "threadId" -> Objects.equals(value, message.threadId());
            default -> false;
        };
    }

    /**
     * The length of the longest result text of this post, known before the call. The message id, the thread id and the
     * channel the provider answers (Slack {@code ts} and channel, Mattermost post id, {@code root_id} and
     * {@code channel_id}) are assumed to fit {@value #MAX_ID_LENGTH} characters (neither Slack nor Mattermost documents
     * a maximum; the Slack {@code ts} is documented as a timestamp such as {@code 1405894322.002768}, a Mattermost id
     * as 26 characters); the configured {@code default-channel} is counted by its own length when the post uses it,
     * because it is stored as the {@code channel} result and is not checked anywhere else. A channel or thread id the
     * process passed in and the result hands back unchanged is not counted (it is stored as it is, and checked
     * against the limit before the call). The answer ({@code responseBody}) of a Slack, Teams or Mattermost webhook is
     * documented as {@code ok} or {@code 1}, assumed to fit {@value #ASSUMED_WEBHOOK_ANSWER}. The answer of the Slack
     * and Mattermost APIs echoes the posted message as JSON (Slack: <a
     * href="https://docs.slack.dev/reference/methods/chat.postMessage">chat.postMessage</a>, Mattermost: <a
     * href="https://api.mattermost.com/#tag/posts/operation/CreatePost">create a post</a>; neither documents a
     * maximum for the answer), so it is bounded by {@value #ASSUMED_API_OVERHEAD} characters of metadata (assumed)
     * plus {@value #MAX_JSON_ESCAPE_LENGTH} times the characters of the request body the adapter sends (the echo
     * repeats text in the fallback and the blocks, and a character takes at most {@value #MAX_JSON_ESCAPE_LENGTH}
     * characters in a JSON string, a {@code &#92;uXXXX} escape). The answer of a generic webhook is whatever the relay
     * returns, so it has no known bound.
     */
    private static int longestResultText(ChatClient client, ChatMessage message) {
        long ids = MAX_ID_LENGTH;
        String defaultChannel = client.defaultChannel();
        if (message.channel() == null && defaultChannel != null) {
            ids = Math.max(ids, defaultChannel.length());
        }
        return switch (client.provider()) {
            case SLACK_WEBHOOK, TEAMS_WEBHOOK, MATTERMOST_WEBHOOK -> capped(Math.max(ids, ASSUMED_WEBHOOK_ANSWER));
            case SLACK_API, MATTERMOST_API -> capped(Math.max(ids, apiAnswer(client, message)));
            case GENERIC_WEBHOOK -> Integer.MAX_VALUE;
        };
    }

    private static int capped(long bound) {
        return (int) Math.min(bound, Integer.MAX_VALUE - 1);
    }

    private static long apiAnswer(ChatClient client, ChatMessage message) {
        return ASSUMED_API_OVERHEAD + (long) MAX_JSON_ESCAPE_LENGTH * client.requestBodyLength(message);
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
}
