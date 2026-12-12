/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit of the outbound side inside a real engine (H2, Spin JSON) against a real MCP server: the
 * default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The delegate's
 * answer and the tool error text up to the limit are string variables, one character more is a JSON object value; a
 * limit outside 1 to 4000 stops the engine at startup; a tool call whose answer might not fit is refused before the
 * call when the engine cannot store a JSON object value.
 */
class StringVariableLimitEngineTest {

    static final McpTestServer SERVER = McpTestServer.streamable(null);

    static final ProcessEngine DEFAULT_LIMIT = engine("mcp-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("mcp-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("mcp-limit-nospin", null, false);

    private static McpPlugin plugin(Integer limit) {
        McpConnection tools = new McpConnection();
        tools.setUrl(SERVER.streamableUrl());
        McpPlugin plugin = new McpPlugin();
        plugin.addConnection("tools", tools);
        plugin.setMaxResultChars(10_000);
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, McpPlugin plugin, boolean spin) {
        List<org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin> plugins = new java.util.ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        return TestEngines.build(name, plugins);
    }

    private static ProcessEngine engine(String name, Integer limit, boolean spin) {
        ProcessEngine engine = build(name, plugin(limit), spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/mcp-delegate.bpmn")
                .addClasspathResource("bpmn/mcp-tool-error-long.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        NO_SPIN.close();
        SERVER.close();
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
        "default, 100, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void anAnswerUpToTheLimitIsAStringAndALongerOneAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        String expected = "echo: " + "m".repeat(length - "echo: ".length());

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "mcp-delegate", Map.of("arguments", Map.of("message", "m".repeat(length - 6))));

        assertStoredAs(engine.getRuntimeService().getVariableTyped(instance.getId(), "answer"), string, expected);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("answer")
                        .singleResult()
                        .getValue())
                .isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} limit: error text of {1} characters stored as a string: {2}")
    @CsvSource({"default, 2000, true", "default, 2001, false", "raised, 4000, true", "raised, 4001, false"})
    void aToolErrorTextUpToTheLimitIsAStringAndALongerOneAJsonObjectValue(
            String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("mcp-tool-error-long", Map.of("arguments", Map.of("length", length)));

        // the BPMN error was raised: the boundary event took the process to its handler
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Handle tool error");
        assertStoredAs(
                engine.getRuntimeService().getVariableTyped(instance.getId(), "mcpErrorText"),
                string,
                "e".repeat(length));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        McpPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("mcp-limit-invalid-" + Math.abs(limit), plugin, true))
                .hasStackTraceContaining(McpException.class.getName())
                .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasStackTraceContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        McpPlugin plugin = plugin(limit);
        ProcessEngine engine = build("mcp-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getService().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void aToolErrorTextThatCannotBeStoredIsReportedAsAnIncidentNotAsADatabaseError() {
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey("mcp-tool-error-long", Map.of("arguments", Map.of("length", 2001))))
                .hasStackTraceContaining("not raised as the BPMN error MCP_TOOL_ERROR")
                .hasStackTraceContaining("the engine has no serializer for the data format application/json")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
    }

    @Test
    void aToolCallThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        SERVER.reset();

        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey("mcp-delegate", Map.of("arguments", Map.of("message", "hi"))))
                .hasStackTraceContaining("Refused the MCP operation 'callTool' before the call")
                .hasStackTraceContaining("max-result-chars")
                .hasStackTraceContaining("the string-variable-limit is only 2000")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(SERVER.requests()).as("the server was not called").isEmpty();
    }

    @Test
    void theRefusalNamesTheRemedy() {
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey("mcp-delegate", Map.of("arguments", Map.of("message", "hi"))))
                .hasStackTraceContaining("or lower max-result-chars to at most 2000");
    }
}
