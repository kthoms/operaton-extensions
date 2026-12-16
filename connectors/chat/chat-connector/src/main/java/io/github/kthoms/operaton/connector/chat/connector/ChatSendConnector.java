/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.connector;

import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatClient;
import io.github.kthoms.operaton.connector.chat.ChatException;
import io.github.kthoms.operaton.connector.chat.ChatMessage;
import io.github.kthoms.operaton.connector.chat.ChatResult;
import io.github.kthoms.operaton.connector.chat.internal.ChatParams;
import java.util.Map;
import java.util.Set;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code chat-send} connector. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class ChatSendConnector extends AbstractConnector<ChatRequest, ChatResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "chat-send";

    ChatSendConnector() {
        super(ID);
    }

    @Override
    public ChatRequest createRequest() {
        return new ChatRequest(this);
    }

    @Override
    public ChatResponse execute(ChatRequest request) {
        AbstractRequestInvocation<ChatSendConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        ChatMessage message = ChatParams.message(request.getRequestParameters(), true, Set.of());
                        ChatClient client = ChatChannelRegistry.current().channel(message.config());
                        ChatResult result = client.send(message);
                        // the connector stores nothing itself: the output mapping does, so the answer is cut to what
                        // a string variable holds; the delegate stores it whole
                        Map<String, Object> mapped = ChatParams.resultMap(result);
                        mapped.put("responseBody", ChatClient.cut(result.responseBody(), client.stringVariableLimit()));
                        return mapped;
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new ChatResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ChatException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
