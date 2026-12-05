/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Failures reach the caller, are not retried (a post is not idempotent) and never leak secrets. */
class FailureTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static ChatMessage message() {
        return ChatMessage.builder().text("hello").build();
    }

    @Test
    void clientErrorsFailTheCallWithStatusAndProviderBody() {
        wm.stubFor(post(Channels.SLACK_WEBHOOK_PATH)
                .willReturn(aResponse().withStatus(404).withBody("no_service")));
        ChatClient client = new ChatClient("hook", Channels.slackWebhook(wm));

        assertThatThrownBy(() -> client.send(message()))
                .isInstanceOf(ChatSendException.class)
                .hasMessageContaining("HTTP 404")
                .hasMessageContaining("no_service")
                .satisfies(e -> {
                    assertThat(((ChatSendException) e).getHttpStatus()).isEqualTo(404);
                    assertThat(((ChatSendException) e).getProviderError()).isEqualTo("no_service");
                });
        wm.verify(1, postRequestedFor(urlEqualTo(Channels.SLACK_WEBHOOK_PATH)));
    }

    @Test
    void serverErrorsAreNotRetried() {
        wm.stubFor(post("/api/chat.postMessage")
                .willReturn(aResponse().withStatus(503).withBody("unavailable")));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        assertThatThrownBy(() -> client.send(message()))
                .isInstanceOf(ChatSendException.class)
                .hasMessageContaining("HTTP 503");
        wm.verify(1, postRequestedFor(urlEqualTo("/api/chat.postMessage")));
    }

    @Test
    void anErrorBodyThatEchoesASecretIsRedacted() {
        wm.stubFor(post(Channels.SLACK_WEBHOOK_PATH)
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("bad payload for " + wm.baseUrl() + Channels.SLACK_WEBHOOK_PATH)));
        ChatClient client = new ChatClient("hook", Channels.slackWebhook(wm));

        assertThatThrownBy(() -> client.send(message())).satisfies(e -> {
            assertThat(e.getMessage()).doesNotContain("s3cr3tWebhookKey").doesNotContain(Channels.SLACK_WEBHOOK_PATH);
            assertThat(e.getMessage()).contains("***");
        });
    }

    @Test
    void longErrorBodiesAreCut() {
        wm.stubFor(post(Channels.MATTERMOST_WEBHOOK_PATH)
                .willReturn(aResponse().withStatus(500).withBody("x".repeat(5000))));
        ChatClient client = new ChatClient("mm", Channels.mattermostWebhook(wm));

        assertThatThrownBy(() -> client.send(message()))
                .satisfies(e -> assertThat(e.getMessage().length()).isLessThan(500));
    }

    @Test
    void aTimeoutIsAnExceptionWithoutTheWebhookUrl() {
        wm.stubFor(post(Channels.TEAMS_WEBHOOK_PATH)
                .willReturn(aResponse().withStatus(202).withFixedDelay(2000)));
        ChatChannelConfig config = Channels.teams(wm);
        config.setRequestTimeout(Duration.ofMillis(300));
        ChatClient client = new ChatClient("teams", config);

        assertThatThrownBy(() -> client.send(message()))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("Cannot call chat channel 'teams'")
                .hasMessageContaining("HttpTimeoutException")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cr3tTeamsKey"));
    }

    @Test
    void anUnreachableServerIsAnException() {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("slack-webhook");
        config.setWebhookUrl("http://localhost:1/services/s3cr3t");
        config.setConnectTimeout(Duration.ofSeconds(2));
        ChatClient client = new ChatClient("hook", config);

        assertThatThrownBy(() -> client.send(message()))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("Cannot call chat channel 'hook'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cr3t"));
    }

    @Test
    void configurationNeverShowsItsSecretsInToString() {
        ChatChannelConfig config = Channels.slackApi(wm);
        assertThat(config.toString()).doesNotContain(Channels.SLACK_TOKEN).contains("token=***");
        assertThat(Channels.slackWebhook(wm).toString())
                .doesNotContain("s3cr3tWebhookKey")
                .contains("webhookUrl=***");
    }
}
