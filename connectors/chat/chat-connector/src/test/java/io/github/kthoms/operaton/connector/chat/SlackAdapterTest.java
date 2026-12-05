/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToIgnoreCase;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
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

/** Slack: the exact payloads of the Web API and of the incoming webhook, answers, threads and errors. */
class SlackAdapterTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static final String OK_ANSWER = "{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000000.000100\"}";

    @Test
    void apiPostsASimpleMarkdownMessageWithBearerToken() {
        wm.stubFor(post("/api/chat.postMessage").willReturn(okJson(OK_ANSWER)));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        ChatResult result =
                client.send(ChatMessage.builder().text("Deploy finished").build());

        wm.verify(postRequestedFor(urlEqualTo("/api/chat.postMessage"))
                .withHeader("Authorization", equalTo("Bearer " + Channels.SLACK_TOKEN))
                .withHeader("Content-Type", equalToIgnoreCase("application/json; charset=utf-8"))
                .withRequestBody(equalToJson("""
                                {"channel":"C0123456789","text":"Deploy finished",
                                 "blocks":[{"type":"section","text":{"type":"mrkdwn","text":"Deploy finished"}}]}
                                """, false, false)));
        assertThat(result.ok()).isTrue();
        assertThat(result.messageId()).isEqualTo("1700000000.000100");
        assertThat(result.threadId()).isEqualTo("1700000000.000100");
        assertThat(result.channel()).isEqualTo("C0123456789");
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.provider()).isEqualTo("slack-api");
        assertThat(result.responseBody()).isEqualTo(OK_ANSWER);
    }

    @Test
    void apiRendersTheFullMessageAsBlocksInAColouredAttachment() {
        wm.stubFor(post("/api/chat.postMessage").willReturn(okJson(OK_ANSWER)));
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setUsername("Operaton");
        config.setIconEmoji(":bell:");
        ChatClient client = new ChatClient("ops", config);

        client.send(ChatMessage.builder()
                .channel("C999")
                .title("Order 4711 overdue")
                .severity(Severity.WARNING)
                .text("The **approval** is overdue, see [the task](https://ops.example/task/1)")
                .field("Assignee", "alice")
                .field("Due", "2026-12-01")
                .link("Open task", "https://ops.example/task/1")
                .mention("U012ABC")
                .mention("@here")
                .build());

        wm.verify(
                postRequestedFor(urlEqualTo("/api/chat.postMessage")).withRequestBody(equalToJson("""
                                {"channel":"C999","username":"Operaton","icon_emoji":":bell:",
                                 "text":"Order 4711 overdue\\n<@U012ABC> <!here>\\nThe *approval* is overdue, see <https://ops.example/task/1|the task>",
                                 "attachments":[{"color":"#ECB22E","blocks":[
                                   {"type":"header","text":{"type":"plain_text","text":"Order 4711 overdue"}},
                                   {"type":"section","text":{"type":"mrkdwn","text":"<@U012ABC> <!here>"}},
                                   {"type":"section","text":{"type":"mrkdwn","text":"The *approval* is overdue, see <https://ops.example/task/1|the task>"}},
                                   {"type":"section","fields":[
                                     {"type":"mrkdwn","text":"*Assignee*\\nalice"},
                                     {"type":"mrkdwn","text":"*Due*\\n2026-12-01"}]},
                                   {"type":"actions","elements":[
                                     {"type":"button","text":{"type":"plain_text","text":"Open task"},
                                      "url":"https://ops.example/task/1","action_id":"link-1"}]}
                                 ]}]}
                                """, false, false)));
    }

    @Test
    void plainTextIsNotInterpreted() {
        wm.stubFor(post("/api/chat.postMessage").willReturn(okJson(OK_ANSWER)));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        client.send(ChatMessage.builder()
                .format(TextFormat.PLAIN)
                .text("a < b & c *not bold*")
                .field("k<>", "v&")
                .build());

        wm.verify(
                postRequestedFor(urlEqualTo("/api/chat.postMessage")).withRequestBody(equalToJson("""
                                {"channel":"C0123456789","mrkdwn":false,"text":"a < b & c *not bold*",
                                 "blocks":[
                                   {"type":"section","text":{"type":"plain_text","text":"a < b & c *not bold*"}},
                                   {"type":"section","fields":[{"type":"mrkdwn","text":"*k&lt;&gt;*\\nv&amp;"}]}]}
                                """, false, false)));
    }

    @Test
    void threadRepliesCarryThreadTsAndKeepTheParentAsThreadId() {
        wm.stubFor(post("/api/chat.postMessage")
                .willReturn(okJson("{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000099.000200\"}")));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        ChatResult reply = client.send(ChatMessage.builder()
                .text("Handled by bob")
                .threadId("1700000000.000100")
                .broadcast(true)
                .build());

        wm.verify(
                postRequestedFor(urlEqualTo("/api/chat.postMessage")).withRequestBody(equalToJson("""
                                {"channel":"C0123456789","thread_ts":"1700000000.000100","reply_broadcast":true,
                                 "text":"Handled by bob",
                                 "blocks":[{"type":"section","text":{"type":"mrkdwn","text":"Handled by bob"}}]}
                                """, false, false)));
        assertThat(reply.messageId()).isEqualTo("1700000099.000200");
        assertThat(reply.threadId()).isEqualTo("1700000000.000100");
    }

    @Test
    void severityOrColourPutsBlocksIntoAnAttachmentOnlyWhenSet() {
        wm.stubFor(post("/api/chat.postMessage").willReturn(okJson(OK_ANSWER)));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        client.send(ChatMessage.builder().text("custom").color("#112233").build());

        wm.verify(
                postRequestedFor(urlEqualTo("/api/chat.postMessage")).withRequestBody(equalToJson("""
                                {"channel":"C0123456789","text":"custom",
                                 "attachments":[{"color":"#112233","blocks":[
                                   {"type":"section","text":{"type":"mrkdwn","text":"custom"}}]}]}
                                """, false, false)));
    }

    @Test
    void manyFieldsAndLinksAreSplitIntoBlocksOfTheSlackLimits() {
        ChatMessage.Builder builder = ChatMessage.builder().text("many");
        for (int i = 1; i <= 11; i++) {
            builder.field("k" + i, "v" + i);
        }
        for (int i = 1; i <= 26; i++) {
            builder.link("l" + i, "https://example.org/" + i);
        }

        var blocks = (List<?>) SlackAdapter.render(builder.build(), new ChatChannelConfig(), "C1")
                .get("blocks");

        // text section, two field sections (10 + 1), two action blocks (25 + 1)
        assertThat(blocks).hasSize(5);
        assertThat(((Map<?, ?>) blocks.get(1)).get("fields")).asList().hasSize(10);
        assertThat(((Map<?, ?>) blocks.get(2)).get("fields")).asList().hasSize(1);
        assertThat(((Map<?, ?>) blocks.get(3)).get("elements")).asList().hasSize(25);
        assertThat(((Map<?, ?>) blocks.get(4)).get("elements")).asList().hasSize(1);
    }

    @Test
    void okFalseIsAFailureWithTheSlackErrorCode() {
        wm.stubFor(post("/api/chat.postMessage").willReturn(okJson("{\"ok\":false,\"error\":\"channel_not_found\"}")));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("x").build()))
                .isInstanceOf(ChatSendException.class)
                .hasMessageContaining("channel_not_found")
                .hasMessageContaining("'ops'")
                .satisfies(e ->
                        assertThat(((ChatSendException) e).getProviderError()).isEqualTo("channel_not_found"));
    }

    @Test
    void anAnswerThatIsNotJsonFailsLoudly() {
        wm.stubFor(post("/api/chat.postMessage").willReturn(ok("<html>gateway</html>")));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("x").build()))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("not a JSON object");
    }

    @Test
    void anOkAnswerWithoutTsFailsLoudly() {
        wm.stubFor(post("/api/chat.postMessage").willReturn(okJson("{\"ok\":true}")));
        ChatClient client = new ChatClient("ops", Channels.slackApi(wm));

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("x").build()))
                .hasMessageContaining("no ts");
    }

    @Test
    void apiNeedsAChannel() {
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setDefaultChannel(null);
        ChatClient client = new ChatClient("ops", config);

        assertThatThrownBy(() -> client.send(ChatMessage.builder().text("x").build()))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("No channel")
                .hasMessageContaining("default-channel");
        wm.verify(0, postRequestedFor(urlEqualTo("/api/chat.postMessage")));
    }

    @Test
    void webhookPostsToTheWebhookUrlAndReturnsNoMessageId() {
        wm.stubFor(post(Channels.SLACK_WEBHOOK_PATH).willReturn(ok("ok")));
        ChatChannelConfig config = Channels.slackWebhook(wm);
        config.setDefaultChannel("#ops");
        ChatClient client = new ChatClient("hook", config);

        ChatResult result = client.send(
                ChatMessage.builder().title("Heads up").text("Disk is 91% full").build());

        wm.verify(postRequestedFor(urlEqualTo(Channels.SLACK_WEBHOOK_PATH))
                .withoutHeader("Authorization")
                .withRequestBody(equalToJson("""
                                {"channel":"#ops","text":"Heads up\\nDisk is 91% full",
                                 "blocks":[
                                   {"type":"header","text":{"type":"plain_text","text":"Heads up"}},
                                   {"type":"section","text":{"type":"mrkdwn","text":"Disk is 91% full"}}]}
                                """, false, false)));
        assertThat(result.ok()).isTrue();
        assertThat(result.messageId()).isNull();
        assertThat(result.threadId()).isNull();
        assertThat(result.channel()).isEqualTo("#ops");
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.responseBody()).isEqualTo("ok");
    }

    @Test
    void webhookCannotReplyInAThread() {
        ChatClient client = new ChatClient("hook", Channels.slackWebhook(wm));

        assertThatThrownBy(() -> client.send(ChatMessage.builder()
                        .text("x")
                        .threadId("1700000000.000100")
                        .build()))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("cannot post into a thread")
                .hasMessageContaining("slack-api");
        wm.verify(0, postRequestedFor(urlEqualTo(Channels.SLACK_WEBHOOK_PATH)));
    }

    @Test
    void mentionsAreTranslatedToSlackSyntax() {
        assertThat(SlackAdapter.mention("U012ABC")).isEqualTo("<@U012ABC>");
        assertThat(SlackAdapter.mention("@W0AB12CD")).isEqualTo("<@W0AB12CD>");
        assertThat(SlackAdapter.mention("S0GROUP1")).isEqualTo("<!subteam^S0GROUP1>");
        assertThat(SlackAdapter.mention("@here")).isEqualTo("<!here>");
        assertThat(SlackAdapter.mention("Channel")).isEqualTo("<!channel>");
        assertThat(SlackAdapter.mention("everyone")).isEqualTo("<!everyone>");
        assertThat(SlackAdapter.mention("<@U1>")).isEqualTo("<@U1>");
        assertThat(SlackAdapter.mention("alice")).isEqualTo("@alice");
    }

    @Test
    void markdownIsTranslatedToMrkdwn() {
        assertThat(SlackAdapter.toMrkdwn("**bold** and __bold2__ and ~~gone~~"))
                .isEqualTo("*bold* and *bold2* and ~gone~");
        assertThat(SlackAdapter.toMrkdwn("[docs](https://example.org/a?b=1)"))
                .isEqualTo("<https://example.org/a?b=1|docs>");
        assertThat(SlackAdapter.toMrkdwn("# Title\n- one\n* two\n  - nested"))
                .isEqualTo("*Title*\n• one\n• two\n  • nested");
        assertThat(SlackAdapter.toMrkdwn("keep `**code**` and\n```\n**block**\n```\nbut **this**"))
                .isEqualTo("keep `**code**` and\n```\n**block**\n```\nbut *this*");
        assertThat(SlackAdapter.toMrkdwn("native <@U1> <!here> stay")).isEqualTo("native <@U1> <!here> stay");
        assertThat(SlackAdapter.toMrkdwn("snake_case__name stays")).isEqualTo("snake_case__name stays");
    }

    @Test
    void aMessageNeedsContent() {
        assertThatThrownBy(() -> ChatMessage.builder().build())
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("at least one of text, title or fields");
    }
}
