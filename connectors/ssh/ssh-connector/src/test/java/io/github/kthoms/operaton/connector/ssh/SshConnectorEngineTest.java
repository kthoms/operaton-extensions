/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** The connector and the delegate run from BPMN in an embedded engine against a real OpenSSH server. */
class SshConnectorEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    @BeforeEach
    void deploy() {
        var deployment = engine.getRepositoryService().createDeployment().name("ssh-test");
        for (String name : new String[] {
            "ssh-exec",
            "ssh-exec-stdin",
            "ssh-exit-fail",
            "ssh-exit-bpmn-error",
            "ssh-exit-return",
            "ssh-exit-codes",
            "ssh-timeout",
            "ssh-secret-per-call",
            "ssh-unknown-parameter",
            "ssh-error-code-without-mode",
            "ssh-unknown-server",
            "ssh-wrong-host-key",
            "ssh-delegate",
            "ssh-delegate-text",
            "ssh-exec-text",
            "ssh-exec-max-output"
        }) {
            deployment.addClasspathResource("bpmn/" + name + ".bpmn");
        }
        engine.manageDeployment(deployment.deploy());
    }

    private static ProcessInstance start(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private static Object historic(ProcessInstance instance, String name) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        assertThat(value).as("variable %s", name).isNotNull();
        return value.getValue();
    }

    private static void assertCompleted(ProcessInstance instance) {
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theConnectorReturnsExitCodeOutputAndQuotesArguments() {
        ProcessInstance instance = start("ssh-exec", Map.of("release", "2.4.1; reboot"));

        assertCompleted(instance);
        assertThat(historic(instance, "exitCode")).isEqualTo(0);
        assertThat(historic(instance, "success")).isEqualTo(true);
        assertThat(historic(instance, "stdout")).isEqualTo("[2.4.1; reboot][two words][it's]");
        assertThat(historic(instance, "stderr")).isEqualTo("");
        assertThat((Long) historic(instance, "durationMillis")).isNotNegative();
        assertThat(historic(instance, "usedServer")).isEqualTo("main");
    }

    @Test
    void theConnectorPassesStdin() {
        ProcessInstance instance = start("ssh-exec-stdin", Map.of("text", "hello"));

        assertThat(historic(instance, "upper")).isEqualTo("HELLO");
    }

    @Test
    void anUnsuccessfulExitFailsTheJobAndEndsInAnIncident() {
        ProcessInstance instance = start("ssh-exit-fail", Map.of());
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 1);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .isInstanceOf(SshCommandFailedException.class)
                .hasMessageContaining("exited with code 4 (success: [0]); stderr: disk full");
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident).isNotNull();
        assertThat(incident.getIncidentMessage()).contains("exited with code 4");
    }

    @Test
    void anUnsuccessfulExitCanThrowABpmnError() {
        ProcessInstance instance = start("ssh-exit-bpmn-error", Map.of());

        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("investigate");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "failureCode"))
                .isEqualTo("DEPLOY_FAILED");
        assertThat((String) engine.getRuntimeService().getVariable(instance.getId(), "failureMessage"))
                .contains("exited with code 2", "stderr: no space left");
    }

    @Test
    void anUnsuccessfulExitCanBeReturnedToTheModel() {
        ProcessInstance instance = start("ssh-exit-return", Map.of());

        assertCompleted(instance);
        assertThat(historic(instance, "exitCode")).isEqualTo(1);
        assertThat(historic(instance, "success")).isEqualTo(false);
    }

    @Test
    void successExitCodesWidenWhatCountsAsSuccess() {
        ProcessInstance instance = start("ssh-exit-codes", Map.of());

        assertCompleted(instance);
        assertThat(historic(instance, "exitCode")).isEqualTo(1);
        assertThat(historic(instance, "success")).isEqualTo(true);
    }

    @Test
    void aCommandThatRunsTooLongFailsTheTask() {
        assertThatThrownBy(() -> start("ssh-timeout", Map.of()))
                .isInstanceOf(SshCommandTimeoutException.class)
                .hasMessageContaining("did not finish within PT2S");
    }

    @Test
    void theDelegateWritesPrefixedVariablesAndKeepsThemOnABpmnError() {
        ProcessInstance instance = start("ssh-delegate", Map.of());

        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("answerStdout", "42\n")
                .containsEntry("answerExitCode", 0)
                .containsEntry("answerSuccess", true)
                .containsEntry("sshExitCode", 5)
                .containsEntry("sshSuccess", false)
                .containsEntry("sshStderr", "rollout failed\n")
                .containsEntry("failureCode", "DEPLOY_FAILED");
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("investigate");
    }

    private static String x(int length) {
        return "x".repeat(length);
    }

    private static String printX(int length) {
        return "head -c " + length + " /dev/zero | tr '\\0' x";
    }

    @Test
    void delegateOutputOfExactlyTheStringVariableLimitIsAStringVariable() {
        ProcessInstance instance = start("ssh-delegate-text", Map.of("command", printX(2000)));

        TypedValue stdout = engine.getRuntimeService().getVariableTyped(instance.getId(), "outStdout");
        assertThat(stdout.getType()).isEqualTo(ValueType.STRING);
        assertThat(stdout.getValue()).isEqualTo(x(2000));
    }

    @Test
    void delegateOutputOfOneCharacterMoreIsAJsonObjectValueThatReadsBackAsTheSameString() {
        ProcessInstance instance = start("ssh-delegate-text", Map.of("command", printX(2001)));

        ObjectValue stdout = engine.getRuntimeService().getVariableTyped(instance.getId(), "outStdout");
        assertThat(stdout.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(stdout.getValue()).isEqualTo(x(2001));
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "outStdout"))
                .isEqualTo(x(2001));
    }

    @Test
    void delegateStderrLongerThanTheLimitIsStoredTheSameWay() {
        ProcessInstance instance = start("ssh-delegate-text", Map.of("command", printX(3000) + " >&2"));

        ObjectValue stderr = engine.getRuntimeService().getVariableTyped(instance.getId(), "outStderr");
        assertThat(stderr.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(stderr.getValue()).isEqualTo(x(3000));
        assertThat(engine.getRuntimeService()
                        .getVariableTyped(instance.getId(), "outStdout")
                        .getType())
                .isEqualTo(ValueType.STRING);
    }

    @Test
    void theConnectorStaysWithinTheStringVariableLimitBecauseOutputMappingsCannotConvert() {
        ProcessInstance instance = start("ssh-exec-text", Map.of("command", printX(2000)));
        assertThat((String) historic(instance, "stdout")).hasSize(2000);

        assertThatThrownBy(() -> start("ssh-exec-text", Map.of("command", printX(2001))))
                .isInstanceOfSatisfying(
                        SshOutputTooLargeException.class,
                        e -> assertThat(e.getLimit()).isEqualTo(2000))
                .hasMessageContaining("wrote more than 2000 bytes to stdout")
                .hasMessageContaining("The connector caps its output at the string-variable-limit (2000)")
                .hasMessageContaining("use the delegate (sshExecDelegate), which stores more");
    }

    /** TEST-4: a connector call whose maxOutputBytes exceeds the limit is refused before the command runs. */
    @Test
    void theConnectorRefusesAMaxOutputBytesAboveTheLimitBeforeTheCommandRuns() throws Exception {
        String marker = "/tmp/cfg9-connector-ran-" + System.nanoTime();

        assertThatThrownBy(() ->
                        start("ssh-exec-max-output", Map.of("command", "touch " + marker, "maxOutputBytes", 2001)))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("parameter 'maxOutputBytes' is 2001")
                .hasMessageContaining("string-variable-limit of 2000")
                .hasMessageContaining("sshExecDelegate");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("no process instance")
                .isZero();
        assertThat(SshContainerSupport.exec("sh", "-c", "test -e " + marker + " && echo ran || echo absent"))
                .as("the server saw no command")
                .isEqualTo("absent\n");
        // the edge that still works: maxOutputBytes equal to the limit
        ProcessInstance instance = start("ssh-exec-max-output", Map.of("command", "echo hi", "maxOutputBytes", 2000));
        assertThat(historic(instance, "stdout")).isEqualTo("hi\n");
    }

    @Test
    void connectionSettingsOnACallAreRefused() {
        assertThatThrownBy(() -> start("ssh-secret-per-call", Map.of()))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("parameter 'password' is not accepted on a call")
                .hasMessageNotContaining("guessed");
    }

    @Test
    void aMisspeltParameterIsRefused() {
        assertThatThrownBy(() -> start("ssh-unknown-parameter", Map.of()))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("unknown parameter(s) [onExitFaliure]");
    }

    @Test
    void anErrorCodeWithoutBpmnErrorModeIsRefused() {
        assertThatThrownBy(() -> start("ssh-error-code-without-mode", Map.of()))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("'errorCode' is only used with onExitFailure=bpmn-error");
    }

    @Test
    void anUnknownServerIsRefused() {
        assertThatThrownBy(() -> start("ssh-unknown-server", Map.of()))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("Unknown SSH server 'nowhere'; configured servers: [main, pinned-wrong]");
    }

    @Test
    void aWrongHostKeyFailsTheTask() {
        assertThatThrownBy(() -> start("ssh-wrong-host-key", Map.of()))
                .isInstanceOf(SshHostKeyException.class)
                .hasMessageContaining("does not match host-key-fingerprint");
    }
}
