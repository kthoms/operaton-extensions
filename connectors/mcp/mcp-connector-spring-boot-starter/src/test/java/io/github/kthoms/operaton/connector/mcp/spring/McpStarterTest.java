/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.mcp.McpConnection;
import io.github.kthoms.operaton.connector.mcp.McpPlugin;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

/**
 * The inbound side end to end: the starter's auto-configuration in a real Tomcat, an engine with the test
 * processes, and the official MCP SDK client talking Streamable HTTP to it.
 */
class McpStarterTest {

    private static final String PREFIX = "operaton.extensions.connector.mcp.";
    private static final String TOKEN = "agent-secret";
    private static final String OTHER_TOKEN = "other-agent-secret";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Configuration
    static class EngineConfig {

        static volatile String history = "full";

        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
            c.setJdbcUrl("jdbc:h2:mem:mcp-starter-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
            c.setJobExecutorActivate(false);
            c.setHistory(history);
            ProcessEngine engine = c.buildProcessEngine();
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("tool-auto.bpmn")
                    .addClasspathResource("tool-approval.bpmn")
                    .addClasspathResource("tool-incident.bpmn")
                    .addClasspathResource("tool-forgetful.bpmn")
                    .addClasspathResource("tool-terminated.bpmn")
                    .deploy();
            return engine;
        }

        @Bean
        TomcatServletWebServerFactory tomcat() {
            // bound to 127.0.0.1 alone, so that no other process on this machine can hold the same port there
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
            factory.setAddress(java.net.InetAddress.getLoopbackAddress());
            return factory;
        }
    }

    private AnnotationConfigServletWebServerApplicationContext context;
    private final java.util.List<McpSyncClient> clients = new java.util.ArrayList<>();

    @AfterEach
    void stop() {
        clients.forEach(McpSyncClient::close);
        if (context != null) {
            context.close();
        }
        EngineConfig.history = "full";
    }

    private static Map<String, Object> baseProperties() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put(PREFIX + "server.enabled", "true");
        p.put(PREFIX + "server.name", "Test server");
        p.put(PREFIX + "server.bearer-tokens", TOKEN + "," + OTHER_TOKEN);
        p.put(PREFIX + "server.blocking-timeout", "PT0S");
        p.put(PREFIX + "server.tools.echo.process-definition-key", "tool-auto");
        p.put(PREFIX + "server.tools.echo.title", "Echo");
        p.put(PREFIX + "server.tools.echo.description", "Echoes the text");
        p.put(PREFIX + "server.tools.echo.inputs.text.description", "The text to echo");
        p.put(PREFIX + "server.tools.echo.inputs.text.required", "true");
        p.put(PREFIX + "server.tools.echo.output-variables", "result");
        p.put(PREFIX + "server.tools.approve_expense.process-definition-key", "tool-approval");
        p.put(PREFIX + "server.tools.approve_expense.description", "Asks a manager to approve an expense");
        p.put(PREFIX + "server.tools.approve_expense.inputs.item.description", "What is bought");
        p.put(PREFIX + "server.tools.approve_expense.inputs.item.required", "true");
        p.put(PREFIX + "server.tools.approve_expense.inputs.amount.type", "integer");
        p.put(PREFIX + "server.tools.approve_expense.inputs.amount.description", "Price in euro cents");
        p.put(PREFIX + "server.tools.approve_expense.inputs.details.type", "object");
        p.put(PREFIX + "server.tools.approve_expense.inputs.details.description", "Further details");
        p.put(PREFIX + "server.tools.approve_expense.output-variables", "approved,comment");
        p.put(PREFIX + "server.tools.flaky.process-definition-key", "tool-incident");
        p.put(PREFIX + "server.tools.flaky.description", "A process that gets stuck");
        p.put(PREFIX + "server.tools.forgetful.process-definition-key", "tool-forgetful");
        p.put(PREFIX + "server.tools.forgetful.description", "A process that forgets its output");
        p.put(PREFIX + "server.tools.forgetful.output-variables", "result");
        p.put(PREFIX + "server.tools.terminated.process-definition-key", "tool-terminated");
        p.put(PREFIX + "server.tools.terminated.description", "A process that ends with a terminate event");
        return p;
    }

    private AnnotationConfigServletWebServerApplicationContext start(Map<String, Object> properties) {
        context = new AnnotationConfigServletWebServerApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
        context.register(EngineConfig.class, McpConnectorAutoConfiguration.class, McpServerAutoConfiguration.class);
        context.refresh();
        return context;
    }

    private AnnotationConfigServletWebServerApplicationContext start() {
        return start(baseProperties());
    }

    /** 127.0.0.1 and not localhost: a name that may resolve to ::1 can reach another process that holds the same port there. */
    private String url() {
        return "http://127.0.0.1:" + context.getWebServer().getPort();
    }

    private McpSyncClient client(String token) {
        HttpClientStreamableHttpTransport.Builder builder =
                HttpClientStreamableHttpTransport.builder(url()).endpoint("/mcp");
        if (token != null) {
            builder.addHttpRequestCustomizer(
                    (request, method, endpoint, body, ctx) -> request.header("Authorization", "Bearer " + token));
        }
        McpSyncClient client = McpClient.sync(builder.build())
                .requestTimeout(Duration.ofSeconds(20))
                .initializationTimeout(Duration.ofSeconds(20))
                .build();
        client.initialize();
        clients.add(client);
        return client;
    }

    private static McpSchema.CallToolResult call(McpSyncClient client, String tool, Map<String, Object> arguments) {
        return client.callTool(
                McpSchema.CallToolRequest.builder(tool).arguments(arguments).build());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(McpSchema.CallToolResult result) {
        assertThat(result.structuredContent()).isInstanceOf(Map.class);
        return (Map<String, Object>) result.structuredContent();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(McpSchema.Tool tool) {
        return (Map<String, Object>) tool.inputSchema().get("properties");
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    /** The id the server derives from a bare bearer token: client- and the first 12 hex digits of its SHA-256. */
    private static String clientId(String token) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder id = new StringBuilder("client-");
        for (int i = 0; i < 6; i++) {
            id.append(String.format("%02x", digest[i]));
        }
        return id.toString();
    }

    private ProcessEngine engine() {
        return context.getBean(ProcessEngine.class);
    }

    private HttpResponse<String> post(String body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url() + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(request::header);
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
            + "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"raw\",\"version\":\"1\"}}}";

    // ------------------------------------------------------------------ authentication

    @Test
    void theEndpointNeedsTheBearerTokenAndAnswersTheHandshakeWithIt() throws Exception {
        start();

        HttpResponse<String> anonymous = post(INITIALIZE, Map.of());
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(anonymous.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer nope")).statusCode())
                .isEqualTo(401);
        assertThat(post(INITIALIZE, Map.of("Authorization", "Basic " + TOKEN)).statusCode())
                .isEqualTo(401);

        HttpResponse<String> ok = post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN));
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode result = JSON.readTree(ok.body()).get("result");
        assertThat(result.at("/serverInfo/name").asText()).isEqualTo("Test server");
        assertThat(result.at("/capabilities/tools")).isNotNull();
    }

    @Test
    void theStatelessEndpointAnswersACallWithoutAHandshakeFirst() throws Exception {
        start();

        HttpResponse<String> response = post(
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}", Map.of("Authorization", "Bearer " + TOKEN));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        JsonNode tools = JSON.readTree(response.body()).at("/result/tools");
        assertThat(tools.get(0).get("name").asText()).isEqualTo("echo");
    }

    @Test
    void anonymousCallersAreServedOnlyWhenTheConfigurationSaysSo() {
        Map<String, Object> properties = baseProperties();
        properties.remove(PREFIX + "server.bearer-tokens");
        properties.put(PREFIX + "server.allow-anonymous", "true");
        properties.put(PREFIX + "server.allowed-origins", "http://127.0.0.1:*");
        start(properties);

        McpSyncClient anonymous = client(null);
        McpSchema.CallToolResult result = call(anonymous, "echo", Map.of("text", "hi"));
        assertThat(structured(result)).containsEntry("status", "completed");
    }

    @Test
    void aRequestFromAForeignOriginIsRefusedWhenOriginsAreListed() throws Exception {
        Map<String, Object> properties = baseProperties();
        properties.put(PREFIX + "server.allowed-origins", "https://app.example.com");
        start(properties);

        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", "https://evil.example.com"))
                        .statusCode())
                .isEqualTo(403);
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", "https://app.example.com"))
                        .statusCode())
                .isEqualTo(200);
    }

    @Test
    void withoutListsOnlyAnOriginThatIsTheServersOwnHostIsAccepted() throws Exception {
        start();
        String own = "http://127.0.0.1:" + context.getWebServer().getPort();
        Map<String, String> auth = Map.of("Authorization", "Bearer " + TOKEN);

        assertThat(post(INITIALIZE, auth).statusCode()).isEqualTo(200); // no Origin: a non-browser client
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", own))
                        .statusCode())
                .isEqualTo(200);
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", "http://evil.example.com"))
                        .statusCode())
                .isEqualTo(403);
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", "http://127.0.0.1:1"))
                        .statusCode())
                .isEqualTo(403);
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", "null"))
                        .statusCode())
                .isEqualTo(403);
    }

    @Test
    void allowedHostsRefuseAHostThatIsNotListedEvenWithoutAnOrigin() throws Exception {
        Map<String, Object> properties = baseProperties();
        properties.put(PREFIX + "server.allowed-hosts", "app.example.com:*");
        start(properties);

        // the request arrives with the Host 127.0.0.1:<port>, which a rebinding page cannot change to a listed name
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN)).statusCode())
                .isEqualTo(421);
        context.close();

        Map<String, Object> listed = baseProperties();
        listed.put(PREFIX + "server.allowed-hosts", "127.0.0.1:*");
        start(listed);
        Map<String, String> auth = Map.of("Authorization", "Bearer " + TOKEN);
        assertThat(post(INITIALIZE, auth).statusCode()).isEqualTo(200);
        // listing only hosts must not switch the Origin check off: the own host passes, any other origin does not
        String own = "http://127.0.0.1:" + context.getWebServer().getPort();
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", own))
                        .statusCode())
                .isEqualTo(200);
        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN, "Origin", "https://evil.example.com"))
                        .statusCode())
                .isEqualTo(403);
    }

    @Test
    void aClientMayCallOnlyTheToolsItsConfigurationLists() {
        Map<String, Object> properties = baseProperties();
        properties.put(PREFIX + "server.clients.limited.token", "limited-secret");
        properties.put(PREFIX + "server.clients.limited.tools", "echo");
        start(properties);
        McpSyncClient limited = client("limited-secret");

        assertThat(limited.listTools().tools()).extracting(McpSchema.Tool::name).containsExactly("echo");
        assertThat(client(TOKEN).listTools().tools()).hasSize(6);

        assertThat(structured(call(limited, "echo", Map.of("text", "ok")))).containsEntry("status", "completed");
        McpSchema.CallToolResult denied = call(limited, "approve_expense", Map.of("item", "Laptop"));
        assertThat(denied.isError()).isTrue();
        assertThat(text(denied)).isEqualTo("This client is not allowed to call the tool 'approve_expense'");
        assertThat(call(limited, "get_process_instance_status", Map.of("processInstanceId", "1"))
                        .isError())
                .isTrue();
        // the denied call started nothing, and the client's id is its name
        assertThat(engine().getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("tool-approval")
                        .count())
                .isZero();
        assertThat(engine().getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .variableName("mcpClient")
                        .list())
                .extracting(v -> v.getValue())
                .containsExactly("limited");
        // a client without a list may call everything
        assertThat(call(client(TOKEN), "approve_expense", Map.of("item", "Laptop"))
                        .isError())
                .isFalse();
    }

    @Test
    void anIntegerOutsideTheRangeOfALongFailsLoudlyAndTheBoundaryPasses() {
        start();
        McpSyncClient client = client(TOKEN);

        for (Object tooBig : List.<Object>of(1e30, new java.math.BigInteger("9223372036854775808"), 1.5)) {
            McpSchema.CallToolResult result = call(client, "approve_expense", Map.of("item", "x", "amount", tooBig));
            assertThat(result.isError()).as(String.valueOf(tooBig)).isTrue();
        }
        assertThat(engine().getRuntimeService().createProcessInstanceQuery().count())
                .isZero();

        Map<String, Object> max =
                structured(call(client, "approve_expense", Map.of("item", "x", "amount", Long.MAX_VALUE)));
        assertThat(engine().getRuntimeService().getVariable((String) max.get("processInstanceId"), "amount"))
                .isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void aTooLargeRequestIsRejected() throws Exception {
        Map<String, Object> properties = baseProperties();
        properties.put(PREFIX + "server.max-request-bytes", "50");
        start(properties);

        assertThat(post(INITIALIZE, Map.of("Authorization", "Bearer " + TOKEN)).statusCode())
                .isEqualTo(413);
    }

    // ------------------------------------------------------------------ tools

    @Test
    void theToolsAndTheirInputSchemasComeFromTheConfiguration() {
        start();
        McpSyncClient client = client(TOKEN);

        List<McpSchema.Tool> tools = client.listTools().tools();
        assertThat(tools)
                .extracting(McpSchema.Tool::name)
                .containsExactly(
                        "echo", "approve_expense", "flaky", "forgetful", "terminated", "get_process_instance_status");

        McpSchema.Tool echo = tools.get(0);
        assertThat(echo.title()).isEqualTo("Echo");
        assertThat(echo.description()).isEqualTo("Echoes the text");
        assertThat(echo.inputSchema())
                .containsEntry("type", "object")
                .containsEntry("additionalProperties", false)
                .containsEntry("required", List.of("text"))
                .containsEntry(
                        "properties", Map.of("text", Map.of("type", "string", "description", "The text to echo")));

        McpSchema.Tool approve = tools.get(1);
        assertThat(approve.inputSchema()).containsEntry("required", List.of("item"));
        Map<String, Object> approveProperties = properties(approve);
        assertThat(approveProperties).containsOnlyKeys("item", "amount", "details");
        assertThat(approveProperties.get("amount"))
                .isEqualTo(Map.of("type", "integer", "description", "Price in euro cents"));
        assertThat(approveProperties.get("details"))
                .isEqualTo(Map.of("type", "object", "description", "Further details"));

        McpSchema.Tool status = tools.get(5);
        assertThat(status.annotations().readOnlyHint()).isTrue();
        assertThat(status.inputSchema()).containsEntry("required", List.of("processInstanceId"));
        assertThat(client.getServerInfo().name()).isEqualTo("Test server");
    }

    @Test
    void aProcessThatEndsAtOnceReturnsItsOutputsInTheToolResult() throws Exception {
        start();
        McpSyncClient client = client(TOKEN);

        McpSchema.CallToolResult result = call(client, "echo", Map.of("text", "ping"));

        assertThat(result.isError()).isFalse();
        Map<String, Object> body = structured(result);
        assertThat(body).containsEntry("tool", "echo").containsEntry("status", "completed");
        assertThat(body.get("outputs")).isEqualTo(Map.of("result", "Echo: ping"));
        assertThat((String) body.get("processInstanceId")).isNotBlank();
        assertThat(text(result)).contains("\"status\":\"completed\"").contains("Echo: ping");
        // the instance carries its caller and its tool as process variables
        var variables = engine().getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId((String) body.get("processInstanceId"))
                .list();
        assertThat(variables)
                .extracting(v -> v.getName() + "=" + v.getValue())
                .contains("mcpClient=" + clientId(TOKEN), "mcpTool=echo", "text=ping");
    }

    @Test
    void aLongRunningProcessReturnsRunningAndTheStatusToolFollowsItToCompletion() throws Exception {
        start();
        McpSyncClient client = client(TOKEN);

        McpSchema.CallToolResult started = call(
                client,
                "approve_expense",
                Map.of("item", "Laptop", "amount", 180000, "details", Map.of("for", "Dana", "tags", List.of("it"))));
        Map<String, Object> startBody = structured(started);
        String id = (String) startBody.get("processInstanceId");
        assertThat(startBody).containsEntry("status", "running");
        assertThat(startBody).doesNotContainKey("outputs");

        // typed process variables: the integer is a Long, the object a JSON string
        var runtime = engine().getRuntimeService();
        assertThat(runtime.getVariable(id, "amount")).isEqualTo(180000L);
        assertThat(runtime.getVariable(id, "item")).isEqualTo("Laptop");
        // the arguments arrive as a map without a key order: compare the JSON, not its text
        assertThat(JSON.readTree((String) runtime.getVariable(id, "details")))
                .isEqualTo(JSON.readTree("{\"for\":\"Dana\",\"tags\":[\"it\"]}"));

        Map<String, Object> running =
                structured(call(client, "get_process_instance_status", Map.of("processInstanceId", id)));
        assertThat(running).containsEntry("status", "running").containsEntry("tool", "approve_expense");

        Task task = engine().getTaskService()
                .createTaskQuery()
                .processInstanceId(id)
                .singleResult();
        assertThat(task.getName()).isEqualTo("Approve expense");
        engine().getTaskService().complete(task.getId(), Map.of("approved", true, "comment", "ok"));

        McpSchema.CallToolResult done = call(client, "get_process_instance_status", Map.of("processInstanceId", id));
        assertThat(done.isError()).isFalse();
        Map<String, Object> doneBody = structured(done);
        assertThat(doneBody).containsEntry("status", "completed");
        assertThat(doneBody.get("outputs")).isEqualTo(Map.of("approved", true, "comment", "ok"));
    }

    @Test
    void aToolCallWaitsForTheBlockingTimeoutAndReturnsTheCompletedInstance() throws Exception {
        Map<String, Object> properties = baseProperties();
        properties.put(PREFIX + "server.blocking-timeout", "PT10S");
        properties.put(PREFIX + "server.poll-interval", "PT0.05S");
        start(properties);
        McpSyncClient client = client(TOKEN);

        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread approver = new Thread(() -> {
            try {
                for (int i = 0; i < 200; i++) {
                    Task task = engine().getTaskService().createTaskQuery().singleResult();
                    if (task != null) {
                        Thread.sleep(300);
                        engine().getTaskService()
                                .complete(task.getId(), Map.of("approved", false, "comment", "too dear"));
                        return;
                    }
                    Thread.sleep(50);
                }
            } catch (Exception e) {
                failure.set(e);
            }
        });
        approver.start();

        McpSchema.CallToolResult result = call(client, "approve_expense", Map.of("item", "Yacht"));
        approver.join();

        assertThat(failure.get()).isNull();
        Map<String, Object> body = structured(result);
        assertThat(body).containsEntry("status", "completed");
        assertThat(body.get("outputs")).isEqualTo(Map.of("approved", false, "comment", "too dear"));
    }

    @Test
    void aClientSeesOnlyTheInstancesItStarted() {
        start();
        McpSyncClient owner = client(TOKEN);
        McpSyncClient stranger = client(OTHER_TOKEN);

        String id = (String) structured(call(owner, "approve_expense", Map.of("item", "Laptop")))
                .get("processInstanceId");

        McpSchema.CallToolResult foreign =
                call(stranger, "get_process_instance_status", Map.of("processInstanceId", id));
        McpSchema.CallToolResult unknown =
                call(stranger, "get_process_instance_status", Map.of("processInstanceId", "no-such-id"));
        assertThat(foreign.isError()).isTrue();
        assertThat(text(foreign)).isEqualTo("No process instance '" + id + "' was started through this server by you");
        // another client's instance looks exactly like an unknown one
        assertThat(text(unknown)).isEqualTo(text(foreign).replace(id, "no-such-id"));
        assertThat(structured(call(owner, "get_process_instance_status", Map.of("processInstanceId", id))))
                .containsEntry("status", "running");
    }

    @Test
    void aProcessInstanceStartedOutsideMcpIsNotVisible() {
        start();
        String id = engine().getRuntimeService()
                .startProcessInstanceByKey("tool-approval")
                .getProcessInstanceId();

        McpSchema.CallToolResult result =
                call(client(TOKEN), "get_process_instance_status", Map.of("processInstanceId", id));

        assertThat(result.isError()).isTrue();
    }

    @Test
    void invalidArgumentsAreReportedAsToolErrorsAndStartNothing() {
        start();
        McpSyncClient client = client(TOKEN);

        for (Map<String, Object> arguments : List.<Map<String, Object>>of(
                Map.of(), // required text missing
                Map.of("text", 42), // wrong type
                Map.of("text", "x", "extra", "y"))) { // undeclared argument
            McpSchema.CallToolResult result = call(client, "echo", arguments);
            assertThat(result.isError()).as(arguments.toString()).isTrue();
        }
        McpSchema.CallToolResult fraction = call(client, "approve_expense", Map.of("item", "x", "amount", 1.5));
        assertThat(fraction.isError()).isTrue();
        assertThat(engine().getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(engine().getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @Test
    void anIncidentKeepsTheInstanceRunningAndIsReportedWithoutItsText() {
        start();
        McpSyncClient client = client(TOKEN);

        Map<String, Object> started = structured(call(client, "flaky", Map.of()));
        String id = (String) started.get("processInstanceId");
        assertThat(started).containsEntry("status", "running").doesNotContainKey("message");

        Job job = engine().getManagementService()
                .createJobQuery()
                .processInstanceId(id)
                .singleResult();
        engine().getManagementService().setJobRetries(job.getId(), 0);

        Map<String, Object> blocked =
                structured(call(client, "get_process_instance_status", Map.of("processInstanceId", id)));
        assertThat(blocked).containsEntry("status", "running");
        assertThat(blocked.get("message")).isEqualTo("The process is blocked by an incident and waits for an operator");
    }

    @Test
    void aProcessThatEndsWithoutItsOutputVariablesIsFailed() {
        start();

        McpSchema.CallToolResult result = call(client(TOKEN), "forgetful", Map.of());

        assertThat(result.isError()).isTrue();
        Map<String, Object> body = structured(result);
        assertThat(body).containsEntry("status", "failed");
        assertThat((String) body.get("message")).contains("without setting the output variables [result]");
    }

    @Test
    void aCanceledInstanceIsReportedAsCanceled() {
        start();
        McpSyncClient client = client(TOKEN);
        String id = (String) structured(call(client, "approve_expense", Map.of("item", "Laptop")))
                .get("processInstanceId");

        // a deletion marked as external, which is what Cockpit and the REST API do
        engine().getRuntimeService().deleteProcessInstance(id, "operator decision with a secret reason", false, true);

        Map<String, Object> body =
                structured(call(client, "get_process_instance_status", Map.of("processInstanceId", id)));
        assertThat(body).containsEntry("status", "canceled").containsEntry("message", "The process was canceled");
        assertThat(body.toString()).doesNotContain("secret reason");
    }

    @Test
    void aDeletionByTheJavaApiIsReportedAsTerminatedAndNeverShowsTheReason() {
        start();
        McpSyncClient client = client(TOKEN);
        String id = (String) structured(call(client, "approve_expense", Map.of("item", "Laptop")))
                .get("processInstanceId");

        engine().getRuntimeService().deleteProcessInstance(id, "app code with a secret reason");

        McpSchema.CallToolResult result = call(client, "get_process_instance_status", Map.of("processInstanceId", id));
        assertThat(result.isError()).isTrue();
        Map<String, Object> body = structured(result);
        assertThat(body).containsEntry("status", "failed").containsEntry("message", "The process was terminated");
        assertThat(body.toString()).doesNotContain("secret reason");
    }

    @Test
    void aTerminateEndEventOfTheProcessEndsItAsCompleted() {
        start();

        McpSchema.CallToolResult result = call(client(TOKEN), "terminated", Map.of());

        // the engine records a terminate end event of the process itself as a normal completion
        assertThat(result.isError()).isFalse();
        assertThat(structured(result)).containsEntry("status", "completed");
    }

    @Test
    void aSuspendedInstanceIsReportedAsSuspended() {
        start();
        McpSyncClient client = client(TOKEN);
        String id = (String) structured(call(client, "approve_expense", Map.of("item", "Laptop")))
                .get("processInstanceId");

        engine().getRuntimeService().suspendProcessInstanceById(id);

        assertThat(structured(call(client, "get_process_instance_status", Map.of("processInstanceId", id))))
                .containsEntry("status", "suspended");
    }

    @Test
    void theStatusToolNeedsAnInstanceId() {
        start();
        McpSyncClient client = client(TOKEN);

        McpSchema.CallToolResult result = call(client, "get_process_instance_status", Map.of("processInstanceId", " "));

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).contains("processInstanceId");
    }

    @Test
    void theStatusToolCanBeSwitchedOff() {
        Map<String, Object> properties = baseProperties();
        properties.put(PREFIX + "server.status-tool", "false");
        start(properties);

        assertThat(client(TOKEN).listTools().tools())
                .extracting(McpSchema.Tool::name)
                .doesNotContain("get_process_instance_status");
    }

    @Test
    void aProcessThatCannotBeStartedGivesAGenericToolErrorAndLogsTheReason() {
        Map<String, Object> properties = baseProperties();
        properties.put(PREFIX + "server.tools.missing.process-definition-key", "no-such-process");
        properties.put(PREFIX + "server.tools.missing.description", "Points at a process that is not deployed");
        start(properties);

        McpSchema.CallToolResult result = call(client(TOKEN), "missing", Map.of());

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).isEqualTo("The process could not be started; the engine log has the reason");
    }

    // ------------------------------------------------------------------ configuration

    @Test
    void invalidServerConfigurationStopsTheStartup() {
        Map<String, Object> noTools = new LinkedHashMap<>();
        noTools.put(PREFIX + "server.enabled", "true");
        noTools.put(PREFIX + "server.name", "x");
        noTools.put(PREFIX + "server.allow-anonymous", "true");
        assertThatThrownBy(() -> start(noTools)).hasStackTraceContaining("configure at least one tool");

        Map<String, Object> anonymousOpen = new LinkedHashMap<>(noTools);
        anonymousOpen.putAll(baseProperties());
        anonymousOpen.remove(PREFIX + "server.bearer-tokens");
        anonymousOpen.put(PREFIX + "server.allow-anonymous", "true");
        assertThatThrownBy(() -> start(anonymousOpen))
                .hasStackTraceContaining("an anonymous server needs allowed-origins or allowed-hosts");

        Map<String, Object> longWait = baseProperties();
        longWait.put(PREFIX + "server.blocking-timeout", "PT5M");
        assertThatThrownBy(() -> start(longWait)).hasStackTraceContaining("blocking-timeout must not exceed");

        Map<String, Object> badPath = baseProperties();
        badPath.put(PREFIX + "server.path", "mcp/");
        assertThatThrownBy(() -> start(badPath)).hasStackTraceContaining("server.path");

        Map<String, Object> badSize = baseProperties();
        badSize.put(PREFIX + "server.max-request-bytes", "0");
        assertThatThrownBy(() -> start(badSize)).hasStackTraceContaining("max-request-bytes must be positive");
    }

    @Test
    void theServerNeedsAHistoryThatReachesTheVariables() {
        EngineConfig.history = "none";

        assertThatThrownBy(() -> start()).hasStackTraceContaining("history level is 'none', it must be audit or full");
    }

    @Test
    void theServerIsOffUnlessEnabledAndTheServerPathIsConfigurable() {
        Map<String, Object> off = baseProperties();
        off.put(PREFIX + "server.enabled", "false");
        start(off);
        assertThat(context.getBeansOfType(io.github.kthoms.operaton.connector.mcp.server.McpProcessServer.class))
                .isEmpty();
        context.close();

        Map<String, Object> moved = baseProperties();
        moved.put(PREFIX + "server.path", "/api/mcp");
        start(moved);
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport.builder(url())
                .endpoint("/api/mcp")
                .addHttpRequestCustomizer(
                        (request, method, endpoint, body, ctx) -> request.header("Authorization", "Bearer " + TOKEN))
                .build();
        McpSyncClient client = McpClient.sync(transport).build();
        clients.add(client);
        client.initialize();
        assertThat(client.listTools().tools()).isNotEmpty();
    }

    @Test
    void connectionsAreBoundIntoThePlugin() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put(PREFIX + "connections.tools.url", "https://tools.example.com/mcp");
        properties.put(PREFIX + "connections.tools.transport", "sse");
        properties.put(PREFIX + "connections.tools.bearer-token", "tok");
        properties.put(PREFIX + "connections.tools.request-timeout", "45s");
        properties.put(PREFIX + "default-request-timeout", "PT5M");
        properties.put(PREFIX + "allowed-urls", "https://a.example.com,https://b.example.com/tools");
        start(properties);

        McpPlugin plugin = context.getBean(McpPlugin.class);
        McpConnection tools = plugin.getConnections().get("tools");
        assertThat(tools.getUrl()).isEqualTo("https://tools.example.com/mcp");
        assertThat(tools.getTransport()).isEqualTo(McpConnection.Transport.SSE);
        assertThat(tools.getRequestTimeout()).isEqualTo(Duration.ofSeconds(45));
        assertThat(plugin.getDefaultRequestTimeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(plugin.getAllowedUrls()).containsExactly("https://a.example.com", "https://b.example.com/tools");
        assertThat(context.getBeansOfType(io.github.kthoms.operaton.connector.mcp.server.McpProcessServer.class))
                .isEmpty();
        context.close();

        start(Map.of(PREFIX + "enabled", "false"));
        assertThat(context.getBeansOfType(McpPlugin.class)).isEmpty();
    }
}
