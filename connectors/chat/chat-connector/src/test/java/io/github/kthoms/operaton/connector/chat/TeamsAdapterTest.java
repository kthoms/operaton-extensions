/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToIgnoreCase;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Microsoft Teams: the exact Adaptive Card envelope. */
class TeamsAdapterTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @Test
    void postsAnAdaptiveCardAndReportsTheAcceptedStatus() {
        wm.stubFor(post(Channels.TEAMS_WEBHOOK_PATH).willReturn(aResponse().withStatus(202)));
        ChatClient client = new ChatClient("teams", Channels.teams(wm));

        ChatResult result = client.send(ChatMessage.builder()
                .title("Order overdue")
                .severity(Severity.ERROR)
                .text("Please **approve** order 4711")
                .mention("alice@example.com")
                .mention("Bob Builder <bob@example.com>")
                .field("Assignee", "alice")
                .field("Due", "2026-12-01")
                .link("Open task", "https://ops.example/task/1")
                .build());

        wm.verify(postRequestedFor(urlEqualTo(Channels.TEAMS_WEBHOOK_PATH))
                .withHeader("Content-Type", equalToIgnoreCase("application/json; charset=utf-8"))
                .withRequestBody(equalToJson("""
                                {"type":"message","attachments":[{
                                  "contentType":"application/vnd.microsoft.card.adaptive","contentUrl":null,
                                  "content":{
                                    "$schema":"http://adaptivecards.io/schemas/adaptive-card.json",
                                    "type":"AdaptiveCard","version":"1.4",
                                    "body":[
                                      {"type":"TextBlock","text":"Order overdue","weight":"Bolder","size":"Medium","wrap":true,"color":"Attention"},
                                      {"type":"TextBlock","text":"<at>alice@example.com</at> <at>Bob Builder</at>","wrap":true},
                                      {"type":"TextBlock","text":"Please **approve** order 4711","wrap":true},
                                      {"type":"FactSet","facts":[
                                        {"title":"Assignee","value":"alice"},
                                        {"title":"Due","value":"2026-12-01"}]}],
                                    "actions":[{"type":"Action.OpenUrl","title":"Open task","url":"https://ops.example/task/1"}],
                                    "msteams":{"entities":[
                                      {"type":"mention","text":"<at>alice@example.com</at>",
                                       "mentioned":{"id":"alice@example.com","name":"alice@example.com"}},
                                      {"type":"mention","text":"<at>Bob Builder</at>",
                                       "mentioned":{"id":"bob@example.com","name":"Bob Builder"}}],
                                     "width":"Full"}}}]}
                                """, false, false)));
        assertThat(result.ok()).isTrue();
        assertThat(result.status()).isEqualTo(202);
        assertThat(result.messageId()).isNull();
        assertThat(result.provider()).isEqualTo("teams-webhook");
    }

    @Test
    void aTextOnlyCardIsMinimal() {
        wm.stubFor(post(Channels.TEAMS_WEBHOOK_PATH)
                .willReturn(aResponse().withStatus(200).withBody("1")));
        ChatClient client = new ChatClient("teams", Channels.teams(wm));

        client.send(ChatMessage.builder().text("Hello").build());

        wm.verify(postRequestedFor(urlEqualTo(Channels.TEAMS_WEBHOOK_PATH))
                .withRequestBody(equalToJson("""
                                {"type":"message","attachments":[{
                                  "contentType":"application/vnd.microsoft.card.adaptive","contentUrl":null,
                                  "content":{"$schema":"http://adaptivecards.io/schemas/adaptive-card.json",
                                    "type":"AdaptiveCard","version":"1.4",
                                    "body":[{"type":"TextBlock","text":"Hello","wrap":true}],
                                    "msteams":{"width":"Full"}}}]}
                                """, false, false)));
    }

    @Test
    void severitiesMapToAdaptiveCardColours() {
        assertThat(colourOf(Severity.INFO)).isEqualTo("Accent");
        assertThat(colourOf(Severity.SUCCESS)).isEqualTo("Good");
        assertThat(colourOf(Severity.WARNING)).isEqualTo("Warning");
        assertThat(colourOf(Severity.ERROR)).isEqualTo("Attention");
    }

    private static Object colourOf(Severity severity) {
        var envelope = TeamsAdapter.render(
                ChatMessage.builder().title("t").severity(severity).build());
        var attachments = (List<?>) envelope.get("attachments");
        var content = (Map<?, ?>) ((Map<?, ?>) attachments.get(0)).get("content");
        var body = (List<?>) content.get("body");
        return ((Map<?, ?>) body.get(0)).get("color");
    }

    @Test
    void whatATeamsWebhookCannotExpressFailsLoudly() {
        ChatClient client = new ChatClient("teams", Channels.teams(wm));

        assertThatThrownBy(() -> client.send(
                        ChatMessage.builder().text("x").channel("General").build()))
                .hasMessageContaining("bound to one channel");
        assertThatThrownBy(() -> client.send(
                        ChatMessage.builder().text("x").threadId("1").build()))
                .hasMessageContaining("cannot post into a thread");
        assertThatThrownBy(() -> client.send(
                        ChatMessage.builder().text("x").color("#FF0000").build()))
                .hasMessageContaining("custom color");
        wm.verify(0, postRequestedFor(urlEqualTo(Channels.TEAMS_WEBHOOK_PATH)));
    }

    @Test
    void aRejectedCardIsAnExceptionWithStatusAndBody() {
        wm.stubFor(post(Channels.TEAMS_WEBHOOK_PATH)
                .willReturn(aResponse().withStatus(400).withBody("{\"error\":{\"code\":\"BadRequest\"}}")));
        ChatClient client = new ChatClient("teams", Channels.teams(wm));

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("x").build()))
                .isInstanceOf(ChatSendException.class)
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("BadRequest")
                .satisfies(
                        e -> assertThat(((ChatSendException) e).getHttpStatus()).isEqualTo(400));
    }
}
