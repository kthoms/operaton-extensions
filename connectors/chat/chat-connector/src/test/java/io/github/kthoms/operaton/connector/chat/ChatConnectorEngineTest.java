/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The {@code chat-send} connector and the delegate run from BPMN in an embedded engine against WireMock. */
class ChatConnectorEngineTest extends AbstractChatEngineTest {

    private static final String SLACK_OK = "{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000000.000100\"}";
    private static final String CHANNEL = TestChannels.MATTERMOST_CHANNEL_ID;

    @BeforeEach
    void deployProcesses() {
        deploy("chat-send", "chat-literal", "chat-delegate", "chat-secret-input");
    }

    @Test
    void listsAndMapsWrittenInTheModelRenderToSlackBlocks() {
        WIREMOCK.stubFor(post("/api/chat.postMessage").willReturn(okJson(SLACK_OK)));

        ProcessInstance instance = start("chat-literal", Map.of("orderId", "4711"));

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/api/chat.postMessage"))
                .withHeader("Authorization", equalTo("Bearer xoxb-engine-test"))
                .withRequestBody(equalToJson("""
                                {"channel":"C0123456789",
                                 "text":"Order 4711 is overdue\\n<@U012ABC> <!here>\\nPlease *approve* it.",
                                 "attachments":[{"color":"#ECB22E","blocks":[
                                   {"type":"header","text":{"type":"plain_text","text":"Order 4711 is overdue"}},
                                   {"type":"section","text":{"type":"mrkdwn","text":"<@U012ABC> <!here>"}},
                                   {"type":"section","text":{"type":"mrkdwn","text":"Please *approve* it."}},
                                   {"type":"section","fields":[
                                     {"type":"mrkdwn","text":"*Order*\\n4711"},
                                     {"type":"mrkdwn","text":"*Assignee*\\nalice"}]},
                                   {"type":"actions","elements":[
                                     {"type":"button","text":{"type":"plain_text","text":"Open task"},
                                      "url":"https://ops.example/orders/4711","action_id":"link-1"}]}]}]}
                                """, false, false)));
        assertThat(historic(instance, "messageId")).isEqualTo("1700000000.000100");
    }

    @Test
    void slackThreadReplyUsesTheThreadIdOfTheFirstMessage() {
        WIREMOCK.stubFor(post("/api/chat.postMessage")
                .inScenario("thread")
                .whenScenarioStateIs(STARTED)
                .willReturn(okJson(SLACK_OK))
                .willSetStateTo("replied"));
        WIREMOCK.stubFor(post("/api/chat.postMessage")
                .inScenario("thread")
                .whenScenarioStateIs("replied")
                .willReturn(okJson("{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000099.000200\"}")));

        ProcessInstance first = start("chat-send", sendVariables("text", "Escalation: order 4711 is overdue"));
        String threadId = (String) historic(first, "resultThreadId");
        ProcessInstance reply = start("chat-send", sendVariables("text", "Handled by bob", "threadId", threadId));

        assertThat(threadId).isEqualTo("1700000000.000100");
        assertThat(historic(reply, "messageId")).isEqualTo("1700000099.000200");
        assertThat(historic(reply, "resultThreadId")).isEqualTo("1700000000.000100");
        assertThat(historic(reply, "ok")).isEqualTo(true);
        assertThat(historic(reply, "status")).isEqualTo(200);
        assertThat(historic(reply, "provider")).isEqualTo("slack-api");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/api/chat.postMessage"))
                .withRequestBody(
                        equalToJson("{\"thread_ts\":\"1700000000.000100\",\"text\":\"Handled by bob\"}", false, true)));
    }

    @Test
    void mattermostApiThreadReplyUsesRootId() {
        WIREMOCK.stubFor(post("/api/v4/posts")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":\"postid00000000000000000001\",\"channel_id\":\"" + CHANNEL
                                + "\",\"root_id\":\"\"}")));

        ProcessInstance instance = start(
                "chat-send",
                sendVariables("cfg", "mattermost", "text", "Overdue", "title", "Order 4711", "severity", "error"));

        assertThat(historic(instance, "messageId")).isEqualTo("postid00000000000000000001");
        assertThat(historic(instance, "resultThreadId")).isEqualTo("postid00000000000000000001");
        assertThat(historic(instance, "provider")).isEqualTo("mattermost-api");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/api/v4/posts"))
                .withHeader("Authorization", equalTo("Bearer mm-engine-test"))
                .withRequestBody(equalToJson("""
                                {"channel_id":"abcdefghij0123456789klmnop","message":"",
                                 "props":{"attachments":[{"fallback":"Order 4711: Overdue","color":"#E01E5A",
                                   "title":"Order 4711","text":"Overdue"}]}}
                                """, false, false)));
    }

    @Test
    void teamsAndGenericAndSlackWebhookWorkThroughTheConnectorToo() {
        WIREMOCK.stubFor(post("/workflows/engineSecret/triggers/manual")
                .willReturn(aResponse().withStatus(202)));
        WIREMOCK.stubFor(
                post("/relay/messages").willReturn(aResponse().withStatus(200).withBody("{}")));
        WIREMOCK.stubFor(post("/services/T0/B0/engineSecret")
                .willReturn(aResponse().withStatus(200).withBody("ok")));

        ProcessInstance teams =
                start("chat-send", sendVariables("cfg", "teams", "text", "Hello Teams", "severity", "success"));
        ProcessInstance generic =
                start("chat-send", sendVariables("cfg", "generic", "text", "Hello relay", "channel", "ops"));
        ProcessInstance hook = start("chat-send", sendVariables("cfg", "slack-hook", "text", "Hello hook"));

        assertThat(historic(teams, "status")).isEqualTo(202);
        assertThat(historic(teams, "messageId")).isNull();
        assertThat(historic(generic, "provider")).isEqualTo("generic-webhook");
        assertThat(historic(generic, "resultChannel")).isEqualTo("ops");
        assertThat(historic(hook, "provider")).isEqualTo("slack-webhook");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/workflows/engineSecret/triggers/manual"))
                .withRequestBody(equalToJson(
                        "{\"attachments\":[{\"content\":{\"body\":[{\"text\":\"Hello Teams\",\"wrap\":true}]}}]}",
                        true,
                        true)));
    }

    @Test
    void fieldsAndLinksCanBePassedAsJsonText() {
        WIREMOCK.stubFor(post("/relay/messages").willReturn(aResponse().withStatus(200)));

        start(
                "chat-send",
                sendVariables(
                        "cfg", "generic",
                        "text", "from json",
                        "fields", "[{\"title\":\"Order\",\"value\":\"4711\"}]",
                        "links", "{\"Open\":\"https://ops.example/4711\"}",
                        "mentions", "alice, bob"));

        WIREMOCK.verify(
                postRequestedFor(urlEqualTo("/relay/messages")).withRequestBody(equalToJson("""
                                {"text":"from json","format":"markdown","mentions":["alice","bob"],
                                 "fields":[{"title":"Order","value":"4711"}],
                                 "links":[{"label":"Open","url":"https://ops.example/4711"}]}
                                """, false, false)));
    }

    @Test
    void theDelegateWritesPrefixedResultVariablesAndRepliesInTheThread() {
        WIREMOCK.stubFor(post("/api/chat.postMessage")
                .inScenario("delegate")
                .whenScenarioStateIs(STARTED)
                .willReturn(okJson(SLACK_OK))
                .willSetStateTo("reply"));
        WIREMOCK.stubFor(post("/api/chat.postMessage")
                .inScenario("delegate")
                .whenScenarioStateIs("reply")
                .willReturn(okJson("{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000099.000200\"}")));

        ProcessInstance instance = start("chat-delegate", Map.of("orderId", "4711"));

        assertThat(historic(instance, "rootOk")).isEqualTo(true);
        assertThat(historic(instance, "rootMessageId")).isEqualTo("1700000000.000100");
        assertThat(historic(instance, "rootThreadId")).isEqualTo("1700000000.000100");
        assertThat(historic(instance, "rootChannel")).isEqualTo("C0123456789");
        assertThat(historic(instance, "rootStatus")).isEqualTo(200);
        assertThat(historic(instance, "rootProvider")).isEqualTo("slack-api");
        assertThat(historic(instance, "chatMessageId")).isEqualTo("1700000099.000200");
        assertThat(historic(instance, "chatThreadId")).isEqualTo("1700000000.000100");
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/api/chat.postMessage")));
    }

    @Test
    void aRateLimitedCallIsRetriedAndTheProcessContinues() {
        WIREMOCK.stubFor(post("/flaky/api/chat.postMessage")
                .inScenario("flaky")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0"))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(post("/flaky/api/chat.postMessage")
                .inScenario("flaky")
                .whenScenarioStateIs("ok")
                .willReturn(okJson(SLACK_OK)));

        ProcessInstance instance = start("chat-send", sendVariables("cfg", "flaky", "text", "retry me"));

        assertThat(historic(instance, "messageId")).isEqualTo("1700000000.000100");
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/flaky/api/chat.postMessage")));
    }

    @Test
    void persistentRateLimitingFailsTheProcessLoudly() {
        WIREMOCK.stubFor(post("/flaky/api/chat.postMessage")
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0")));

        assertThatThrownBy(() -> start("chat-send", sendVariables("cfg", "flaky", "text", "never")))
                .hasStackTraceContaining(ChatRateLimitedException.class.getName())
                .hasStackTraceContaining("still rate limited (HTTP 429) after 3 retries");
        WIREMOCK.verify(4, postRequestedFor(urlEqualTo("/flaky/api/chat.postMessage")));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aRejectedMessageFailsTheProcess() {
        WIREMOCK.stubFor(
                post("/api/chat.postMessage").willReturn(okJson("{\"ok\":false,\"error\":\"not_in_channel\"}")));

        assertThatThrownBy(() -> start("chat-send", sendVariables("text", "x", "channel", "C999")))
                .hasStackTraceContaining(ChatSendException.class.getName())
                .hasStackTraceContaining("not_in_channel");
    }

    @Test
    void aClientErrorFailsTheProcess() {
        WIREMOCK.stubFor(
                post("/relay/messages").willReturn(aResponse().withStatus(400).withBody("schema mismatch")));

        assertThatThrownBy(() -> start("chat-send", sendVariables("cfg", "generic", "text", "x")))
                .hasStackTraceContaining("HTTP 400")
                .hasStackTraceContaining("schema mismatch");
    }

    @Test
    void anUnknownConfigurationNamesTheConfiguredOnes() {
        assertThatThrownBy(() -> start("chat-send", sendVariables("cfg", "nope", "text", "x")))
                .hasStackTraceContaining("Unknown chat channel configuration 'nope'")
                .hasStackTraceContaining("mattermost");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/api/chat.postMessage")));
    }

    @Test
    void missingContentAndUnknownParametersFailLoudly() {
        assertThatThrownBy(() -> start("chat-send", sendVariables("channel", "C1")))
                .hasStackTraceContaining("at least one of text, title or fields");
        assertThatThrownBy(() -> start("chat-send", sendVariables("text", "x", "severity", "loud")))
                .hasStackTraceContaining("Unknown severity 'loud'");
    }

    @Test
    void aWebhookUrlAsCallInputIsRefusedWithoutEchoingIt() {
        assertThatThrownBy(() -> start("chat-secret-input", Map.of()))
                .hasStackTraceContaining("parameter 'webhookUrl' is not accepted")
                .satisfies(e -> assertThat(stackTrace(e)).doesNotContain("s3cr3t"));
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void messagesOfDifferentProcessesAreIndependentUnderConcurrency() throws Exception {
        WIREMOCK.stubFor(post("/api/chat.postMessage").willReturn(okJson(SLACK_OK)));
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                int n = i;
                futures.add(pool.submit(() ->
                        historic(start("chat-send", sendVariables("text", "message " + n)), "messageId")));
            }
            for (var future : futures) {
                assertThat(future.get()).isEqualTo("1700000000.000100");
            }
        } finally {
            pool.shutdownNow();
        }
        WIREMOCK.verify(24, postRequestedFor(urlEqualTo("/api/chat.postMessage")));
    }

    private static String stackTrace(Throwable throwable) {
        StringWriter out = new StringWriter();
        throwable.printStackTrace(new PrintWriter(out));
        return out.toString();
    }
}
