/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** The connector and the delegate run from BPMN in an embedded engine against a local bare repository. */
class GitEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private final LocalRemote remote = TestRepositories.remote();

    @BeforeEach
    void deploy() {
        var deployment = engine.getRepositoryService().createDeployment().name("git-test");
        for (String name : new String[] {
            "git-release",
            "git-delegate",
            "git-push-rejected-error",
            "git-push-rejected-incident",
            "git-read-missing-error",
            "git-secret-per-call",
            "git-unknown-parameter",
            "git-delegate-secret-variable",
            "git-read-connector",
            "git-read-delegate",
            "git-push-retry"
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

    private static TypedValue historicTyped(ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getTypedValue();
    }

    private static void assertCompleted(ProcessInstance instance) {
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    private static Task task(ProcessInstance instance) {
        return engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private static Job job(ProcessInstance instance) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    @Test
    void theConnectorChainReleasesAndTheServerHoldsTheCommitAndTheTag() {
        String tag = "v-engine-" + System.nanoTime();
        ProcessInstance instance = start(
                "git-release",
                Map.of("content", "image:\n  tag: " + tag + "\n", "message", "Release " + tag, "tag", tag));

        assertCompleted(instance);
        assertThat(historic(instance, "committed")).isEqualTo(true);
        assertThat(historic(instance, "tagCreated")).isEqualTo(true);
        assertThat(historic(instance, "upToDate")).isEqualTo(false);
        assertThat(historic(instance, "deleted")).isEqualTo(true);
        assertThat(historic(instance, "commitCount")).isEqualTo(1);
        assertThat(historic(instance, "pushedCommit")).isEqualTo(remote.head("main"));
        assertThat(historic(instance, "writtenCommit")).isEqualTo(remote.head("main"));
        assertThat(remote.file("main", "deploy/values.yaml")).isEqualTo("image:\n  tag: " + tag + "\n");
        assertThat(remote.hasTag(tag)).isTrue();
        assertThat(remote.lastAuthor("main")).isEqualTo("Release Bot <release-bot@example.com>");
    }

    @Test
    void theDelegateWritesPrefixedVariables() {
        String content = "image:\n  tag: delegate-" + System.nanoTime() + "\n";
        ProcessInstance instance = start("git-delegate", Map.of("content", content));

        assertCompleted(instance);
        assertThat(historic(instance, "valuesExists")).isEqualTo(true);
        assertThat((String) historic(instance, "valuesContent")).startsWith("image:\n  tag:");
        assertThat(historic(instance, "writeCommitted")).isEqualTo(true);
        assertThat(historic(instance, "pushBranch")).isEqualTo("main");
        assertThat(historic(instance, "pushUpToDate")).isEqualTo(false);
        assertThat(remote.file("main", "deploy/values.yaml")).isEqualTo(content);
    }

    @Test
    void aRejectedPushRaisesTheDocumentedBpmnErrorAndTheBoundaryCatchesIt() {
        ProcessInstance instance = start("git-push-rejected-error", Map.of());
        remote.commitOnMain("other-" + System.nanoTime() + ".txt", "x", "Other writer");
        engine.getTaskService().complete(task(instance).getId());
        Job pushJob = job(instance);
        engine.getManagementService().executeJob(pushJob.getId());

        assertThat(task(instance).getTaskDefinitionKey()).isEqualTo("investigate");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "failureCode"))
                .isEqualTo("GIT_PUSH_REJECTED");
        assertThat((String) engine.getRuntimeService().getVariable(instance.getId(), "failureMessage"))
                .doesNotContain(remote.path().toString());
    }

    @Test
    void aRejectedPushWithoutAMappingEndsInAnIncidentAfterTheRetriesAreUsed() {
        ProcessInstance instance = start("git-push-rejected-incident", Map.of());
        remote.commitOnMain("other-" + System.nanoTime() + ".txt", "x", "Other writer");
        engine.getTaskService().complete(task(instance).getId());
        Job pushJob = job(instance);
        engine.getManagementService().setJobRetries(pushJob.getId(), 1);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(pushJob.getId()))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("REJECTED_NONFASTFORWARD");
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident).isNotNull();
        assertThat(incident.getIncidentMessage()).contains("REJECTED_NONFASTFORWARD");
    }

    @Test
    void aMissingFileRaisesItsBpmnError() {
        ProcessInstance instance = start("git-read-missing-error", Map.of());

        assertThat(task(instance).getTaskDefinitionKey()).isEqualTo("investigate");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "failureCode"))
                .isEqualTo("GIT_FILE_NOT_FOUND");
    }

    @Test
    void aCredentialOnACallAndAnUnknownParameterFailTheStartWithoutEchoingTheValue() {
        assertThatThrownBy(() -> start("git-secret-per-call", Map.of("token", "HOSTILE-token-value")))
                .hasMessageContaining("is not accepted on a call")
                .satisfies(e -> assertThat(chain(e)).doesNotContain("HOSTILE-token-value"));
        assertThatThrownBy(() -> start("git-unknown-parameter", Map.of()))
                .hasMessageContaining("unknown parameter(s) [branchh]");
    }

    @Test
    void theDelegateRefusesALocalVariableNamedLikeACredential() {
        assertThatThrownBy(() -> start("git-delegate-secret-variable", Map.of("token", "HOSTILE-token-value")))
                .hasMessageContaining("is named like a credential or an endpoint and is refused")
                .satisfies(e -> assertThat(chain(e)).doesNotContain("HOSTILE-token-value"));
    }

    @Test
    void theConnectorStaysWithinTheStringVariableLimitAndTheDelegateStoresMore() {
        String path = "limit-" + System.nanoTime() + ".txt";
        remote.commitOnMain(path, "x".repeat(2000), "At the limit");
        remote.commitOnMain(path + ".over", "y".repeat(2001), "Over the limit");

        ProcessInstance atLimit = start("git-read-connector", Map.of("path", path));
        assertThat((String) historic(atLimit, "content")).hasSize(2000);
        assertThatThrownBy(() -> start("git-read-connector", Map.of("path", path + ".over")))
                .hasMessageContaining("more than the string-variable-limit of 2000")
                .hasMessageContaining("use the delegate");

        ProcessInstance delegateAtLimit = start("git-read-delegate", Map.of("path", path));
        assertThat(historicTyped(delegateAtLimit, "fileContent").getType()).isEqualTo(ValueType.STRING);
        ProcessInstance delegateOver = start("git-read-delegate", Map.of("path", path + ".over"));
        ObjectValue content = (ObjectValue) historicTyped(delegateOver, "fileContent");
        assertThat(content.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(content.getValue()).isEqualTo("y".repeat(2001));
    }

    @Test
    void aStepAfterThePushThatFailsRollsBackAndTheRetryFindsThePushUpToDate() {
        FailOnceDelegate.CALLS.set(0);
        ProcessInstance instance = start("git-push-retry", Map.of());
        Job pushJob = job(instance);
        int commitsBefore = remote.commitCount("main");

        assertThatThrownBy(() -> engine.getManagementService().executeJob(pushJob.getId()))
                .hasMessageContaining("the step after the push failed once");
        // the remote already holds the commit although the engine rolled the job back
        assertThat(remote.file("main", "retry.txt")).isEqualTo("r");
        assertThat(remote.commitCount("main")).isEqualTo(commitsBefore + 1);
        assertThat(job(instance).getRetries()).isEqualTo(2);

        engine.getManagementService().executeJob(pushJob.getId());
        assertCompleted(instance);
        assertThat(historic(instance, "pushedUpToDate")).isEqualTo(true);
        assertThat(historic(instance, "pushedCommit")).isEqualTo(remote.head("main"));
        assertThat(remote.commitCount("main"))
                .as("the retry pushed nothing again")
                .isEqualTo(commitsBefore + 1);
    }

    private static String chain(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append('\n');
        }
        return text.toString();
    }
}
