/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The class: every provider's {@link ChatResult#responseBody()} is cut to the string-variable limit
 * (default 2000, the engine's text column on Oracle; at most 4000, the column elsewhere), so the
 * {@code responseBody} result always fits a string variable. A body up to the limit is kept whole.
 */
class ResponseBodyLimitTest {

    private static final String MATTERMOST_CHANNEL = "abcdefghij0123456789klmnop";

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    /** Path the provider posts to, its configuration and a successful answer padded to {@code length}. */
    private record Provider(
            String path, Function<WireMockExtension, ChatChannelConfig> config, Function<Integer, String> body) {}

    private static final Map<String, Provider> PROVIDERS = Map.of(
            "slack-api",
            new Provider(
                    "/api/chat.postMessage",
                    Channels::slackApi,
                    length -> json(
                            "{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000000.000100\",\"pad\":\"",
                            length)),
            "slack-webhook",
            new Provider(Channels.SLACK_WEBHOOK_PATH, Channels::slackWebhook, length -> "o".repeat(length)),
            "teams-webhook",
            new Provider(Channels.TEAMS_WEBHOOK_PATH, Channels::teams, length -> "t".repeat(length)),
            "mattermost-webhook",
            new Provider(Channels.MATTERMOST_WEBHOOK_PATH, Channels::mattermostWebhook, length -> "m".repeat(length)),
            "mattermost-api",
            new Provider(
                    "/api/v4/posts",
                    extension -> {
                        ChatChannelConfig config = Channels.mattermostApi(extension);
                        config.setDefaultChannel(MATTERMOST_CHANNEL);
                        return config;
                    },
                    length -> json(
                            "{\"id\":\"postid00000000000000000001\",\"channel_id\":\"" + MATTERMOST_CHANNEL
                                    + "\",\"root_id\":\"\",\"message\":\"",
                            length)),
            "generic-webhook",
            new Provider("/relay/messages", Channels::generic, length -> "g".repeat(length)));

    /** A JSON object that starts with {@code head}, ends with {@code "}} and has exactly {@code length} characters. */
    private static String json(String head, int length) {
        return head + "x".repeat(length - head.length() - 2) + "\"}";
    }

    @ParameterizedTest(name = "{0}, limit {1}, body of {2}")
    @CsvSource({
        "slack-api, 2000, 2000",
        "slack-api, 2000, 2001",
        "slack-api, 4000, 4000",
        "slack-api, 4000, 4001",
        "slack-webhook, 2000, 2000",
        "slack-webhook, 2000, 2001",
        "slack-webhook, 4000, 4001",
        "teams-webhook, 2000, 2000",
        "teams-webhook, 2000, 2001",
        "teams-webhook, 4000, 4001",
        "mattermost-webhook, 2000, 2000",
        "mattermost-webhook, 2000, 2001",
        "mattermost-webhook, 4000, 4001",
        "mattermost-api, 2000, 2000",
        "mattermost-api, 2000, 2001",
        "mattermost-api, 4000, 4001",
        "generic-webhook, 2000, 2000",
        "generic-webhook, 2000, 2001",
        "generic-webhook, 4000, 4000",
        "generic-webhook, 4000, 4001"
    })
    void everyProviderCutsTheResponseBodyToTheLimit(String providerId, int limit, int length) {
        Provider provider = PROVIDERS.get(providerId);
        String body = provider.body().apply(length);
        assertThat(body).hasSize(length);
        wm.stubFor(post(provider.path()).willReturn(aResponse().withStatus(200).withBody(body)));
        ChatClient client = limit == ChatClient.DEFAULT_STRING_VARIABLE_LIMIT
                ? new ChatClient(providerId, provider.config().apply(wm))
                : new ChatClient(providerId, provider.config().apply(wm), limit);

        ChatResult result = client.send(ChatMessage.builder().text("hi").build());

        assertThat(result.responseBody()).isEqualTo(body.substring(0, Math.min(length, limit)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000IsRefused(int limit) {
        assertThatThrownBy(() -> new ChatClient("relay", Channels.generic(wm), limit))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
        assertThatThrownBy(() -> new ChatChannelRegistry(Map.of("relay", Channels.generic(wm)), null, limit))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAcceptedAndReachTheChannels(int limit) {
        ChatChannelRegistry registry = new ChatChannelRegistry(Map.of("relay", Channels.generic(wm)), null, limit);

        assertThat(registry.stringVariableLimit()).isEqualTo(limit);
        assertThat(registry.channel("relay").stringVariableLimit()).isEqualTo(limit);
    }
}
