/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mcp.McpPlugin;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

/**
 * The string-variable-limit of the inbound server inside a real engine (H2, Spin JSON) behind a real Tomcat, called by
 * the official MCP SDK client: a tool argument up to the limit becomes a string variable of the started process, one
 * character more a JSON object value that reads back as the same text (the call is never refused for its length); a
 * limit outside 1 to 4000 stops the application from starting; an engine without a JSON serializer answers a long
 * argument with an explanation.
 */
class McpStringVariableLimitTest {

    private static final String PREFIX = "operaton.extensions.connector.mcp.";
    private static final String TOKEN = "agent-secret";

    @Configuration
    static class EngineConfig {

        static volatile boolean spin = true;

        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
            c.setJdbcUrl("jdbc:h2:mem:mcp-limit-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
            c.setJobExecutorActivate(false);
            c.setHistory("full");
            List<ProcessEnginePlugin> plugins = new ArrayList<>();
            if (spin) {
                plugins.add(new SpinProcessEnginePlugin());
            }
            c.setProcessEnginePlugins(plugins);
            ProcessEngine engine = c.buildProcessEngine();
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("tool-approval.bpmn")
                    .deploy();
            return engine;
        }

        @Bean
        TomcatServletWebServerFactory tomcat() {
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
            factory.setAddress(java.net.InetAddress.getLoopbackAddress());
            return factory;
        }
    }

    private AnnotationConfigServletWebServerApplicationContext context;
    private final List<McpSyncClient> clients = new ArrayList<>();

    @AfterEach
    void stop() {
        clients.forEach(McpSyncClient::close);
        if (context != null) {
            context.close();
        }
        EngineConfig.spin = true;
    }

    private static Map<String, Object> properties(Integer serverLimit) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put(PREFIX + "server.enabled", "true");
        p.put(PREFIX + "server.name", "Test server");
        p.put(PREFIX + "server.bearer-tokens", TOKEN);
        p.put(PREFIX + "server.blocking-timeout", "PT0S");
        p.put(PREFIX + "server.tools.approve_expense.process-definition-key", "tool-approval");
        p.put(PREFIX + "server.tools.approve_expense.description", "Asks a manager to approve an expense");
        p.put(PREFIX + "server.tools.approve_expense.inputs.item.description", "What is bought");
        p.put(PREFIX + "server.tools.approve_expense.inputs.item.required", "true");
        p.put(PREFIX + "server.tools.approve_expense.inputs.details.type", "object");
        p.put(PREFIX + "server.tools.approve_expense.inputs.details.description", "Further details");
        if (serverLimit != null) {
            p.put(PREFIX + "server.string-variable-limit", String.valueOf(serverLimit));
        }
        return p;
    }

    private AnnotationConfigServletWebServerApplicationContext start(Map<String, Object> properties) {
        context = new AnnotationConfigServletWebServerApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
        context.register(EngineConfig.class, McpConnectorAutoConfiguration.class, McpServerAutoConfiguration.class);
        context.refresh();
        return context;
    }

    private McpSyncClient client() {
        HttpClientStreamableHttpTransport.Builder builder = HttpClientStreamableHttpTransport.builder(
                        "http://127.0.0.1:" + context.getWebServer().getPort())
                .endpoint("/mcp")
                .addHttpRequestCustomizer(
                        (request, method, endpoint, body, ctx) -> request.header("Authorization", "Bearer " + TOKEN));
        McpSyncClient client = McpClient.sync(builder.build())
                .requestTimeout(Duration.ofSeconds(20))
                .initializationTimeout(Duration.ofSeconds(20))
                .build();
        client.initialize();
        clients.add(client);
        return client;
    }

    private McpSchema.CallToolResult approve(Map<String, Object> arguments) {
        return client().callTool(McpSchema.CallToolRequest.builder("approve_expense")
                .arguments(arguments)
                .build());
    }

    private TypedValue variable(String name) {
        ProcessEngine engine = context.getBean(ProcessEngine.class);
        ProcessInstance instance =
                engine.getRuntimeService().createProcessInstanceQuery().singleResult();
        return engine.getRuntimeService().getVariableTyped(instance.getId(), name);
    }

    private static void assertStoredAs(TypedValue stored, boolean string, String expected) {
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void anArgumentUpToTheLimitIsAStringAndALongerOneAJsonObjectValue(String name, int length, boolean string) {
        start(properties("raised".equals(name) ? 4000 : null));
        String item = "i".repeat(length);

        McpSchema.CallToolResult result = approve(Map.of("item", item));

        assertThat(result.isError()).isNotEqualTo(true);
        assertStoredAs(variable("item"), string, item);
    }

    @Test
    void anObjectArgumentIsStoredAsItsJsonTextAndConvertedWhenLonger() {
        start(properties(null));
        Map<String, Object> details = Map.of("note", "n".repeat(2500));

        McpSchema.CallToolResult result = approve(Map.of("item", "chair", "details", details));

        assertThat(result.isError()).isNotEqualTo(true);
        assertStoredAs(variable("details"), false, "{\"note\":\"" + "n".repeat(2500) + "\"}");
    }

    @Test
    void anEngineWithoutAJsonSerializerAnswersALongArgumentWithAnExplanation() {
        EngineConfig.spin = false;
        start(properties(null));

        McpSchema.CallToolResult result = approve(Map.of("item", "i".repeat(2001)));

        assertThat(result.isError()).isTrue();
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        assertThat(text)
                .contains("the engine has no serializer for the data format application/json")
                .contains("operaton-spin-dataformat-json-jackson")
                .contains("more than 2000, the string-variable-limit");
        assertThat(context.getBean(ProcessEngine.class)
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .as("no process was started")
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "4001"})
    void aServerLimitOutsideOneTo4000StopsTheApplicationFromStarting(String limit) {
        Map<String, Object> properties = properties(null);
        properties.put(PREFIX + "server.string-variable-limit", limit);

        assertThatThrownBy(() -> start(properties))
                .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "4001"})
    void aPluginLimitOutsideOneTo4000StopsTheEngineFromStarting(String limit) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        McpPlugin plugin = new McpPlugin();
        plugin.setStringVariableLimit(Integer.parseInt(limit));
        configuration.setJdbcUrl("jdbc:h2:mem:mcp-limit-plugin-" + limit + ";DB_CLOSE_DELAY=1000");
        configuration.setProcessEnginePlugins(List.of(plugin));

        assertThatThrownBy(configuration::buildProcessEngine)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void theStarterMapsThePluginLimitWithDefault2000() {
        start(properties(null));
        assertThat(context.getBean(McpPlugin.class).getStringVariableLimit()).isEqualTo(2000);
        context.close();

        Map<String, Object> raised = properties(null);
        raised.put(PREFIX + "string-variable-limit", "4000");
        start(raised);
        assertThat(context.getBean(McpPlugin.class).getStringVariableLimit()).isEqualTo(4000);
    }
}
