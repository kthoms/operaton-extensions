/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

/** Renders a {@link ChatMessage} for one provider, posts it and interprets the answer. Stateless apart from caches. */
interface ChatAdapter {

    /**
     * @param message the normalised message
     * @param channel the resolved target channel: the message's, else the configuration's default; may be {@code null}
     * @return the result of an accepted message
     * @throws ChatException when the message cannot be expressed for this provider or is rejected
     */
    ChatResult send(ChatMessage message, String channel);

    /**
     * The response body for {@link ChatResult#responseBody()}: empty for none. {@link ChatClient} returns it
     * whole; the delegate converts it for storage.
     */
    static String bodyOrEmpty(String body) {
        return body == null ? "" : body;
    }

    /** Fails when a webhook provider is asked for a part it cannot express. */
    static void rejectThread(ChatMessage message, ChatProvider provider) {
        if (message.threadId() != null) {
            throw new ChatException("Provider " + provider.id()
                    + " cannot post into a thread: use slack-api or mattermost-api for thread replies");
        }
    }
}
