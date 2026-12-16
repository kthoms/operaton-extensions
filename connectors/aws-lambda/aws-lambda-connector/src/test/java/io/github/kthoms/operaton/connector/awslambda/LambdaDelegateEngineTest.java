/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** The delegate runs from BPMN against LocalStack. */
class LambdaDelegateEngineTest extends AbstractLambdaEngineTest {

    @Test
    void writesTheResponseAsPrefixedVariables() {
        ProcessInstance instance = start("lambda-delegate", variables(Map.of("mode", "echo", "name", "Ada")));

        assertThat(endEvent(instance)).isEqualTo("completed");
        assertThat(compact(historic(instance, "fnPayload"))).contains("\"name\":\"Ada\"");
        assertThat(historic(instance, "fnStatusCode")).isEqualTo(200);
        assertThat(historic(instance, "fnPayloadOverflow")).isNull();
        assertThat(historic(instance, "fnPayloadFile")).isNull();
    }

    @Test
    void aResponseTooLongForAStringVariableIsStoredWholeAsAJsonObjectValue() {
        ProcessInstance instance = start("lambda-delegate", variables(Map.of("mode", "big")));

        String payload = (String) historic(instance, "fnPayload");
        assertThat(payload).contains("\"data\"").contains("x".repeat(5000));
        assertThat(typed(instance, "fnPayload")).isInstanceOf(ObjectValue.class);
        assertThat(historic(instance, "fnPayloadOverflow")).isNull();
        assertThat(historic(instance, "fnPayloadFile")).isNull();
    }

    @Test
    void aResponseOfExactlyTheLimitIsAStringAndOneMoreIsAJsonObjectValue() {
        int limit = 2000;
        try {
            RecordingLambdaStub.body = "a".repeat(limit);
            ProcessInstance atLimit = start("lambda-delegate", variables(Map.of(), "connection", "stub"));
            RecordingLambdaStub.body = "a".repeat(limit + 1);
            ProcessInstance overLimit = start("lambda-delegate", variables(Map.of(), "connection", "stub"));

            assertThat(typed(atLimit, "fnPayload")).isNotInstanceOf(ObjectValue.class);
            assertThat(typed(atLimit, "fnPayload").getType()).isEqualTo(ValueType.STRING);
            assertThat(historic(atLimit, "fnPayload")).isEqualTo("a".repeat(limit));
            assertThat(typed(overLimit, "fnPayload")).isInstanceOf(ObjectValue.class);
            assertThat(historic(overLimit, "fnPayload")).isEqualTo("a".repeat(limit + 1));
        } finally {
            RecordingLambdaStub.body = "{}";
        }
    }

    @Test
    void functionErrorIsABpmnError() {
        ProcessInstance instance =
                start("lambda-delegate", variables(Map.of("mode", "reject"), "onFunctionError", "bpmnError"));

        assertThat(endEvent(instance)).isEqualTo("rejected");
        assertThat((String) historic(instance, "failureMessage")).contains("order 4711 rejected");
    }

    @Test
    void anUnhandledFunctionErrorFailsTheTaskByDefault() {
        assertThatThrownBy(() -> start("lambda-delegate", variables(Map.of("mode", "reject"))))
                .hasStackTraceContaining("LambdaConnectorException")
                .hasStackTraceContaining("failed (Unhandled): order 4711 rejected");
    }

    @Test
    void sendExecutionContextPassesTheIdsAsTheClientContext() throws Exception {
        RecordingLambdaStub.REQUESTS.clear();
        ProcessInstance instance =
                start("lambda-delegate", variables(Map.of(), "connection", "stub", "sendExecutionContext", true));

        assertThat(RecordingLambdaStub.REQUESTS).hasSize(1);
        String context = new String(
                java.util.Base64.getDecoder()
                        .decode(RecordingLambdaStub.REQUESTS.get(0).get("x-amz-client-context")),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(context)
                .matches("\\{\"custom\":\\{\"operatonProcessInstanceId\":\"" + instance.getId()
                        + "\",\"operatonExecutionId\":\"\\d+\",\"operatonActivityId\":\"invoke\"\\}\\}");
    }

    @Test
    void sendExecutionContextExcludesAClientContextAndEventInvocations() {
        RecordingLambdaStub.REQUESTS.clear();
        assertThatThrownBy(() -> start(
                        "lambda-delegate",
                        variables(
                                Map.of(),
                                "connection",
                                "stub",
                                "sendExecutionContext",
                                true,
                                "clientContext",
                                "{\"a\":1}")))
                .hasStackTraceContaining("'sendExecutionContext' and 'clientContext' are mutually exclusive");
        assertThatThrownBy(() -> start(
                        "lambda-delegate",
                        variables(
                                Map.of(),
                                "connection",
                                "stub",
                                "sendExecutionContext",
                                true,
                                "invocationType",
                                "Event")))
                .hasStackTraceContaining("clientContext is only available for RequestResponse");
        assertThat(RecordingLambdaStub.REQUESTS).isEmpty();
    }

    @Test
    void aMistypedSendExecutionContextFailsInsteadOfSilentlyDisablingIt() {
        RecordingLambdaStub.REQUESTS.clear();
        assertThatThrownBy(() -> start(
                        "lambda-delegate", variables(Map.of(), "connection", "stub", "sendExecutionContext", "ture")))
                .hasStackTraceContaining("parameter 'sendExecutionContext' must be a boolean, was 'ture'");
        assertThat(RecordingLambdaStub.REQUESTS).isEmpty();

        // the text forms of the two valid values still work
        start("lambda-delegate", variables(Map.of(), "connection", "stub", "sendExecutionContext", " TRUE "));
        assertThat(RecordingLambdaStub.REQUESTS).hasSize(1);
        assertThat(RecordingLambdaStub.REQUESTS.get(0)).containsKey("x-amz-client-context");
    }

    @Test
    void otherFailuresFailTheTask() {
        assertThatThrownBy(() -> start("lambda-delegate", variables(Map.of(), "functionName", "does-not-exist")))
                .hasStackTraceContaining("ResourceNotFoundException");
    }

    private static TypedValue typed(ProcessInstance instance, String variable) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult()
                .getTypedValue();
    }
}
