/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Mattermost: the exact webhook and REST API v4 payloads, thread replies, channel lookup. */
class MattermostAdapterTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static final String CHANNEL_ID = "abcdefghij0123456789klmnop";
    private static final String POST_ANSWER = "{\"id\":\"postid00000000000000000001\",\"channel_id\":\"" + CHANNEL_ID
            + "\",\"root_id\":\"\",\"message\":\"x\"}";

    @Test
    void webhookPostsATextOnlyMessageAsMessageText() {
        wm.stubFor(post(Channels.MATTERMOST_WEBHOOK_PATH).willReturn(ok("ok")));
        ChatChannelConfig config = Channels.mattermostWebhook(wm);
        config.setDefaultChannel("town-square");
        config.setUsername("operaton");
        config.setIconUrl("https://ops.example/icon.png");
        ChatClient client = new ChatClient("mm", config);

        ChatResult result = client.send(ChatMessage.builder()
                .text("Build **green**")
                .mention("alice")
                .mention("@here")
                .build());

        wm.verify(postRequestedFor(urlEqualTo(Channels.MATTERMOST_WEBHOOK_PATH))
                .withRequestBody(equalToJson("""
                                {"channel":"town-square","username":"operaton","icon_url":"https://ops.example/icon.png",
                                 "text":"@alice @here Build **green**"}
                                """, false, false)));
        assertThat(result.ok()).isTrue();
        assertThat(result.messageId()).isNull();
        assertThat(result.channel()).isEqualTo("town-square");
    }

    @Test
    void webhookRendersTitleColourFieldsAndLinksAsOneAttachment() {
        wm.stubFor(post(Channels.MATTERMOST_WEBHOOK_PATH).willReturn(ok("ok")));
        ChatClient client = new ChatClient("mm", Channels.mattermostWebhook(wm));

        client.send(ChatMessage.builder()
                .title("Order overdue")
                .severity(Severity.ERROR)
                .text("Please approve")
                .mention("bob")
                .field(new ChatField("Assignee", "alice", true))
                .field("Due", "2026-12-01")
                .link("Open task", "https://ops.example/task/1")
                .link("Runbook", "https://ops.example/runbook")
                .build());

        wm.verify(postRequestedFor(urlEqualTo(Channels.MATTERMOST_WEBHOOK_PATH))
                .withRequestBody(equalToJson("""
                                {"text":"@bob",
                                 "attachments":[{
                                   "fallback":"Order overdue: Please approve",
                                   "color":"#E01E5A",
                                   "title":"Order overdue",
                                   "text":"Please approve\\n\\n[Open task](https://ops.example/task/1) | [Runbook](https://ops.example/runbook)",
                                   "fields":[
                                     {"short":true,"title":"Assignee","value":"alice"},
                                     {"short":false,"title":"Due","value":"2026-12-01"}]}]}
                                """, false, false)));
    }

    @Test
    void webhookCannotReplyInAThread() {
        ChatClient client = new ChatClient("mm", Channels.mattermostWebhook(wm));

        assertThatThrownBy(() -> client.send(
                        ChatMessage.builder().text("x").threadId("abc").build()))
                .hasMessageContaining("cannot post into a thread")
                .hasMessageContaining("mattermost-api");
    }

    @Test
    void apiPostsToPostsWithBearerTokenAndReturnsIds() {
        wm.stubFor(post("/api/v4/posts")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(POST_ANSWER)));
        ChatChannelConfig config = Channels.mattermostApi(wm);
        config.setDefaultChannel(CHANNEL_ID);
        ChatClient client = new ChatClient("mm", config);

        ChatResult result = client.send(ChatMessage.builder()
                .title("Order overdue")
                .severity(Severity.WARNING)
                .text("Please approve")
                .build());

        wm.verify(postRequestedFor(urlEqualTo("/api/v4/posts"))
                .withHeader("Authorization", equalTo("Bearer " + Channels.MATTERMOST_TOKEN))
                .withRequestBody(equalToJson("""
                                {"channel_id":"abcdefghij0123456789klmnop","message":"",
                                 "props":{"attachments":[{
                                   "fallback":"Order overdue: Please approve","color":"#ECB22E",
                                   "title":"Order overdue","text":"Please approve"}]}}
                                """, false, false)));
        assertThat(result.messageId()).isEqualTo("postid00000000000000000001");
        assertThat(result.threadId()).isEqualTo("postid00000000000000000001");
        assertThat(result.channel()).isEqualTo(CHANNEL_ID);
        assertThat(result.status()).isEqualTo(201);
        assertThat(result.provider()).isEqualTo("mattermost-api");
    }

    @Test
    void apiThreadReplyCarriesRootIdAndReturnsTheRoot() {
        wm.stubFor(post("/api/v4/posts")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":\"replyid0000000000000000001\",\"channel_id\":\"" + CHANNEL_ID
                                + "\",\"root_id\":\"postid00000000000000000001\"}")));
        ChatChannelConfig config = Channels.mattermostApi(wm);
        config.setDefaultChannel(CHANNEL_ID);
        ChatClient client = new ChatClient("mm", config);

        ChatResult result = client.send(ChatMessage.builder()
                .text("Handled by bob")
                .threadId("postid00000000000000000001")
                .build());

        wm.verify(postRequestedFor(urlEqualTo("/api/v4/posts")).withRequestBody(equalToJson("""
                                {"channel_id":"abcdefghij0123456789klmnop","message":"Handled by bob",
                                 "root_id":"postid00000000000000000001"}
                                """, false, false)));
        assertThat(result.messageId()).isEqualTo("replyid0000000000000000001");
        assertThat(result.threadId()).isEqualTo("postid00000000000000000001");
    }

    @Test
    void apiResolvesAChannelNameInTheConfiguredTeamOnceAndCachesIt() {
        wm.stubFor(get("/api/v4/teams/name/demo/channels/name/approvals")
                .willReturn(okJson("{\"id\":\"" + CHANNEL_ID + "\",\"name\":\"approvals\"}")));
        wm.stubFor(post("/api/v4/posts").willReturn(aResponse().withStatus(201).withBody(POST_ANSWER)));
        ChatChannelConfig config = Channels.mattermostApi(wm);
        config.setTeam("demo");
        config.setDefaultChannel("approvals");
        ChatClient client = new ChatClient("mm", config);

        client.send(ChatMessage.builder().text("one").build());
        client.send(ChatMessage.builder().text("two").build());

        wm.verify(
                1,
                getRequestedFor(urlEqualTo("/api/v4/teams/name/demo/channels/name/approvals"))
                        .withHeader("Authorization", equalTo("Bearer " + Channels.MATTERMOST_TOKEN)));
        wm.verify(
                2,
                postRequestedFor(urlEqualTo("/api/v4/posts"))
                        .withRequestBody(equalToJson("{\"channel_id\":\"" + CHANNEL_ID + "\"}", true, true)));
    }

    /** Class guard: every runtime value the adapter puts into a request path, with dot segments and a legal dotted name. */
    @Test
    void apiRefusesDotSegmentsInEveryPathSegmentAndKeepsDottedNames() {
        for (String dots : new String[] {".", "..", ""}) {
            ChatChannelConfig channelDots = Channels.mattermostApi(wm);
            channelDots.setTeam("demo");
            channelDots.setDefaultChannel(dots);
            assertThatThrownBy(() -> new ChatClient("mm", channelDots)
                            .send(ChatMessage.builder().text("x").build()))
                    .as("channel %s", dots)
                    .isInstanceOf(ChatException.class);
            if (!dots.isEmpty()) {
                assertThatThrownBy(() -> new ChatClient("mm", channelDots)
                                .send(ChatMessage.builder().text("x").build()))
                        .hasMessageContaining("Mattermost channel")
                        .hasMessageContaining("'.' or '..'");
            }
            ChatChannelConfig teamDots = Channels.mattermostApi(wm);
            teamDots.setTeam(dots);
            teamDots.setDefaultChannel("approvals");
            assertThatThrownBy(() -> new ChatClient("mm", teamDots)
                            .send(ChatMessage.builder().text("x").build()))
                    .as("team %s", dots)
                    .isInstanceOf(ChatException.class);
            if (!dots.isEmpty()) {
                assertThatThrownBy(() -> new ChatClient("mm", teamDots)
                                .send(ChatMessage.builder().text("x").build()))
                        .hasMessageContaining("Mattermost team")
                        .hasMessageContaining("'.' or '..'");
            }
        }
        wm.verify(0, getRequestedFor(urlMatching("/api/v4/teams/.*")));

        wm.stubFor(get("/api/v4/teams/name/de.mo/channels/name/a.b")
                .willReturn(okJson("{\"id\":\"" + CHANNEL_ID + "\",\"name\":\"a.b\"}")));
        wm.stubFor(post("/api/v4/posts").willReturn(aResponse().withStatus(201).withBody(POST_ANSWER)));
        ChatChannelConfig dotted = Channels.mattermostApi(wm);
        dotted.setTeam("de.mo");
        dotted.setDefaultChannel("a.b");
        new ChatClient("mm", dotted).send(ChatMessage.builder().text("x").build());
        wm.verify(1, getRequestedFor(urlEqualTo("/api/v4/teams/name/de.mo/channels/name/a.b")));
    }

    @Test
    void apiNeedsAChannelIdOrATeamToResolveNames() {
        ChatChannelConfig config = Channels.mattermostApi(wm);
        config.setDefaultChannel("approvals");
        ChatClient client = new ChatClient("mm", config);

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("x").build()))
                .hasMessageContaining("not a Mattermost channel id")
                .hasMessageContaining("'team'");
        ChatChannelConfig noChannel = Channels.mattermostApi(wm);
        assertThatThrownBy(() -> new ChatClient("mm", noChannel)
                        .send(ChatMessage.builder().text("x").build()))
                .hasMessageContaining("No channel");
    }

    @Test
    void apiErrorsCarryTheMattermostMessageAndId() {
        wm.stubFor(
                post("/api/v4/posts")
                        .willReturn(
                                aResponse()
                                        .withStatus(403)
                                        .withBody(
                                                "{\"id\":\"api.context.permissions.app_error\","
                                                        + "\"message\":\"You do not have the appropriate permissions.\",\"status_code\":403}")));
        ChatChannelConfig config = Channels.mattermostApi(wm);
        config.setDefaultChannel(CHANNEL_ID);
        ChatClient client = new ChatClient("mm", config);

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("x").build()))
                .isInstanceOf(ChatSendException.class)
                .hasMessageContaining("HTTP 403")
                .hasMessageContaining("You do not have the appropriate permissions.")
                .satisfies(e -> assertThat(((ChatSendException) e).getProviderError())
                        .isEqualTo("api.context.permissions.app_error"));
    }

    @Test
    void channelLookupFailuresAreReported() {
        wm.stubFor(
                get("/api/v4/teams/name/demo/channels/name/nope")
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"id\":\"store.sql_channel.get_by_name.missing.app_error\",\"message\":\"Channel does not exist\"}")));
        ChatChannelConfig config = Channels.mattermostApi(wm);
        config.setTeam("demo");
        config.setDefaultChannel("nope");

        assertThatThrownBy(() -> new ChatClient("mm", config)
                        .send(ChatMessage.builder().text("x").build()))
                .isInstanceOf(ChatSendException.class)
                .hasMessageContaining("look up the channel by name in team 'demo'")
                .hasMessageContaining("HTTP 404");
    }
}
