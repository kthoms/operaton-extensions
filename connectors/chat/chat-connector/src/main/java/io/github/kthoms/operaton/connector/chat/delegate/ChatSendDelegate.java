/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.delegate;

import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatClient;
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

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private static final int ASSUMED_WEBHOOK_ANSWER = 255;
    private static final int ASSUMED_API_OVERHEAD = 1024;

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
            variables.put(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    LongText.value(entry.getValue(), limit, configuration));
        }
        variables.forEach(execution::setVariable);
    }

    /**
     * The length of the longest result text of this post, known before the call. Ids, channel names and the provider
     * id are at most 255 characters. The answer ({@code responseBody}) of a Slack, Teams or Mattermost webhook is
     * documented as {@code ok} or {@code 1}, assumed to fit {@value #ASSUMED_WEBHOOK_ANSWER}; the answer of the Slack
     * and Mattermost APIs echoes the posted message, assumed to be {@value #ASSUMED_API_OVERHEAD} characters of
     * metadata plus the text, title, fields, links and mentions sent; the answer of a generic webhook is whatever
     * the relay returns, so it has no known bound.
     */
    private static int longestResultText(ChatProvider provider, ChatMessage message) {
        return switch (provider) {
            case SLACK_WEBHOOK, TEAMS_WEBHOOK, MATTERMOST_WEBHOOK -> ASSUMED_WEBHOOK_ANSWER;
            case SLACK_API, MATTERMOST_API -> Math.max(ASSUMED_WEBHOOK_ANSWER, ASSUMED_API_OVERHEAD + sent(message));
            case GENERIC_WEBHOOK -> Integer.MAX_VALUE;
        };
    }

    private static int sent(ChatMessage message) {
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
        return (int) Math.min(size, Integer.MAX_VALUE / 2);
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }
}
