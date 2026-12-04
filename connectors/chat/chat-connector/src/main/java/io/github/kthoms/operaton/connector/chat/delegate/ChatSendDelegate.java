/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.delegate;

import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatMessage;
import io.github.kthoms.operaton.connector.chat.ChatResult;
import io.github.kthoms.operaton.connector.chat.internal.ChatParams;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * The {@link JavaDelegate} alternative to the {@code chat-send} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput}),
 * and writes the results as process variables named {@code <resultPrefix><Name>} (default prefix
 * {@code chat}): {@code chatOk}, {@code chatMessageId}, {@code chatThreadId}, {@code chatChannel},
 * {@code chatStatus}, {@code chatProvider}, {@code chatResponseBody}.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the channels through the engine that runs the task.
 */
public class ChatSendDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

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
        ChatResult result = channels.channel(message.config()).send(message);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "chat"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : ChatParams.resultMap(result).entrySet()) {
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    entry.getValue());
        }
    }
}
