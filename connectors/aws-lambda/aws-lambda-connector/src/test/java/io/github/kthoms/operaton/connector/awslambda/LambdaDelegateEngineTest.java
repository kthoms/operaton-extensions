/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The delegate runs from BPMN against LocalStack. */
class LambdaDelegateEngineTest extends AbstractLambdaEngineTest {

    @Test
    void writesTheResponseAsPrefixedVariables() {
        ProcessInstance instance = start("lambda-delegate", variables(Map.of("mode", "echo", "name", "Ada")));

        assertThat(endEvent(instance)).isEqualTo("completed");
        assertThat(compact(historic(instance, "fnPayload"))).contains("\"name\":\"Ada\"");
        assertThat(historic(instance, "fnStatusCode")).isEqualTo(200);
        assertThat(historic(instance, "fnPayloadOverflow")).isEqualTo(false);
        assertThat(historic(instance, "fnPayloadFile")).isNull();
    }

    @Test
    void aResponseTooLongForAStringVariableBecomesAFileVariable() throws IOException {
        ProcessInstance instance = start("lambda-delegate", variables(Map.of("mode", "big")));

        assertThat(historic(instance, "fnPayloadOverflow")).isEqualTo(true);
        assertThat(historic(instance, "fnPayload")).isNull();
        FileValue file = engine.getHistoryService()
                                .createHistoricVariableInstanceQuery()
                                .processInstanceId(instance.getId())
                                .variableName("fnPayloadFile")
                                .singleResult()
                                .getTypedValue()
                        instanceof FileValue f
                ? f
                : null;
        assertThat(file).isNotNull();
        assertThat(new String(file.getValue().readAllBytes()))
                .contains("\"data\"")
                .contains("xxxxxxxxxx");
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
}
