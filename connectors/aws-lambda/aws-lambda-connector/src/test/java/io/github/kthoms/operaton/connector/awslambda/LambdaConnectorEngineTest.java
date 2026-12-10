/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.lambda.LambdaClient;

/** The lambda-invoke connector runs from BPMN in an embedded engine against LocalStack. */
class LambdaConnectorEngineTest extends AbstractLambdaEngineTest {

    @Test
    void synchronousInvocationSendsAMapAsJsonAndReturnsTheResponse() {
        ProcessInstance instance =
                start("lambda-invoke", variables(Map.of("mode", "echo", "name", "Ada", "items", List.of(1, 2))));

        assertThat(endEvent(instance)).isEqualTo("end");
        assertThat(compact(historic(instance, "reply")))
                .contains("\"echo\":{")
                .contains("\"name\":\"Ada\"")
                .contains("\"items\":[1,2]")
                .contains("\"function\":\"" + FUNCTION + "\"");
        assertThat(historic(instance, "status")).isEqualTo(200);
        assertThat(historic(instance, "executedVersion")).isEqualTo("$LATEST");
        assertThat((String) historic(instance, "requestId")).isNotBlank();
        assertThat(historic(instance, "functionError")).isNull();
        assertThat(historic(instance, "payloadOverflow")).isEqualTo(false);
    }

    @Test
    void textPayloadIsSentAsItIs() {
        ProcessInstance instance = start("lambda-invoke", variables("{\"mode\": \"text\"}"));

        assertThat(historic(instance, "reply")).isEqualTo("\"plain text\"");
    }

    @Test
    void qualifierSelectsTheVersion() {
        try (LambdaClient admin = LocalStackSupport.admin()) {
            String version = admin.publishVersion(b -> b.functionName(FUNCTION)).version();

            ProcessInstance instance = start("lambda-invoke", variables(Map.of("mode", "echo"), "qualifier", version));

            assertThat(historic(instance, "executedVersion")).isEqualTo(version);
            assertThat(compact(historic(instance, "reply"))).contains("\"version\":\"" + version + "\"");
        }
    }

    @Test
    void logTailReturnsTheEndOfTheExecutionLog() {
        ProcessInstance instance =
                start("lambda-invoke", variables(Map.of("mode", "echo", "marker", "tail-marker"), "withLog", true));

        assertThat((String) historic(instance, "logs")).contains("invoked mode=echo marker=tail-marker");
    }

    @Test
    void asynchronousInvocationAnswersAtOnceAndTheFunctionRuns() {
        String marker = "async-" + System.nanoTime();

        ProcessInstance instance =
                start("lambda-invoke", variables(Map.of("mode", "echo", "marker", marker), "invocationType", "Event"));

        assertThat(endEvent(instance)).isEqualTo("end");
        assertThat(historic(instance, "status")).isEqualTo(202);
        assertThat(historic(instance, "reply")).isNull();
        assertThat(historic(instance, "payloadLength")).isEqualTo(0);
        assertThat(historic(instance, "executedVersion")).isNull();
        try (CloudWatchLogsClient logs = LocalStackSupport.logs()) {
            await().atMost(Duration.ofSeconds(90))
                    .pollInterval(Duration.ofSeconds(2))
                    .untilAsserted(() -> assertThat(logs.filterLogEvents(b -> b.logGroupName("/aws/lambda/" + FUNCTION)
                                            .filterPattern("\"" + marker + "\""))
                                    .events())
                            .isNotEmpty());
        }
    }

    @Test
    void functionErrorWithAnErrorTypeBecomesABpmnErrorWithThatCode() {
        ProcessInstance instance =
                start("lambda-invoke-boundary", variables(Map.of("mode", "reject"), "onFunctionError", "bpmnError"));

        assertThat(endEvent(instance)).isEqualTo("rejected");
        assertThat((String) historic(instance, "failureMessage"))
                .contains(FUNCTION)
                .contains("Unhandled")
                .contains("order 4711 rejected");
        assertThat(historic(instance, "reply")).isNull();
    }

    @Test
    void anyFunctionErrorCanBeCaughtWithoutAnErrorCode() {
        ProcessInstance instance =
                start("lambda-invoke-catchall", variables(Map.of("mode", "fail"), "onFunctionError", "bpmnError"));

        assertThat(endEvent(instance)).isEqualTo("rejected");
        assertThat((String) historic(instance, "failureMessage")).contains("boom");
    }

    @Test
    void aBpmnErrorWithoutAMatchingHandlerEndsTheProcessInstanceSilently() {
        // engine behaviour, which is why bpmnError is not the default for unhandled function errors
        ProcessInstance instance =
                start("lambda-invoke-boundary", variables(Map.of("mode", "fail"), "onFunctionError", "bpmnError"));

        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getState())
                .isEqualTo("COMPLETED");
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
        assertThat(historic(instance, "reply")).isNull();
    }

    @Test
    void anUnhandledFunctionErrorFailsTheJobByDefaultEvenWithACatchAllBoundary() {
        assertThatThrownBy(() -> start("lambda-invoke-catchall", variables(Map.of("mode", "fail"))))
                .hasStackTraceContaining("LambdaConnectorException")
                .hasStackTraceContaining("Function '" + FUNCTION + "' failed (Unhandled): boom");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the failed call leaves no process instance that ended silently")
                .isZero();
    }

    @Test
    void anUnhandledFunctionErrorRetriesTheJobAndEndsInAnIncident() {
        ProcessInstance instance = start("lambda-invoke-async", variables(Map.of("mode", "fail")));
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .jobId(jobId)
                        .singleResult()
                        .getRetries())
                .isEqualTo(3);

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasStackTraceContaining("failed (Unhandled): boom");
        }

        var incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getIncidentMessage()).contains("failed (Unhandled): boom");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .as("the instance waits at the failed job for an operator")
                .isEqualTo(1);
    }

    @Test
    void onFunctionErrorFailMakesTheJobFailInsteadOfRaisingABpmnError() {
        assertThatThrownBy(() ->
                        start("lambda-invoke-catchall", variables(Map.of("mode", "reject"), "onFunctionError", "fail")))
                .hasStackTraceContaining("LambdaConnectorException")
                .hasStackTraceContaining("order 4711 rejected");
    }

    @Test
    void invalidOnFunctionErrorIsRefused() {
        assertThatThrownBy(() -> start("lambda-invoke", variables(Map.of(), "onFunctionError", "ignore")))
                .hasStackTraceContaining("'onFunctionError' must be default, bpmnError, fail or result, was 'ignore'");
    }

    @Test
    void aTimedOutFunctionFailsTheJobByDefault() {
        assertThatThrownBy(() -> start("lambda-invoke-catchall", variables(Map.of("mode", "sleep", "seconds", 30))))
                .hasStackTraceContaining("LambdaConnectorException")
                .hasStackTraceContaining("(Unhandled)")
                .hasStackTraceContaining("timed out");
    }

    /**
     * What LocalStack 3.8 (Python 3.12 runtime) answers for the two ways a function can fail: both a
     * raised exception (see the tests above) and a function that merely <em>returns</em> a document
     * with {@code errorType} and {@code errorMessage} are reported with {@code X-Amz-Function-Error:
     * Unhandled}, never {@code Handled}. LocalStack therefore cannot exercise the default mapping's
     * BPMN error path (that one is tested against a stub of the wire protocol); here the connector must
     * at least fail the job for it, the safe side of the default, and expose the header with {@code
     * onFunctionError=result}.
     */
    @Test
    void localStackReportsAReturnedErrorDocumentAsUnhandledSoTheDefaultFailsTheJob() {
        assertThatThrownBy(() -> start("lambda-invoke-catchall", variables(Map.of("mode", "errorPayload"))))
                .hasStackTraceContaining("LambdaConnectorException")
                .hasStackTraceContaining("failed (Unhandled): returned, not raised");

        ProcessInstance instance =
                start("lambda-invoke", variables(Map.of("mode", "errorPayload"), "onFunctionError", "result"));
        assertThat(historic(instance, "functionError")).isEqualTo("Unhandled");
        assertThat(historic(instance, "errorType")).isEqualTo("OrderRejected");
    }

    @Test
    void onFunctionErrorResultReturnsTheErrorInsteadOfThrowing() {
        ProcessInstance instance =
                start("lambda-invoke", variables(Map.of("mode", "fail"), "onFunctionError", "result"));

        assertThat(endEvent(instance)).isEqualTo("end");
        assertThat(historic(instance, "status")).isEqualTo(200);
        assertThat(historic(instance, "functionError")).isEqualTo("Unhandled");
        assertThat(historic(instance, "errorType")).isEqualTo("ValueError");
        assertThat(historic(instance, "errorMessage")).isEqualTo("boom");
        assertThat((String) historic(instance, "reply")).contains("\"errorType\"");
    }

    @Test
    void responseTooLongForAStringVariableIsNotStoredAsOne() {
        ProcessInstance instance = start("lambda-invoke", variables(Map.of("mode", "big")));

        assertThat(historic(instance, "payloadOverflow")).isEqualTo(true);
        assertThat(historic(instance, "reply")).isNull();
        assertThat((Integer) historic(instance, "payloadLength")).isGreaterThan(5000);
    }

    @Test
    void payloadAboveTheSynchronousLimitIsRefusedBeforeTheCall() {
        byte[] payload = json(101);

        assertThatThrownBy(() -> start("lambda-invoke", variables(payload, "connection", "small")))
                .hasStackTraceContaining("LambdaPayloadTooLargeException")
                .hasStackTraceContaining("101 byte payload exceeds the 100 byte limit of a RequestResponse invocation");
    }

    @Test
    void payloadAtTheSynchronousLimitIsSent() {
        ProcessInstance instance = start("lambda-invoke", variables(json(100), "connection", "small"));

        assertThat(historic(instance, "status")).isEqualTo(200);
    }

    @Test
    void asynchronousInvocationsHaveTheirOwnLimit() {
        byte[] payload = json(51);

        assertThatThrownBy(() ->
                        start("lambda-invoke", variables(payload, "connection", "small", "invocationType", "Event")))
                .hasStackTraceContaining("51 byte payload exceeds the 50 byte limit of an Event invocation");
        // the same payload is within the synchronous limit
        assertThat(historic(start("lambda-invoke", variables(payload, "connection", "small")), "status"))
                .isEqualTo(200);
    }

    @Test
    void unknownFunctionFailsTheJobWithTheServiceError() {
        assertThatThrownBy(() -> start("lambda-invoke", variables(Map.of(), "functionName", "does-not-exist")))
                .hasStackTraceContaining("LambdaConnectorException")
                .hasStackTraceContaining("ResourceNotFoundException")
                .hasStackTraceContaining("does-not-exist");
    }

    @Test
    void unknownConnectionIsRefused() {
        assertThatThrownBy(() -> start("lambda-invoke", variables(Map.of(), "connection", "nope")))
                .hasStackTraceContaining(
                        "Unknown Lambda connection 'nope'; configured connections: [main, small, stub]");
    }

    @Test
    void unsupportedPayloadTypeIsRefused() {
        assertThatThrownBy(() -> start("lambda-invoke", variables(new java.util.Date())))
                .hasStackTraceContaining("parameter 'payload' must be text, bytes");
    }

    /** Valid JSON of exactly {@code size} bytes. */
    static byte[] json(int size) {
        String prefix = "{\"mode\":\"echo\",\"pad\":\"";
        String suffix = "\"}";
        return (prefix + "a".repeat(size - prefix.length() - suffix.length()) + suffix)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
