/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.util.Arrays;
import java.util.Locale;

/** The chat systems a channel configuration can target; {@link #id()} is the value of the {@code provider} property. */
public enum ChatProvider {
    /** A Slack incoming webhook: no token, no message id, no threads of its own. */
    SLACK_WEBHOOK("slack-webhook", true),
    /** The Slack Web API method {@code chat.postMessage} with a bot token; returns the message {@code ts}. */
    SLACK_API("slack-api", false),
    /** A Microsoft Teams Workflows (or legacy incoming) webhook receiving an Adaptive Card. */
    TEAMS_WEBHOOK("teams-webhook", true),
    /** A Mattermost incoming webhook. */
    MATTERMOST_WEBHOOK("mattermost-webhook", true),
    /** The Mattermost REST API v4 ({@code POST /api/v4/posts}) with a bot or personal access token. */
    MATTERMOST_API("mattermost-api", false),
    /** Any endpoint that accepts the normalised message as a JSON document. */
    GENERIC_WEBHOOK("generic-webhook", true);

    private final String id;
    private final boolean webhook;

    ChatProvider(String id, boolean webhook) {
        this.id = id;
        this.webhook = webhook;
    }

    /** The value used in configuration, for example {@code slack-api}. */
    public String id() {
        return id;
    }

    /** Whether the provider posts to a complete webhook URL (as opposed to an API with a token). */
    public boolean isWebhook() {
        return webhook;
    }

    /**
     * Looks a provider up by its id, ignoring case and treating {@code _} like {@code -}.
     *
     * @throws ChatException for an unknown id, listing the valid ones
     */
    public static ChatProvider byId(String id) {
        if (id != null) {
            String normalised = id.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            for (ChatProvider provider : values()) {
                if (provider.id.equals(normalised)) {
                    return provider;
                }
            }
        }
        throw new ChatException("Unknown chat provider '" + id + "'; valid providers: "
                + Arrays.stream(values()).map(ChatProvider::id).toList());
    }

    @Override
    public String toString() {
        return id;
    }
}
