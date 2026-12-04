/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.time.Duration;

/** Channel configurations for the engine tests, built from the WireMock port that {@link AbstractChatEngineTest} publishes. */
public final class TestChannels {

    public static final String MATTERMOST_CHANNEL_ID = "abcdefghij0123456789klmnop";

    private TestChannels() {}

    private static String base() {
        return System.getProperty("chat.test.wiremock");
    }

    private static ChatChannelConfig config(String provider) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider(provider);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        return config;
    }

    public static ChatChannelConfig slack() {
        ChatChannelConfig config = config("slack-api");
        config.setBaseUrl(base());
        config.setToken("xoxb-engine-test");
        config.setDefaultChannel("C0123456789");
        return config;
    }

    public static ChatChannelConfig slackHook() {
        ChatChannelConfig config = config("slack-webhook");
        config.setWebhookUrl(base() + "/services/T0/B0/engineSecret");
        return config;
    }

    public static ChatChannelConfig teams() {
        ChatChannelConfig config = config("teams-webhook");
        config.setWebhookUrl(base() + "/workflows/engineSecret/triggers/manual");
        return config;
    }

    public static ChatChannelConfig mattermost() {
        ChatChannelConfig config = config("mattermost-api");
        config.setBaseUrl(base());
        config.setToken("mm-engine-test");
        config.setDefaultChannel(MATTERMOST_CHANNEL_ID);
        return config;
    }

    public static ChatChannelConfig generic() {
        ChatChannelConfig config = config("generic-webhook");
        config.setWebhookUrl(base() + "/relay/messages");
        return config;
    }

    public static ChatChannelConfig flaky() {
        ChatChannelConfig config = slack();
        config.setBaseUrl(base() + "/flaky");
        config.setRetryDelay(Duration.ZERO);
        return config;
    }
}
