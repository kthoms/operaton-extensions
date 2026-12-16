/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The mcp connector and delegate inside a real engine against real SDK servers (Streamable HTTP and SSE). */
class McpOutboundEngineTest {

    static final String TOKEN = "s3cr3t-token";
    static final McpTestServer SECURED = McpTestServer.streamable(TOKEN);
    static final McpTestServer OPEN = McpTestServer.streamable(null);
    static final McpTestServer LEGACY = McpTestServer.sse(null);

    static final int DEAD_PORT = closedPort();
    static final Redirector REDIRECTOR = new Redirector(OPEN.streamableUrl());
    static final RogueSse ROGUE = new RogueSse(OPEN.baseUrl() + "/mcp-messages");

    static ProcessEngine ENGINE = TestEngines.build("mcp-outbound", plugin());

    @RegisterExtension
    static ProcessEngineExtension extension =
            ProcessEngineExtension.builder().useProcessEngine(ENGINE).build();

    RuntimeService runtimeService;
    TaskService taskService;

    static McpPlugin plugin() {
        McpConnection tools = new McpConnection();
        tools.setUrl(SECURED.streamableUrl());
        tools.setBearerToken(TOKEN);
        McpConnection keyed = new McpConnection();
        keyed.setUrl(OPEN.streamableUrl());
        keyed.setApiKey("key-123");
        keyed.setApiKeyHeader("X-Tool-Key");
        keyed.getHeaders().put("X-Tenant", "acme");
        McpConnection sse = new McpConnection();
        sse.setUrl(LEGACY.sseUrl());
        sse.setTransport(McpConnection.Transport.SSE);
        McpConnection wrong = new McpConnection();
        wrong.setUrl(SECURED.streamableUrl());
        wrong.setBearerToken("wrong-token-value");
        McpConnection dead = new McpConnection();
        dead.setUrl("http://127.0.0.1:" + DEAD_PORT + "/mcp");
        McpConnection deadQuery = new McpConnection();
        deadQuery.setUrl("http://127.0.0.1:" + DEAD_PORT + "/mcp?apikey=topsecretkey");
        McpConnection impatient = new McpConnection();
        impatient.setUrl(SECURED.streamableUrl());
        impatient.setBearerToken(TOKEN);
        impatient.setRequestTimeout(Duration.ofMillis(500));
        McpConnection redirecting = new McpConnection();
        redirecting.setUrl(REDIRECTOR.url());
        redirecting.setBearerToken("redirect-token");
        McpConnection rogue = new McpConnection();
        rogue.setUrl(ROGUE.url());
        rogue.setTransport(McpConnection.Transport.SSE);
        rogue.setBearerToken("rogue-token");
        rogue.setRequestTimeout(Duration.ofSeconds(3));
        McpPlugin plugin = new McpPlugin();
        plugin.addConnection("dead", dead)
                .addConnection("dead-query", deadQuery)
                .addConnection("impatient", impatient)
                .addConnection("redirecting", redirecting)
                .addConnection("rogue", rogue)
                .addConnection("tools", tools)
                .addConnection("keyed", keyed)
                .addConnection("sse", sse)
                .addConnection("wrong", wrong);
        plugin.setAllowedUrls(List.of(OPEN.baseUrl(), LEGACY.baseUrl()));
        plugin.setMaxResultChars(2000);
        return plugin;
    }

    @AfterAll
    static void stop() {
        ENGINE.close();
        SECURED.close();
        OPEN.close();
        LEGACY.close();
        REDIRECTOR.close();
        ROGUE.close();
    }

    @BeforeEach
    void setUp() {
        SECURED.reset();
        OPEN.reset();
        LEGACY.reset();
        REDIRECTOR.requests.set(0);
        runtimeService = ENGINE.getRuntimeService();
        taskService = ENGINE.getTaskService();
    }

    /** All inputs of mcp-generic.bpmn must exist as variables (null is fine). */
    static Map<String, Object> inputs(Object... keysAndValues) {
        Map<String, Object> vars = new LinkedHashMap<>();
        for (String key : List.of(
                "operation",
                "connection",
                "url",
                "transport",
                "tool",
                "arguments",
                "uri",
                "prompt",
                "headers",
                "onToolError")) {
            vars.put(key, null);
        }
        for (int i = 0; i < keysAndValues.length; i += 2) {
            vars.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return vars;
    }

    ProcessInstance run(Object... keysAndValues) {
        return runtimeService.startProcessInstanceByKey("mcp-generic", inputs(keysAndValues));
    }

    Object variable(ProcessInstance instance, String name) {
        return runtimeService.getVariable(instance.getId(), name);
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void callsAToolWithMapArgumentsAndSendsTheBearerToken() {
        ProcessInstance instance =
                run("connection", "tools", "tool", "echo", "arguments", Map.of("message", "hi there"));

        assertThat(variable(instance, "text")).isEqualTo("echo: hi there");
        assertThat(variable(instance, "isError")).isEqualTo(false);
        assertThat((String) variable(instance, "content"))
                .contains("\"type\":\"text\"")
                .contains("echo: hi there");
        assertThat(variable(instance, "structuredContent")).isNull();
        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Review answer");

        List<McpTestServer.Recorded> requests = SECURED.requests();
        assertThat(requests).isNotEmpty();
        assertThat(requests)
                .allSatisfy(
                        request -> assertThat(request.header("Authorization")).isEqualTo("Bearer " + TOKEN));
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void callsAToolWithJsonStringArgumentsAndReturnsStructuredContent() {
        ProcessInstance instance = run("connection", "tools", "tool", "add", "arguments", "{\"a\": 1, \"b\": 2.5}");

        assertThat(variable(instance, "text")).isEqualTo("sum is 3.5");
        assertThat((String) variable(instance, "structuredContent")).isEqualTo("{\"sum\":3.5}");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-tool-error.bpmn")
    void aToolErrorBecomesABpmnErrorWithTheErrorVariables() {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("mcp-tool-error", Map.of("toolName", "fail"));

        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Handle tool error");
        assertThat(variable(instance, "errorCode")).isEqualTo("MCP_TOOL_ERROR");
        assertThat((String) variable(instance, "errorMessage")).contains("deliberate failure");
        assertThat(variable(instance, "mcpTool")).isEqualTo("fail");
        assertThat(variable(instance, "mcpErrorText")).isEqualTo("deliberate failure");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aToolErrorWithOnToolErrorIncidentFailsTheTask() {
        assertThatThrownBy(() -> run("connection", "tools", "tool", "fail", "onToolError", "incident"))
                .hasStackTraceContaining("McpToolErrorException")
                .hasStackTraceContaining("deliberate failure");
        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aToolErrorWithOnToolErrorResultReturnsItToTheProcess() {
        ProcessInstance instance = run("connection", "tools", "tool", "fail", "onToolError", "result");

        assertThat(variable(instance, "isError")).isEqualTo(true);
        assertThat(variable(instance, "text")).isEqualTo("deliberate failure");
        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Review answer");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void anUnknownToolIsAProtocolErrorOfTheServer() {
        assertThatThrownBy(() -> run("connection", "tools", "tool", "no-such-tool"))
                .hasStackTraceContaining("McpProtocolException")
                .hasStackTraceContaining("JSON-RPC error");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void listsToolsResourcesAndPrompts() {
        ProcessInstance tools = run("operation", "listTools", "connection", "tools");
        assertThat((String) variable(tools, "names"))
                .isEqualTo("[\"echo\",\"add\",\"fail\",\"leak\",\"slow\",\"fail_long\"]");
        assertThat(variable(tools, "count")).isEqualTo(6);

        ProcessInstance resources = run("operation", "listResources", "connection", "tools");
        assertThat((String) variable(resources, "names")).isEqualTo("[\"mem://docs/readme\",\"mem://docs/big\"]");

        ProcessInstance prompts = run("operation", "listPrompts", "connection", "tools");
        assertThat((String) variable(prompts, "names")).isEqualTo("[\"greeting\"]");
        assertThat(variable(prompts, "count")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void readsAResourceAndRendersAPrompt() {
        ProcessInstance resource = run("operation", "readResource", "connection", "tools", "uri", "mem://docs/readme");
        assertThat(variable(resource, "text")).isEqualTo("Hello MCP");
        assertThat(variable(resource, "mimeType")).isEqualTo("text/plain");

        ProcessInstance prompt = run(
                "operation",
                "getPrompt",
                "connection",
                "tools",
                "prompt",
                "greeting",
                "arguments",
                Map.of("name", "Ada"));
        assertThat(variable(prompt, "text")).isEqualTo("Hello, Ada!");
        assertThat(variable(prompt, "description")).isEqualTo("A greeting");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void callsAToolOverTheLegacySseTransport() {
        ProcessInstance instance = run("connection", "sse", "tool", "echo", "arguments", Map.of("message", "over sse"));

        assertThat(variable(instance, "text")).isEqualTo("echo: over sse");
        assertThat(LEGACY.requests()).extracting(McpTestServer.Recorded::method).contains("GET", "POST");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aUrlCallWorksOnlyForAllowedUrlsAndCarriesNoCredentials() {
        ProcessInstance instance =
                run("url", OPEN.streamableUrl(), "tool", "echo", "arguments", Map.of("message", "direct"));

        assertThat(variable(instance, "text")).isEqualTo("echo: direct");
        assertThat(OPEN.requests()).isNotEmpty().allSatisfy(request -> {
            assertThat(request.header("Authorization")).isNull();
            assertThat(request.header("X-Tool-Key")).isNull();
        });

        assertThatThrownBy(
                        () -> run("url", SECURED.streamableUrl(), "tool", "echo", "arguments", Map.of("message", "x")))
                .hasStackTraceContaining("is not covered by allowed-urls");
        assertThat(SECURED.requests()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void theUrlInputMaySelectTheSseTransport() {
        ProcessInstance instance = run(
                "url",
                LEGACY.baseUrl() + "/sse",
                "transport",
                "sse",
                "tool",
                "echo",
                "arguments",
                Map.of("message", "x"));

        assertThat(variable(instance, "text")).isEqualTo("echo: x");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void connectionHeadersAndInputHeadersAreSent() {
        run(
                "connection",
                "keyed",
                "tool",
                "echo",
                "arguments",
                Map.of("message", "x"),
                "headers",
                Map.of("X-Trace", "t-1"));

        assertThat(OPEN.requests()).isNotEmpty().allSatisfy(request -> {
            assertThat(request.header("X-Tool-Key")).isEqualTo("key-123");
            assertThat(request.header("X-Tenant")).isEqualTo("acme");
            assertThat(request.header("X-Trace")).isEqualTo("t-1");
        });
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void anInputHeaderCannotOverrideTheConnectionsCredentials() {
        assertThatThrownBy(() -> run("connection", "keyed", "tool", "echo", "headers", Map.of("x-tool-key", "other")))
                .hasStackTraceContaining("is set by the connection");
        assertThatThrownBy(() ->
                        run("connection", "keyed", "tool", "echo", "headers", Map.of("Authorization", "Bearer x")))
                .hasStackTraceContaining("cannot be overridden");
        assertThat(OPEN.requests()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aRejectedTokenFailsTheCallWithoutRevealingIt() {
        assertThatThrownBy(() -> run("connection", "wrong", "tool", "echo", "arguments", Map.of("message", "x")))
                .isInstanceOf(RuntimeException.class)
                .satisfies(e -> {
                    assertThat(stackText(e)).contains("McpException");
                    assertThat(stackText(e)).doesNotContain("wrong-token-value");
                });
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void connectionAndUrlTogetherAreRefused() {
        assertThatThrownBy(() -> run("connection", "tools", "url", OPEN.streamableUrl(), "tool", "echo"))
                .hasStackTraceContaining("exactly one of 'connection'");
        assertThatThrownBy(() -> run("tool", "echo")).hasStackTraceContaining("exactly one of 'connection'");
        assertThatThrownBy(() -> run("connection", "unknown", "tool", "echo"))
                .hasStackTraceContaining("There is no MCP connection 'unknown'");
        assertThatThrownBy(() -> run("connection", "tools", "transport", "sse", "tool", "echo"))
                .hasStackTraceContaining("applies to the 'url' input only");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void anOversizedToolAnswerIsCutAndFlaggedNotRetried() {
        // a tool may have had side effects: failing the job would make the engine run it again
        ProcessInstance instance =
                run("connection", "tools", "tool", "echo", "arguments", Map.of("message", "x".repeat(3000)));

        assertThat((String) variable(instance, "text")).hasSize(2000).startsWith("echo: xxx");
        assertThat(variable(instance, "truncated")).isEqualTo(true);
        assertThat(variable(instance, "content")).isNull();
        assertThat(variable(instance, "structuredContent")).isNull();
        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Review answer");

        ProcessInstance small = run("connection", "tools", "tool", "echo", "arguments", Map.of("message", "short"));
        assertThat(variable(small, "truncated")).isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void anOversizedReadOnlyAnswerFailsTheCall() {
        assertThatThrownBy(() -> run("operation", "readResource", "connection", "tools", "uri", "mem://docs/big"))
                .hasStackTraceContaining("max-result-chars");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-tool-error.bpmn")
    void aToolErrorTextIsRedactedAndCutBeforeItReachesTheBpmnErrorMessage() {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("mcp-tool-error", Map.of("toolName", "leak"));

        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Handle tool error");
        String message = (String) variable(instance, "errorMessage");
        assertThat(message).doesNotContain(McpTestServer.LEAKED_TOKEN).contains("[redacted]");
        assertThat(message).hasSizeLessThan(300);
        assertThat((String) variable(instance, "mcpErrorText"))
                .doesNotContain(McpTestServer.LEAKED_TOKEN)
                .contains("[redacted]");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aToolErrorTextIsRedactedAndCutInTheIncidentMessage() {
        assertThatThrownBy(() -> run("connection", "tools", "tool", "leak", "onToolError", "incident"))
                .satisfies(e -> {
                    assertThat(stackText(e)).contains("McpToolErrorException").contains("[redacted]");
                    assertThat(stackText(e)).doesNotContain(McpTestServer.LEAKED_TOKEN);
                    assertThat(stackText(e)).doesNotContain("x".repeat(300));
                });
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aServerThatIsDownFailsTheTaskWithoutHanging() {
        assertThatThrownBy(() -> run("connection", "dead", "tool", "echo", "arguments", Map.of("message", "x")))
                .hasStackTraceContaining("The MCP call callTool echo to http://127.0.0.1:" + DEAD_PORT + "/mcp failed");
        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aCallThatOutlastsTheRequestTimeoutFailsTheTask() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> run("connection", "impatient", "tool", "slow"))
                .hasStackTraceContaining("The MCP call callTool slow to")
                .hasStackTraceContaining("failed");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2800));
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aRedirectIsNotFollowedAndTheCredentialsDoNotFollowIt() {
        assertThatThrownBy(() -> run("connection", "redirecting", "tool", "echo", "arguments", Map.of("message", "x")))
                .hasStackTraceContaining("failed");
        assertThat(REDIRECTOR.requests.get()).isPositive();
        assertThat(OPEN.requests()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void anSseServerThatNamesAMessageEndpointOnAnotherOriginIsRefused() {
        assertThatThrownBy(() -> run("connection", "rogue", "tool", "echo", "arguments", Map.of("message", "x")))
                .hasStackTraceContaining("failed");
        assertThat(OPEN.requests()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void aQueryOfTheUrlNeverAppearsInAnErrorMessage() {
        assertThatThrownBy(() -> run("connection", "dead-query", "tool", "echo", "arguments", Map.of("message", "x")))
                .satisfies(e -> {
                    assertThat(stackText(e)).contains("failed");
                    assertThat(stackText(e)).doesNotContain("topsecretkey");
                });
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void headersOfAUrlCallObeyThePlainHttpRule() {
        // 127.0.0.1 is loopback, so the rule lets it pass; the rule itself is tested in McpConnectionTest
        ProcessInstance instance = run(
                "url",
                OPEN.streamableUrl(),
                "tool",
                "echo",
                "arguments",
                Map.of("message", "x"),
                "headers",
                Map.of("X-Trace", "1"));
        assertThat(variable(instance, "text")).isEqualTo("echo: x");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-generic.bpmn")
    void missingRequiredInputsAreNamed() {
        assertThatThrownBy(() -> run("connection", "tools")).hasStackTraceContaining("needs the input tool");
        assertThatThrownBy(() -> run("operation", "readResource", "connection", "tools"))
                .hasStackTraceContaining("needs the input uri");
        assertThatThrownBy(() -> run("operation", "getPrompt", "connection", "tools"))
                .hasStackTraceContaining("needs the input prompt");
        assertThatThrownBy(() -> run("operation", "nonsense", "connection", "tools"))
                .hasStackTraceContaining("Unknown MCP operation 'nonsense'");
        assertThatThrownBy(() -> run("connection", "tools", "tool", "echo", "arguments", "[1,2]"))
                .hasStackTraceContaining("must be a map / JSON object");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-delegate.bpmn")
    void theDelegateWritesTheResultAndTheOtherOutputsIntoVariables() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "mcp-delegate", Map.of("arguments", Map.of("message", "via delegate")));

        assertThat(variable(instance, "answer")).isEqualTo("echo: via delegate");
        assertThat(variable(instance, "answerIsError")).isEqualTo(false);
        assertThat((String) variable(instance, "answerContent")).contains("echo: via delegate");
    }

    @Test
    @Deployment(resources = "bpmn/mcp-delegate-list.bpmn")
    void theDelegateReturnsTheListingForListOperations() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("mcp-delegate-list");

        assertThat((String) variable(instance, "catalog")).contains("\"name\":\"echo\"");
        assertThat((String) variable(instance, "catalogNames"))
                .isEqualTo("[\"echo\",\"add\",\"fail\",\"leak\",\"slow\",\"fail_long\"]");
        assertThat(variable(instance, "catalogCount")).isEqualTo(6);
    }

    static int closedPort() {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("no free port", e);
        }
    }

    /** Answers every request with a redirect to another server, which must never be called. */
    static final class Redirector implements AutoCloseable {
        final java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        private final com.sun.net.httpserver.HttpServer server;

        Redirector(String target) {
            try {
                server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("cannot start the redirecting server", e);
            }
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("Location", target);
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp";
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    /** A legacy SSE server that announces a message endpoint on another origin. */
    static final class RogueSse implements AutoCloseable {
        private final com.sun.net.httpserver.HttpServer server;

        RogueSse(String foreignEndpoint) {
            try {
                server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("cannot start the rogue SSE server", e);
            }
            server.createContext("/sse", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody()
                        .write(("event: endpoint\ndata: " + foreignEndpoint + "\n\n")
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                // the stream stays open until the server stops, like a real event stream
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/sse";
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    static String stackText(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t.getClass().getName())
                    .append(": ")
                    .append(t.getMessage())
                    .append('\n');
        }
        return text.toString();
    }
}
