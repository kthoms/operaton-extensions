/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "the function runs first, the storing of its result after it": an invocation whose result can be
 * longer than the {@code string-variable-limit} needs the Spin JSON serializer to store it, and a failure after the
 * function ran would make every job retry invoke it again. On an engine without Spin such an invocation is refused
 * before the call. A synchronous response is at most 6 MB, so every synchronous invocation is refused. An
 * asynchronous (Event) one has no response text but the request id and the executed version header: it always runs, and
 * a text of the confirmed answer that cannot be stored leaves its variable unset (ERR-9).
 */
class LambdaDelegateWithoutSpinTest {

    static ProcessEngine engine;
    static ProcessEngine tinyLimitEngine;

    @BeforeAll
    static void startEngines() {
        RecordingLambdaStub.ensureStarted();
        engine = engine("lambda-no-spin", LambdaRegistry.DEFAULT_STRING_VARIABLE_LIMIT);
        tinyLimitEngine = engine("lambda-no-spin-tiny", 10);
    }

    private static ProcessEngine engine(String name, int limit) {
        AwsLambdaConnectorPlugin plugin = new AwsLambdaConnectorPlugin();
        plugin.setConnections(Map.of("stub", TestConnections.stub()));
        plugin.setDefaultConnection("stub");
        plugin.setStringVariableLimit(limit);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        ProcessEngine built = configuration.buildProcessEngine();
        built.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/lambda-delegate.bpmn")
                .deploy();
        return built;
    }

    @AfterAll
    static void stop() {
        engine.close();
        tinyLimitEngine.close();
    }

    @BeforeEach
    void reset() {
        RecordingLambdaStub.REQUESTS.clear();
    }

    private static Map<String, Object> variables(String invocationType) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("connection", null);
        variables.put("functionName", "fn");
        variables.put("qualifier", null);
        variables.put("invocationType", invocationType);
        variables.put("onFunctionError", null);
        variables.put("withLog", false);
        variables.put("sendExecutionContext", false);
        variables.put("clientContext", null);
        variables.put("request", "{}");
        return variables;
    }

    private static void run(ProcessEngine target, String invocationType) {
        target.getRuntimeService().startProcessInstanceByKey("lambda-delegate", variables(invocationType));
    }

    @Test
    void aSynchronousInvocationIsRefusedBeforeTheCallBecauseItsResponseCanBeLongerThanTheLimit() {
        assertThatThrownBy(() -> run(engine, "RequestResponse"))
                .hasStackTraceContaining("Refused the Lambda operation 'invoke fn' before the call")
                .hasStackTraceContaining("a synchronous response is at most 6 MB")
                .hasStackTraceContaining("string-variable-limit of 2000")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(RecordingLambdaStub.REQUESTS)
                .as("the function was not invoked")
                .isEmpty();
    }

    @Test
    void theRefusedInvocationLeavesNoProcessInstance() {
        long before = engine.getRuntimeService().createProcessInstanceQuery().count();

        assertThatThrownBy(() -> run(engine, "RequestResponse"))
                .hasStackTraceContaining("Refused the Lambda operation");

        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(before);
    }

    @Test
    void anAsynchronousInvocationRunsWithTheDefaultLimit() {
        run(engine, "Event");

        assertThat(RecordingLambdaStub.REQUESTS).hasSize(1);
        assertThat(RecordingLambdaStub.REQUESTS.get(0)).containsEntry("x-amz-invocation-type", "Event");
    }

    private static Map<String, Object> resultVariables(ProcessEngine target, ProcessInstance instance) {
        Map<String, Object> found = new HashMap<>();
        target.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list()
                .forEach(v -> found.put(v.getName(), v.getValue()));
        return found;
    }

    /** ERR-9: the Event invocation is confirmed (202); a body longer than the limit cannot be stored, so it stays unset. */
    @Test
    void anAsynchronousAnswerWithABodyLongerThanTheLimitLeavesPayloadUnsetAndSetsTheOtherResults() {
        ProcessEngine limited = engine("lambda-no-spin-body", 1024);
        RecordingLambdaStub.eventBody = "x".repeat(1025);
        RecordingLambdaStub.eventExecutedVersion = "7";
        try {
            ProcessInstance instance =
                    limited.getRuntimeService().startProcessInstanceByKey("lambda-delegate", variables("Event"));

            assertThat(RecordingLambdaStub.REQUESTS).as("exactly one request").hasSize(1);
            Map<String, Object> found = resultVariables(limited, instance);
            assertThat(found).doesNotContainKey("fnPayload");
            assertThat(found)
                    .containsEntry("fnFunctionName", "fn")
                    .containsEntry("fnInvocationType", "Event")
                    .containsEntry("fnStatusCode", 202)
                    .containsEntry("fnExecutedVersion", "7")
                    .containsEntry("fnPayloadLength", 1025);
        } finally {
            RecordingLambdaStub.eventBody = "";
            RecordingLambdaStub.eventExecutedVersion = null;
            limited.close();
        }
    }

    /** ERR-9: an executed version header longer than the limit stays unset, the others are set. */
    @Test
    void anAsynchronousAnswerWithAHeaderLongerThanTheLimitLeavesThatVariableUnset() {
        ProcessEngine limited = engine("lambda-no-spin-header", 1024);
        RecordingLambdaStub.eventExecutedVersion = "9".repeat(1100);
        try {
            ProcessInstance instance =
                    limited.getRuntimeService().startProcessInstanceByKey("lambda-delegate", variables("Event"));

            assertThat(RecordingLambdaStub.REQUESTS).as("exactly one request").hasSize(1);
            Map<String, Object> found = resultVariables(limited, instance);
            assertThat(found).doesNotContainKey("fnExecutedVersion");
            assertThat(found).containsEntry("fnFunctionName", "fn").containsEntry("fnStatusCode", 202);
        } finally {
            RecordingLambdaStub.eventExecutedVersion = null;
            limited.close();
        }
    }

    /** CFG-9: the echoes functionName and invocationType are stored unconverted, whatever the limit. */
    @Test
    void anAsynchronousInvocationRunsWithATinyLimitAndStoresTheEchoesUnconverted() {
        RecordingLambdaStub.eventExecutedVersion = "1234567890123";
        try {
            ProcessInstance instance = tinyLimitEngine
                    .getRuntimeService()
                    .startProcessInstanceByKey("lambda-delegate", variables("Event"));

            assertThat(RecordingLambdaStub.REQUESTS).hasSize(1);
            Map<String, Object> found = resultVariables(tinyLimitEngine, instance);
            assertThat(found)
                    .containsEntry("fnFunctionName", "fn")
                    .containsEntry("fnInvocationType", "Event")
                    .doesNotContainKey("fnExecutedVersion");
        } finally {
            RecordingLambdaStub.eventExecutedVersion = null;
        }
    }
}
