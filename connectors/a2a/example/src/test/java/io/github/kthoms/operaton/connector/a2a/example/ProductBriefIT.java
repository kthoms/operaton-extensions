/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.example;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs both roles end to end against PostgreSQL and real HTTP: the product-brief process calls the
 * application's own A2A endpoint through the connector, and an external client uses the endpoint the way a
 * remote agent would.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@Testcontainers
class ProductBriefIT {

    static final int PORT = freePort();
    static final String AGENT_TOKEN = "it-agent-token";
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
        registry.add("operaton.extensions.connector.a2a.connections.research.url", () -> "http://localhost:" + PORT);
        registry.add("operaton.extensions.connector.a2a.allowed-urls[0]", () -> "http://localhost:" + PORT);
        registry.add("operaton.extensions.connector.a2a.server.bearer-tokens", () -> AGENT_TOKEN);
        registry.add("operaton.extensions.connector.a2a.connections.research.bearer-token", () -> AGENT_TOKEN);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("no free port", e);
        }
    }

    @Test
    void theBriefProcessDelegatesResearchToTheRemoteAgent() {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("product-brief", Variables.putValue("topic", "e-bikes"));

        // the research task is asynchronous: the job executor runs it
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Task review = taskService
                    .createTaskQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            assertThat(review).isNotNull();
            assertThat(review.getName()).isEqualTo("Review brief");
        });
        assertThat((String) runtimeService.getVariable(instance.getId(), "research"))
                .startsWith("Research summary: Summarize the market for e-bikes");
    }

    @Test
    void aFailingSkillSurfacesAsAnIncidentOfTheCallingTask() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "product-brief", Variables.putValue("topic", "classified drones"));

        // the job fails on every retry, then the engine raises the incident
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            List<Incident> incidents = runtimeService
                    .createIncidentQuery()
                    .processInstanceId(instance.getId())
                    .list();
            assertThat(incidents).hasSize(1);
            assertThat(incidents.get(0).getActivityId()).isEqualTo("Task_Research");
            assertThat(incidents.get(0).getIncidentMessage()).contains("-32603");
        });
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void anExternalAgentApprovesAnExpenseThroughTheHumanTask() throws Exception {
        JsonNode card = JSON.readTree(get("/.well-known/agent-card.json").body());
        assertThat(card.at("/supportedInterfaces/0/url").asText()).isEqualTo("http://localhost:" + PORT + "/a2a");
        assertThat(card.get("skills"))
                .extracting(s -> s.get("id").asText())
                .contains("research-summary", "approve-expense");

        String messageId = UUID.randomUUID().toString();
        JsonNode created = send(messageId, "Laptop for Dana, 1800 EUR").at("/result/task");
        String taskId = created.get("id").asText();
        assertThat(created.at("/status/state").asText()).isEqualTo("TASK_STATE_WORKING");

        Task approve = taskService.createTaskQuery().processInstanceId(taskId).singleResult();
        assertThat(approve.getName()).isEqualTo("Approve expense");
        taskService.complete(approve.getId(), Map.of("approved", true, "comment", "Within budget"));

        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode done = rpc("GetTask", "{\"id\":\"" + taskId + "\"}").get("result");
            assertThat(done.at("/status/state").asText()).isEqualTo("TASK_STATE_COMPLETED");
            assertThat(done.at("/artifacts/0/artifactId").asText()).isEqualTo("approved");
            assertThat(done.at("/artifacts/0/parts/0/data").asBoolean()).isTrue();
            assertThat(done.at("/artifacts/1/parts/0/text").asText()).isEqualTo("Within budget");
        });
        // the same messageId is the same task
        assertThat(send(messageId, "Laptop for Dana, 1800 EUR")
                        .at("/result/task/id")
                        .asText())
                .isEqualTo(taskId);
    }

    @Test
    void theClientCanCancelAndTheEndpointRefusesCallersWithoutTheToken() throws Exception {
        String taskId = send(UUID.randomUUID().toString(), "Conference trip")
                .at("/result/task/id")
                .asText();
        JsonNode canceled = rpc("CancelTask", "{\"id\":\"" + taskId + "\"}").get("result");
        assertThat(canceled.at("/status/state").asText()).isEqualTo("TASK_STATE_CANCELED");
        assertThat(rpc("CancelTask", "{\"id\":\"" + taskId + "\"}")
                        .at("/error/code")
                        .asInt())
                .isEqualTo(-32002);
        assertThat(rpc("GetTask", "{\"id\":\"unknown\"}").at("/error/code").asInt())
                .isEqualTo(-32001);

        HttpRequest anonymous = HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/a2a"))
                .header("Content-Type", "application/json")
                .header("A2A-Version", "1.0")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        assertThat(HTTP.send(anonymous, HttpResponse.BodyHandlers.ofString()).statusCode())
                .isEqualTo(401);
    }

    private static JsonNode send(String messageId, String text) throws Exception {
        return rpc(
                "SendMessage",
                "{\"message\":{\"messageId\":\"" + messageId + "\",\"role\":\"ROLE_USER\","
                        + "\"parts\":[{\"text\":\"" + text + "\"}],\"metadata\":{\"skillId\":\"approve-expense\"}},"
                        + "\"configuration\":{\"returnImmediately\":true}}");
    }

    private static JsonNode rpc(String method, String params) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/a2a"))
                .header("Content-Type", "application/json")
                .header("A2A-Version", "1.0")
                .header("Authorization", "Bearer " + AGENT_TOKEN)
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}"))
                .build();
        return JSON.readTree(
                HTTP.send(request, HttpResponse.BodyHandlers.ofString()).body());
    }

    private static HttpResponse<String> get(String path) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + path))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
