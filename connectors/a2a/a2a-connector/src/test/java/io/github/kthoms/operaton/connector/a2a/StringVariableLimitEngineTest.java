/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.a2a.internal.Json;
import io.github.kthoms.operaton.connector.a2a.server.A2aHttpResponse;
import io.github.kthoms.operaton.connector.a2a.server.A2aServer;
import io.github.kthoms.operaton.connector.a2a.server.A2aServerConfig;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) at every site that writes agent text into a process:
 * the delegate (outbound) and the inbound server. The default 2000 is the width of ACT_RU_VARIABLE.TEXT_ on Oracle, a
 * raised 4000 the width on the other databases. Text up to the limit is a string variable, one character more a JSON
 * object value; a limit outside 1 to 4000 stops the engine (plugin) or the server; an operation that changes the
 * agent's task is refused before the call when the engine has no JSON serializer and the answer might not fit, a read
 * never is; a message is never refused for its length.
 */
class StringVariableLimitEngineTest {

    static final FakeAgent AGENT = new FakeAgent();

    static ProcessEngine defaultLimit;
    static ProcessEngine raisedLimit;
    static ProcessEngine noSpin;
    static ProcessEngine noSpinSmallAnswers;
    static ProcessEngine noSpinTinyLimit;

    @BeforeAll
    static void engines() {
        defaultLimit = engine("a2a-limit-default", plugin(null, null), true);
        raisedLimit = engine("a2a-limit-raised", plugin(4000, null), true);
        noSpin = engine("a2a-limit-nospin", plugin(null, null), false);
        // max-result-chars at the limit: the answer always fits, so the engine needs no JSON serializer
        noSpinSmallAnswers = engine("a2a-limit-nospin-small", plugin(null, 2000), false);
        noSpinTinyLimit = engine("a2a-limit-nospin-tiny", plugin(100, null), false);
    }

    @AfterAll
    static void stop() {
        defaultLimit.close();
        raisedLimit.close();
        noSpin.close();
        noSpinSmallAnswers.close();
        noSpinTinyLimit.close();
        AGENT.close();
    }

    @BeforeEach
    void reset() {
        AGENT.reset();
        for (ProcessEngine engine : List.of(defaultLimit, raisedLimit, noSpin, noSpinSmallAnswers, noSpinTinyLimit)) {
            A2aPlugin.serviceOf((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                            engine.getProcessEngineConfiguration())
                    .clearCache();
        }
    }

    static A2aPlugin plugin(Integer limit, Integer maxResultChars) {
        A2aConnection research = new A2aConnection();
        research.setUrl(AGENT.baseUrl());
        research.setBearerToken("s3cr3t-token");
        A2aPlugin plugin = new A2aPlugin();
        plugin.addConnection("research", research);
        plugin.setCardCacheTtl(Duration.ZERO);
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        if (maxResultChars != null) {
            plugin.setMaxResultChars(maxResultChars);
        }
        return plugin;
    }

    static ProcessEngine engine(String name, A2aPlugin plugin, boolean spin) {
        List<ProcessEnginePlugin> more = spin ? List.of(new SpinProcessEnginePlugin()) : List.of();
        ProcessEngine engine = TestEngines.build(name, plugin, more);
        for (String resource : List.of(
                "a2a-delegate",
                "a2a-error",
                "a2a-limit-get",
                "a2a-limit-error",
                "skill-approval",
                "skill-auto",
                "skill-input")) {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/" + resource + ".bpmn")
                    .deploy();
        }
        return engine;
    }

    private static ProcessInstance ask(ProcessEngine engine) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey("a2a-delegate", Variables.putValue("question", "Find papers"));
    }

    private static void assertStored(TypedValue stored, String expected, boolean string) {
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- outbound: the delegate

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void theDelegateStoresTheAnswerAsAStringUpToTheLimit(String which, int length, boolean string) {
        ProcessEngine engine = "default".equals(which) ? defaultLimit : raisedLimit;
        String text = "a".repeat(length);
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "COMPLETED", null, text) + "}");

        ProcessInstance instance = ask(engine);

        assertStored(engine.getRuntimeService().getVariableTyped(instance.getId(), "answer"), text, string);
        TypedValue task = engine.getRuntimeService().getVariableTyped(instance.getId(), "answerTask");
        assertThat((String) task.getValue()).contains(text);
        assertThat(task)
                .as("the task JSON is longer than its text")
                .isInstanceOf(length >= 1900 ? ObjectValue.class : StringValue.class);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("answer")
                        .singleResult()
                        .getValue())
                .isEqualTo(text);
    }

    @Test
    void aSendIsRefusedBeforeTheCallWhenTheAnswerMayNotFitAndTheEngineHasNoSerializer() {
        assertThatThrownBy(() -> ask(noSpin))
                .hasStackTraceContaining("Refused the A2A operation 'send' before the call")
                .hasStackTraceContaining("max-result-chars")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(AGENT.calls()).isEmpty();
        assertThat(AGENT.cardRequests()).isEmpty();
    }

    @Test
    void aSendRunsWithoutSpinWhenMaxResultCharsIsAtMostTheLimit() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "COMPLETED", null, "short") + "}");

        ProcessInstance instance = ask(noSpinSmallAnswers);

        TypedValue stored = noSpinSmallAnswers.getRuntimeService().getVariableTyped(instance.getId(), "answer");
        assertThat(stored).isInstanceOf(StringValue.class);
        assertThat(AGENT.calls()).hasSize(1);
    }

    @Test
    void aReadIsNeverRefusedAndOnlyItsStoringFailsLoudly() {
        AGENT.result("GetTask", FakeAgent.task("t-1", "COMPLETED", null, "a".repeat(150)));

        assertThatThrownBy(() -> noSpinTinyLimit.getRuntimeService().startProcessInstanceByKey("a2a-limit-get"))
                .hasStackTraceContaining("Cannot store a text of 150 characters")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the A2A operation"));
        assertThat(AGENT.calls()).extracting(FakeAgent.Recorded::method).containsExactly("GetTask");
    }

    @Test
    void theErrorVariablesOfABpmnErrorUseTheSameChokepoint() {
        String status = "s".repeat(2500);
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "FAILED", status, null) + "}");

        ProcessInstance instance = defaultLimit.getRuntimeService().startProcessInstanceByKey("a2a-limit-error");

        assertThat(defaultLimit.getRuntimeService().getVariable(instance.getId(), "errorCode"))
                .isEqualTo("A2A_FAILED");
        assertStored(
                defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "a2aStatusMessage"), status, false);
    }

    @Test
    void aLongStatusMessageStillRaisesTheAgentOutcomeWhenTheErrorVariablesCannotBeStored() {
        // the connector (not the delegate) has no store-or-refuse step: it is where the error variables can fail
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "FAILED", "s".repeat(150), null) + "}");

        assertThatThrownBy(() -> noSpinTinyLimit
                        .getRuntimeService()
                        .startProcessInstanceByKey("a2a-error", Map.of("mode", "bpmnError")))
                .hasStackTraceContaining("not raised as the BPMN error A2A_FAILED")
                .hasStackTraceContaining("Cannot store a text of 150 characters");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aPluginLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        assertThatThrownBy(() -> TestEngines.build("a2a-limit-invalid-" + Math.abs(limit), plugin(limit, null)))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void thePluginBoundsAreAccepted(int limit) {
        A2aPlugin plugin = plugin(limit, null);
        ProcessEngine engine = TestEngines.build("a2a-limit-bound-" + limit, plugin);
        try {
            assertThat(plugin.getService().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    // ---------------------------------------------------------------- inbound: the server

    private static A2aServer server(ProcessEngine engine, Integer limit) {
        A2aServerConfig config = new A2aServerConfig();
        config.setName("Operaton agent");
        config.setDescription("Process agent");
        config.setAllowAnonymous(true);
        config.setBlockingTimeout(Duration.ofSeconds(5));
        config.setPollInterval(Duration.ofMillis(20));
        config.getSkills().put("approval", A2aServerEngineTest.skill("skill-approval", "approved"));
        if (limit != null) {
            config.setStringVariableLimit(limit);
        }
        return new A2aServer(engine, config);
    }

    private static JsonNode send(A2aServer server, String messageId, String text, String contextId) {
        String context = contextId == null ? "" : ",\"contextId\":\"" + contextId + "\"";
        A2aHttpResponse response = server.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"SendMessage\",\"params\":{\"message\":{\"messageId\":\""
                        + messageId + "\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\"" + text + "\"}]" + context
                        + ",\"metadata\":{\"skillId\":\"approval\"}},\"configuration\":{\"returnImmediately\":true}}}",
                Map.of("A2A-Version", List.of("1.0")));
        assertThat(response.status()).isEqualTo(200);
        return Json.parse(response.body(), "response");
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void theServerStoresTheMessageTextAsAStringUpToTheLimit(String which, int length, boolean string) {
        A2aServer server = server(defaultLimit, "default".equals(which) ? null : 4000);
        String text = "t".repeat(length);

        JsonNode response = send(server, "m-" + which + "-" + length, text, null);

        String id = response.at("/result/task/id").asText();
        assertThat(response.has("error")).isFalse();
        assertStored(defaultLimit.getRuntimeService().getVariableTyped(id, A2aServer.VAR_TEXT), text, string);
        TypedValue message = defaultLimit.getRuntimeService().getVariableTyped(id, A2aServer.VAR_MESSAGE);
        assertThat((String) message.getValue()).contains(text);
        defaultLimit.getRuntimeService().deleteProcessInstance(id, "test done");
    }

    @Test
    void aLongContextIdSuppliedByTheCallerIsConvertedToo() {
        A2aServer server = server(defaultLimit, null);
        String contextId = "c".repeat(2500);

        JsonNode response = send(server, "m-context", "hello", contextId);

        String id = response.at("/result/task/id").asText();
        assertStored(defaultLimit.getRuntimeService().getVariableTyped(id, A2aServer.VAR_CONTEXT_ID), contextId, false);
        defaultLimit.getRuntimeService().deleteProcessInstance(id, "test done");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aServerLimitOutsideOneTo4000StopsTheServerFromStarting(int limit) {
        assertThatThrownBy(() -> server(defaultLimit, limit))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining(
                        "A2A server: server.string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void aMessageThatNeedsAJsonObjectValueIsAnInternalErrorAndStartsNothingWhenTheEngineHasNoSerializer() {
        A2aServer server = server(noSpin, null);

        JsonNode response = send(server, "m-nospin", "t".repeat(2001), null);

        assertThat(response.at("/error/code").asInt()).isEqualTo(-32603);
        assertThat(noSpin.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aMessageWhoseVariablesAllFitRunsWithoutSpin() {
        A2aServer server = server(noSpin, null);

        JsonNode response = send(server, "m-short", "t".repeat(1500), null);

        String id = response.at("/result/task/id").asText();
        TypedValue stored = noSpin.getRuntimeService().getVariableTyped(id, A2aServer.VAR_TEXT);
        assertThat(stored).isInstanceOf(StringValue.class);
        noSpin.getRuntimeService().deleteProcessInstance(id, "test done");
    }

    private static String stackText(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
