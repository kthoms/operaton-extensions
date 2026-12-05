/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** The generic JSON webhook posts the normalised message as it is. */
class GenericWebhookTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @Test
    void postsTheNormalisedMessageWithConfiguredHeaders() {
        wm.stubFor(
                post("/relay/messages").willReturn(aResponse().withStatus(201).withBody("{\"queued\":true}")));
        ChatChannelConfig config = Channels.generic(wm);
        config.setToken("relay-token");
        config.getHeaders().put("X-Api-Key", "k-123");
        config.setDefaultChannel("ops");
        ChatClient client = new ChatClient("relay", config);

        ChatResult result = client.send(ChatMessage.builder()
                .title("Order overdue")
                .text("Please approve")
                .severity(Severity.WARNING)
                .mention("alice")
                .field("Assignee", "alice")
                .link("Open task", "https://ops.example/task/1")
                .threadId("t-1")
                .build());

        wm.verify(postRequestedFor(urlEqualTo("/relay/messages"))
                .withHeader("Authorization", equalTo("Bearer relay-token"))
                .withHeader("X-Api-Key", equalTo("k-123"))
                .withRequestBody(equalToJson("""
                                {"channel":"ops","title":"Order overdue","text":"Please approve","format":"markdown",
                                 "severity":"warning","color":"#ECB22E","threadId":"t-1","mentions":["alice"],
                                 "fields":[{"title":"Assignee","value":"alice"}],
                                 "links":[{"label":"Open task","url":"https://ops.example/task/1"}]}
                                """, false, false)));
        assertThat(result.status()).isEqualTo(201);
        assertThat(result.threadId()).isEqualTo("t-1");
        assertThat(result.responseBody()).isEqualTo("{\"queued\":true}");
        assertThat(result.provider()).isEqualTo("generic-webhook");
    }

    @Test
    void onlyThePartsThatAreSetAreSent() {
        wm.stubFor(post("/relay/messages").willReturn(aResponse().withStatus(200)));
        ChatClient client = new ChatClient("relay", Channels.generic(wm));

        client.send(ChatMessage.builder().format(TextFormat.PLAIN).text("hi").build());

        wm.verify(postRequestedFor(urlEqualTo("/relay/messages"))
                .withoutHeader("Authorization")
                .withRequestBody(equalToJson("{\"text\":\"hi\",\"format\":\"plain\"}", false, false)));
    }

    @Test
    void aFailureStatusIsAnException() {
        wm.stubFor(
                post("/relay/messages").willReturn(aResponse().withStatus(500).withBody("boom")));
        ChatClient client = new ChatClient("relay", Channels.generic(wm));

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("hi").build()))
                .isInstanceOf(ChatSendException.class)
                .hasMessageContaining("HTTP 500")
                .hasMessageContaining("boom");
    }
}
