/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;

/** Channel configurations that point at a WireMock server. */
final class Channels {

    static final String SLACK_TOKEN = "xoxb-test-token-1234";
    static final String MATTERMOST_TOKEN = "mm-test-token-5678";
    static final String SLACK_WEBHOOK_PATH = "/services/T000/B000/s3cr3tWebhookKey";
    static final String TEAMS_WEBHOOK_PATH = "/workflows/s3cr3tTeamsKey/triggers/manual";
    static final String MATTERMOST_WEBHOOK_PATH = "/hooks/s3cr3tMattermostKey";

    private Channels() {}

    static ChatChannelConfig slackApi(WireMockExtension wm) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("slack-api");
        config.setBaseUrl(wm.baseUrl());
        config.setToken(SLACK_TOKEN);
        config.setDefaultChannel("C0123456789");
        return fast(config);
    }

    static ChatChannelConfig slackWebhook(WireMockExtension wm) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("slack-webhook");
        config.setWebhookUrl(wm.baseUrl() + SLACK_WEBHOOK_PATH);
        return fast(config);
    }

    static ChatChannelConfig teams(WireMockExtension wm) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("teams-webhook");
        config.setWebhookUrl(wm.baseUrl() + TEAMS_WEBHOOK_PATH);
        return fast(config);
    }

    static ChatChannelConfig mattermostWebhook(WireMockExtension wm) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("mattermost-webhook");
        config.setWebhookUrl(wm.baseUrl() + MATTERMOST_WEBHOOK_PATH);
        return fast(config);
    }

    static ChatChannelConfig mattermostApi(WireMockExtension wm) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("mattermost-api");
        config.setBaseUrl(wm.baseUrl());
        config.setToken(MATTERMOST_TOKEN);
        return fast(config);
    }

    static ChatChannelConfig generic(WireMockExtension wm) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("generic-webhook");
        config.setWebhookUrl(wm.baseUrl() + "/relay/messages");
        return fast(config);
    }

    private static ChatChannelConfig fast(ChatChannelConfig config) {
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        return config;
    }
}
