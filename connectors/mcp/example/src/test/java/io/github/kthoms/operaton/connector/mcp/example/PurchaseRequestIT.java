/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.example;

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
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
 * Runs both roles end to end against PostgreSQL and real HTTP: an MCP client plays the AI assistant that files
 * purchases, and the purchase-request process calls the application's own {@code check_budget} tool through
 * the {@code mcp} connector.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@Testcontainers
class PurchaseRequestIT {

    static final int PORT = freePort();
    static final String AGENT_TOKEN = "it-agent-token";
    static final String LOOPBACK_TOKEN = "it-loopback-token";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
        registry.add("server.address", () -> "127.0.0.1");
        registry.add(
                "operaton.extensions.connector.mcp.connections.finance.url", () -> "http://127.0.0.1:" + PORT + "/mcp");
        String mcp = "operaton.extensions.connector.mcp.";
        registry.add(mcp + "server.clients.assistant.token", () -> AGENT_TOKEN);
        registry.add(mcp + "server.clients.finance-loopback.token", () -> LOOPBACK_TOKEN);
        registry.add(mcp + "connections.finance.bearer-token", () -> LOOPBACK_TOKEN);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    McpSyncClient assistant;

    static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("no free port", e);
        }
    }

    @BeforeEach
    void connect() {
        assistant = McpClient.sync(HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + PORT)
                        .endpoint("/mcp")
                        .addHttpRequestCustomizer((request, method, endpoint, body, context) ->
                                request.header("Authorization", "Bearer " + AGENT_TOKEN))
                        .build())
                .requestTimeout(Duration.ofSeconds(30))
                .build();
        assistant.initialize();
    }

    @AfterEach
    void disconnect() {
        assistant.close();
    }

    @Test
    void theAssistantFilesAPurchaseAndAManagerApprovesIt() {
        assertThat(assistant.listTools().tools())
                .extracting(McpSchema.Tool::name)
                .containsExactly(
                        "request_purchase", "get_process_instance_status"); // check_budget is the loopback client's

        Map<String, Object> started = structured(call("request_purchase", Map.of("item", "Laptop", "amount", 1800)));
        String id = (String) started.get("processInstanceId");
        assertThat(started).containsEntry("status", "running");

        // the connector task runs in the job executor and asks the finance server over MCP
        Task approve = awaitTask(id, "Approve purchase");
        assertThat(runtimeService.getVariable(id, "withinBudget")).isEqualTo(true);
        assertThat(runtimeService.getVariable(id, "item")).isEqualTo("Laptop");
        // the budget check ran as a process of its own, started through the endpoint by the connection's token
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .variableName("mcpTool")
                        .list())
                .extracting(variable -> variable.getValue())
                .contains("check_budget");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .variableName("mcpClient")
                        .list())
                .extracting(variable -> variable.getValue())
                .contains("assistant", "finance-loopback");

        assertThat(structured(call("get_process_instance_status", Map.of("processInstanceId", id))))
                .containsEntry("status", "running");
        taskService.complete(approve.getId(), Map.of("approved", true, "comment", "Go ahead"));

        Map<String, Object> done = structured(call("get_process_instance_status", Map.of("processInstanceId", id)));
        assertThat(done).containsEntry("status", "completed");
        assertThat(done.get("outputs")).isEqualTo(Map.of("approved", true, "comment", "Go ahead"));
    }

    @Test
    void aPurchaseOverTheBudgetIsRejectedWithoutAManager() {
        String id = (String) structured(call("request_purchase", Map.of("item", "Yacht", "amount", 90000)))
                .get("processInstanceId");

        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Map<String, Object> status =
                    structured(call("get_process_instance_status", Map.of("processInstanceId", id)));
            assertThat(status).containsEntry("status", "completed");
            assertThat(status.get("outputs")).isEqualTo(Map.of("approved", false, "comment", "Over budget"));
        });
        assertThat(taskService.createTaskQuery().processInstanceId(id).count()).isZero();
    }

    @Test
    void aFailingBudgetCheckRoutesTheProcessToAManualCheck() {
        // a negative amount makes check_budget fail to start; the tool error becomes the BPMN error MCP_TOOL_ERROR
        String id = (String) structured(call("request_purchase", Map.of("item", "Refund", "amount", -5)))
                .get("processInstanceId");

        awaitTask(id, "Check budget manually");
        assertThat(runtimeService.getVariable(id, "mcpTool")).isEqualTo("check_budget");
        assertThat((String) runtimeService.getVariable(id, "mcpErrorText"))
                .isEqualTo("The process could not be started; the engine log has the reason");
    }

    @Test
    void eachClientMayCallOnlyItsOwnTools() {
        McpSchema.CallToolResult budget = call("check_budget", Map.of("amount", 10));
        assertThat(budget.isError()).isTrue();
        assertThat(((McpSchema.TextContent) budget.content().get(0)).text())
                .isEqualTo("This client is not allowed to call the tool 'check_budget'");

        McpSyncClient loopback = McpClient.sync(HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + PORT)
                        .endpoint("/mcp")
                        .addHttpRequestCustomizer((request, method, endpoint, body, context) ->
                                request.header("Authorization", "Bearer " + LOOPBACK_TOKEN))
                        .build())
                .build();
        try {
            loopback.initialize();
            McpSchema.CallToolResult purchase = loopback.callTool(McpSchema.CallToolRequest.builder("request_purchase")
                    .arguments(Map.of("item", "Laptop", "amount", 10))
                    .build());
            assertThat(purchase.isError()).isTrue();
        } finally {
            loopback.close();
        }
    }

    @Test
    void theEndpointRefusesCallersWithoutTheToken() throws Exception {
        HttpRequest anonymous = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> response =
                HttpClient.newHttpClient().send(anonymous, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
    }

    private McpSchema.CallToolResult call(String tool, Map<String, Object> arguments) {
        return assistant.callTool(
                McpSchema.CallToolRequest.builder(tool).arguments(arguments).build());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(McpSchema.CallToolResult result) {
        assertThat(result.structuredContent()).isInstanceOf(Map.class);
        return (Map<String, Object>) result.structuredContent();
    }

    private Task awaitTask(String processInstanceId, String name) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            List<Task> tasks = taskService
                    .createTaskQuery()
                    .processInstanceId(processInstanceId)
                    .list();
            assertThat(tasks).extracting(Task::getName).containsExactly(name);
        });
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
    }
}
