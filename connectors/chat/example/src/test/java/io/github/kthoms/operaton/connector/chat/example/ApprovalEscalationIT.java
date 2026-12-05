/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatMessage;
import io.github.kthoms.operaton.connector.chat.ChatResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the approval escalation process end to end against PostgreSQL, with WireMock standing in for
 * the Slack Web API, a Teams Workflows webhook and the Mattermost REST API.
 * {@link MattermostServerIT} runs the same process against a real Mattermost server.
 */
@SpringBootTest
@Testcontainers
class ApprovalEscalationIT {

    static final String MM_CHANNEL_ID = "abcdefghij0123456789klmnop";
    static final WireMockServer CHAT = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        CHAT.start();
        Runtime.getRuntime().addShutdownHook(new Thread(CHAT::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void chatProperties(DynamicPropertyRegistry registry) {
        String base = "http://localhost:" + CHAT.port();
        String prefix = "operaton.extensions.connector.chat.channels.";
        registry.add(prefix + "ops-slack.base-url", () -> base);
        registry.add(prefix + "ops-mattermost.base-url", () -> base);
        registry.add(prefix + "ops-mattermost.token", () -> "mm-it-token");
        registry.add(prefix + "ops-teams.provider", () -> "teams-webhook");
        registry.add(prefix + "ops-teams.webhook-url", () -> base + "/workflows/it-secret/triggers/manual");
    }

    @Autowired
    ApprovalService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    @Autowired
    ChatChannelRegistry chat;

    @BeforeEach
    void stubChatSystems() {
        CHAT.resetAll();
        CHAT.stubFor(post("/api/chat.postMessage")
                .inScenario("slack")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true,\"channel\":\"C0APPROVALS\",\"ts\":\"1700000000.000100\"}"))
                .willSetStateTo("replied"));
        CHAT.stubFor(post("/api/chat.postMessage")
                .inScenario("slack")
                .whenScenarioStateIs("replied")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true,\"channel\":\"C0APPROVALS\",\"ts\":\"1700000099.000200\"}")));
        CHAT.stubFor(get("/api/v4/teams/name/demo/channels/name/approvals")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"" + MM_CHANNEL_ID + "\",\"name\":\"approvals\"}")));
        CHAT.stubFor(post("/api/v4/posts")
                .inScenario("mm")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"rootpost0000000000000000001\",\"channel_id\":\"" + MM_CHANNEL_ID
                                + "\",\"root_id\":\"\"}"))
                .willSetStateTo("replied"));
        CHAT.stubFor(post("/api/v4/posts")
                .inScenario("mm")
                .whenScenarioStateIs("replied")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"replypost000000000000000001\",\"channel_id\":\"" + MM_CHANNEL_ID
                                + "\",\"root_id\":\"rootpost0000000000000000001\"}")));
        CHAT.stubFor(post("/workflows/it-secret/triggers/manual")
                .willReturn(aResponse().withStatus(202)));
    }

    @Test
    void anOverdueApprovalIsEscalatedAndTheHandlingIsRepliedInTheThreads() {
        String id = service.request("REQ-1", "alice", "EUR 12,000", "PT1H");
        assertThat(CHAT.getAllServeEvents()).isEmpty();

        executeTimer(id);

        CHAT.verify(postRequestedFor(urlEqualTo("/api/chat.postMessage"))
                .withHeader("Authorization", equalTo("Bearer xoxb-demo-token"))
                .withRequestBody(equalToJson("""
                                {"channel":"C0APPROVALS",
                                 "text":"Approval REQ-1 is overdue\\n<!here>\\n*alice* is waiting for the approval of EUR 12,000.",
                                 "attachments":[{"color":"#ECB22E","blocks":[
                                   {"type":"header","text":{"type":"plain_text","text":"Approval REQ-1 is overdue"}},
                                   {"type":"section","text":{"type":"mrkdwn","text":"<!here>"}},
                                   {"type":"section","text":{"type":"mrkdwn","text":"*alice* is waiting for the approval of EUR 12,000."}},
                                   {"type":"section","fields":[
                                     {"type":"mrkdwn","text":"*Request*\\nREQ-1"},
                                     {"type":"mrkdwn","text":"*Requester*\\nalice"},
                                     {"type":"mrkdwn","text":"*Amount*\\nEUR 12,000"}]},
                                   {"type":"actions","elements":[{"type":"button",
                                     "text":{"type":"plain_text","text":"Open Tasklist"},
                                     "url":"http://localhost:8080/operaton/app/tasklist/","action_id":"link-1"}]}]}]}
                                """, false, false)));
        CHAT.verify(postRequestedFor(urlEqualTo("/api/v4/posts"))
                .withHeader("Authorization", equalTo("Bearer mm-it-token"))
                .withRequestBody(equalToJson(
                        "{\"channel_id\":\"" + MM_CHANNEL_ID
                                + "\",\"props\":{\"attachments\":[{\"title\":\"Approval REQ-1 is overdue\",\"color\":\"#ECB22E\"}]}}",
                        true,
                        true)));
        assertThat(runtimeService.getVariable(id, "slackThreadId")).isEqualTo("1700000000.000100");
        assertThat(runtimeService.getVariable(id, "mattermostThreadId")).isEqualTo("rootpost0000000000000000001");

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        taskService.complete(task.getId(), Map.of("decision", "approved"));

        CHAT.verify(postRequestedFor(urlEqualTo("/api/chat.postMessage"))
                .withRequestBody(equalToJson(
                        "{\"thread_ts\":\"1700000000.000100\",\"text\":\"Approval REQ-1 was handled: *approved*.\"}",
                        false,
                        true)));
        CHAT.verify(postRequestedFor(urlEqualTo("/api/v4/posts"))
                .withRequestBody(equalToJson(
                        "{\"root_id\":\"rootpost0000000000000000001\",\"props\":{\"attachments\":[{\"text\":\"Approval REQ-1 was handled: **approved**.\"}]}}",
                        true,
                        true)));
        assertThat(endedActivities(id)).contains("escalated", "handledLate").doesNotContain("handledInTime");
    }

    @Test
    void anApprovalHandledInTimeSendsNothing() {
        String id = service.request("REQ-2", "alice", "EUR 50", "PT1H");
        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();

        taskService.complete(task.getId(), Map.of("decision", "rejected"));

        assertThat(CHAT.getAllServeEvents()).isEmpty();
        assertThat(endedActivities(id)).contains("handledInTime").doesNotContain("escalated", "handledLate");
    }

    @Test
    void aRateLimitedSlackIsRetriedAfterRetryAfter() {
        CHAT.resetScenarios();
        CHAT.stubFor(post("/api/chat.postMessage")
                .inScenario("limit")
                .whenScenarioStateIs(STARTED)
                .atPriority(1)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("open"));
        CHAT.stubFor(post("/api/chat.postMessage")
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .atPriority(1)
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true,\"channel\":\"C0APPROVALS\",\"ts\":\"1700000555.000300\"}")));
        String id = service.request("REQ-3", "alice", "EUR 1", "PT1H");

        executeTimer(id);

        assertThat(runtimeService.getVariable(id, "slackThreadId")).isEqualTo("1700000555.000300");
        CHAT.verify(2, postRequestedFor(urlEqualTo("/api/chat.postMessage")));
    }

    @Test
    void aSlackFailureFailsTheEscalationJobAndSkipsMattermost() {
        CHAT.stubFor(post("/api/chat.postMessage")
                .atPriority(1)
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":false,\"error\":\"channel_not_found\"}")));
        String id = service.request("REQ-4", "alice", "EUR 2", "PT1H");

        assertThatThrownBy(() -> executeTimer(id)).hasStackTraceContaining("channel_not_found");

        CHAT.verify(0, postRequestedFor(urlEqualTo("/api/v4/posts")));
        assertThat(runtimeService.getVariable(id, "slackThreadId")).isNull();
    }

    @Test
    void teamsAndTheSlackWebhookStyleCallsWorkThroughTheRegistry() {
        ChatResult result = chat.channel("ops-teams")
                .send(ChatMessage.builder()
                        .title("Deployment finished")
                        .text("Version 1.4.0 is live")
                        .build());

        assertThat(result.status()).isEqualTo(202);
        CHAT.verify(postRequestedFor(urlEqualTo("/workflows/it-secret/triggers/manual"))
                .withRequestBody(equalToJson(
                        "{\"type\":\"message\",\"attachments\":[{\"content\":{\"type\":\"AdaptiveCard\"}}]}",
                        true,
                        true)));
    }

    private void executeTimer(String processInstanceId) {
        Job timer = managementService
                .createJobQuery()
                .processInstanceId(processInstanceId)
                .timers()
                .singleResult();
        managementService.executeJob(timer.getId());
    }

    private List<String> endedActivities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
