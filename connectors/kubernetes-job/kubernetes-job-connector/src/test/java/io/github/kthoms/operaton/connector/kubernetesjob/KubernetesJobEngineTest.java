/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static io.github.kthoms.operaton.connector.kubernetesjob.Models.list;
import static io.github.kthoms.operaton.connector.kubernetesjob.Models.map;
import static io.github.kthoms.operaton.connector.kubernetesjob.Models.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connector through the engine against a real cluster: outcomes, mapping, policy, log tail, cleanup. */
class KubernetesJobEngineTest extends AbstractClusterEngineTest {

    private static final String SHELL = "sh";

    private static String[] job(String script) {
        return new String[] {text("image", ClusterSupport.IMAGE), list("command", SHELL, "-c"), list("args", script)};
    }

    private static String[] with(String[] inputs, String... more) {
        String[] all = new String[inputs.length + more.length];
        System.arraycopy(inputs, 0, all, 0, inputs.length);
        System.arraycopy(more, 0, all, inputs.length, more.length);
        return all;
    }

    @Test
    void aSuccessfulJobCompletesTheStepWithItsOutcomeAndLogTail() {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("GREETING", "hello");
        env.put("CUSTOMER_FILE", "customer-42.csv");
        Models.deploy(
                engine,
                "success",
                null,
                with(job("echo line1; echo line2; echo \"$GREETING $CUSTOMER_FILE\""), map("env", env)));

        ProcessInstance instance = start("success");

        assertThat(awaitEnd(instance)).isEqualTo("done");
        String jobName = KubernetesJobNames.jobName(
                "operaton",
                engine.getProcessEngineConfiguration().getInstallationId(),
                activityInstanceId(instance, "run"));
        assertThat(historic(instance, "kubernetesJobName")).isEqualTo(jobName);
        assertThat(historic(instance, "kubernetesJobNamespace")).isEqualTo("batch");
        assertThat(historic(instance, "kubernetesJobStatus")).isEqualTo("SUCCEEDED");
        assertThat(historic(instance, "kubernetesJobReason")).isEqualTo("CompletionsReached");
        assertThat(historic(instance, "kubernetesJobLogTail")).isEqualTo("line1\nline2\nhello customer-42.csv\n");
        // cleanup=always (the default): the Job and its pods are gone
        await().atMost(WAIT).until(() -> ClusterSupport.jobs().isEmpty());
        await().atMost(WAIT)
                .until(() -> ClusterSupport.client()
                        .pods()
                        .inNamespace("batch")
                        .withLabel("job-name", jobName)
                        .list()
                        .getItems()
                        .isEmpty());
    }

    @Test
    void theJobCarriesThePolicyAndTheReferencesOfTheCall() {
        ClusterSupport.client()
                .secrets()
                .inNamespace("batch")
                .resource(new SecretBuilder()
                        .withNewMetadata()
                        .withName("customer-db")
                        .endMetadata()
                        .withData(Map.of("password", Base64.getEncoder().encodeToString("s3cret".getBytes())))
                        .build())
                .serverSideApply();
        Models.deploy(
                engine,
                "spec",
                null,
                with(
                        job("test \"$DB_PASSWORD\" = s3cret && echo secret-present"),
                        map("secretEnv", Map.of("DB_PASSWORD", "customer-db:password")),
                        map("env", Map.of("GREETING", "hi")),
                        text("cleanup", "never"),
                        text("cpuLimit", "250m"),
                        text("memoryLimit", "128Mi"),
                        text("activeDeadlineSeconds", "600"),
                        text("backoffLimit", "1")));
        // DB_PASSWORD must be an allowed env name: the engine's configuration lists it for this test
        ProcessInstance instance = start("spec");

        assertThat(awaitEnd(instance)).isEqualTo("done");
        assertThat(historic(instance, "kubernetesJobLogTail")).isEqualTo("secret-present\n");
        Job job = ClusterSupport.jobs().get(0);
        assertThat(job.getMetadata().getName()).isEqualTo(historic(instance, "kubernetesJobName"));
        assertThat(job.getMetadata().getLabels())
                .containsEntry("app.kubernetes.io/managed-by", "operaton-kubernetes-job-connector");
        assertThat(job.getMetadata().getAnnotations())
                .containsEntry("operaton.org/process-instance-id", instance.getId())
                .containsEntry("operaton.org/activity-instance-id", activityInstanceId(instance, "run"));
        assertThat(job.getSpec().getActiveDeadlineSeconds()).isEqualTo(600L);
        assertThat(job.getSpec().getBackoffLimit()).isEqualTo(1);
        assertThat(job.getSpec().getTtlSecondsAfterFinished()).isNull();
        assertThat(job.getSpec().getTemplate().getSpec().getRestartPolicy()).isEqualTo("Never");
        assertThat(job.getSpec().getTemplate().getSpec().getAutomountServiceAccountToken())
                .isFalse();
        Container container =
                job.getSpec().getTemplate().getSpec().getContainers().get(0);
        assertThat(container.getImage()).isEqualTo(ClusterSupport.IMAGE);
        assertThat(container.getResources().getLimits().get("cpu").toString()).isEqualTo("250m");
        assertThat(container.getResources().getLimits().get("memory").toString())
                .isEqualTo("128Mi");
        assertThat(container.getResources().getRequests())
                .isEqualTo(container.getResources().getLimits());
        assertThat(container.getSecurityContext().getAllowPrivilegeEscalation()).isFalse();
        assertThat(container.getEnv())
                .anySatisfy(e -> {
                    assertThat(e.getName()).isEqualTo("GREETING");
                    assertThat(e.getValue()).isEqualTo("hi");
                })
                .anySatisfy(e -> {
                    assertThat(e.getName()).isEqualTo("DB_PASSWORD");
                    assertThat(e.getValue()).isNull();
                    assertThat(e.getValueFrom().getSecretKeyRef().getName()).isEqualTo("customer-db");
                    assertThat(e.getValueFrom().getSecretKeyRef().getKey()).isEqualTo("password");
                });
    }

    @Test
    void aFailedJobOpensAnIncidentWithTheReasonAndTheLogTail() {
        Models.deploy(engine, "failing", null, job("echo about-to-fail >&2; exit 3"));

        ProcessInstance instance = start("failing");

        Incident incident = awaitIncident(instance);
        String jobName = KubernetesJobNames.jobName(
                "operaton",
                engine.getProcessEngineConfiguration().getInstallationId(),
                activityInstanceId(instance, "run"));
        assertThat(incident.getIncidentType()).isEqualTo("failedExternalTask");
        assertThat(incident.getIncidentMessage()).startsWith("Job batch/" + jobName + " failed: BackoffLimitExceeded");
        assertThat(engine.getExternalTaskService().getExternalTaskErrorDetails(incident.getConfiguration()))
                .isEqualTo("about-to-fail\n");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        await().atMost(WAIT).until(() -> ClusterSupport.jobs().isEmpty());
    }

    @Test
    void aFailedJobIsThrownAsABpmnErrorWhenAsked() {
        Models.deploy(
                engine,
                "failing-error",
                "BATCH_FAILED",
                with(
                        job("echo broken-input >&2; exit 2"),
                        text("onFailure", "bpmn-error"),
                        text("errorCode", "BATCH_FAILED")));

        ProcessInstance instance = start("failing-error");

        assertThat(awaitEnd(instance)).isEqualTo("failed");
        assertThat(historic(instance, "kubernetesJobStatus")).isEqualTo("FAILED");
        assertThat(historic(instance, "kubernetesJobReason")).isEqualTo("BackoffLimitExceeded");
        assertThat(historic(instance, "kubernetesJobLogTail")).isEqualTo("broken-input\n");
        assertThat(historic(instance, "kubernetesJobMessage")).isEqualTo("Job has reached the specified backoff limit");
    }

    @Test
    void aJobPastItsActiveDeadlineFailsWithDeadlineExceeded() {
        Models.deploy(
                engine,
                "timeout",
                "KUBERNETES_JOB_FAILED",
                with(
                        job("echo started; sleep 300"),
                        text("onFailure", "bpmn-error"),
                        text("activeDeadlineSeconds", "4")));

        ProcessInstance instance = start("timeout");

        assertThat(awaitEnd(instance)).isEqualTo("failed");
        assertThat(historic(instance, "kubernetesJobStatus")).isEqualTo("FAILED");
        assertThat(historic(instance, "kubernetesJobReason")).isEqualTo("DeadlineExceeded");
        await().atMost(WAIT).until(() -> ClusterSupport.jobs().isEmpty());
    }

    @Test
    void aJobDeletedOutsideOperatonFailsTheStepWithJobNotFound() {
        Models.deploy(
                engine, "deleted", "KUBERNETES_JOB_FAILED", with(job("sleep 300"), text("onFailure", "bpmn-error")));
        ProcessInstance instance = start("deleted");
        Job running = await().atMost(WAIT)
                .until(() -> ClusterSupport.jobs().stream().findFirst().orElse(null), job -> job != null);

        ClusterSupport.deleteAllJobs();

        assertThat(awaitEnd(instance)).isEqualTo("failed");
        assertThat(historic(instance, "kubernetesJobStatus")).isEqualTo("FAILED");
        assertThat(historic(instance, "kubernetesJobReason")).isEqualTo("JobNotFound");
        assertThat(historic(instance, "kubernetesJobMessage"))
                .isEqualTo("Job batch/" + running.getMetadata().getName()
                        + " does not exist any more: it was deleted outside of Operaton");
        assertThat(historicInstance(instance, "kubernetesJobLogTail")).isNull();
    }

    @Test
    void cleanupOnSuccessKeepsAFailedJobForDebugging() {
        Models.deploy(
                engine,
                "keep-failed",
                "KUBERNETES_JOB_FAILED",
                with(job("exit 1"), text("onFailure", "bpmn-error"), text("cleanup", "on-success")));

        ProcessInstance instance = start("keep-failed");

        assertThat(awaitEnd(instance)).isEqualTo("failed");
        assertThat(ClusterSupport.jobs()).hasSize(1);
        assertThat(ClusterSupport.jobs().get(0).getMetadata().getName())
                .isEqualTo(historic(instance, "kubernetesJobName"));
        assertThat(ClusterSupport.jobs().get(0).getSpec().getTtlSecondsAfterFinished())
                .isEqualTo(86_400);
    }

    @Test
    void theLogTailIsBoundedByLinesAndCharacters() {
        String script = "i=1; while [ $i -le 50 ]; do echo line-$i; i=$((i+1)); done";
        Models.deploy(engine, "tail-lines", null, with(job(script), text("logTailLines", "3")));
        Models.deploy(engine, "tail-chars", null, with(job(script), text("logTailChars", "20")));
        Models.deploy(engine, "tail-none", null, with(job(script), text("logTailLines", "0")));

        ProcessInstance lines = start("tail-lines");
        ProcessInstance chars = start("tail-chars");
        ProcessInstance none = start("tail-none");

        assertThat(awaitEnd(lines)).isEqualTo("done");
        assertThat(awaitEnd(chars)).isEqualTo("done");
        assertThat(awaitEnd(none)).isEqualTo("done");
        assertThat(historic(lines, "kubernetesJobLogTail")).isEqualTo("line-48\nline-49\nline-50\n");
        // "line-50\n" is 8 characters; the 20 last are the end of line-48, line-49 and line-50
        assertThat(historic(chars, "kubernetesJobLogTail")).isEqualTo("-48\nline-49\nline-50\n");
        assertThat(historicInstance(none, "kubernetesJobLogTail")).isNull();
    }

    @Test
    void aLogTailUpToTheStringVariableLimitIsAStringAndALongerOneIsAJsonObjectValue() {
        // one line of 3000 characters: the tail of 2000 (the limit) and of 2001 characters
        String script = "head -c 3000 /dev/zero | tr '\\0' 'x'";
        Models.deploy(engine, "tail-limit", null, with(job(script), text("logTailChars", "2000")));
        Models.deploy(engine, "tail-over", null, with(job(script), text("logTailChars", "2001")));

        ProcessInstance atLimit = start("tail-limit");
        ProcessInstance overLimit = start("tail-over");

        assertThat(awaitEnd(atLimit)).isEqualTo("done");
        assertThat(awaitEnd(overLimit)).isEqualTo("done");
        HistoricVariableInstance atLimitValue = historicInstance(atLimit, "kubernetesJobLogTail");
        assertThat(atLimitValue.getTypeName()).isEqualTo("string");
        assertThat(atLimitValue.getValue()).isEqualTo("x".repeat(2000));
        HistoricVariableInstance overLimitValue = historicInstance(overLimit, "kubernetesJobLogTail");
        assertThat(overLimitValue.getTypeName()).isEqualTo("object");
        assertThat(overLimitValue.getValue()).isEqualTo("x".repeat(2001));
    }

    @Test
    void aCallThePolicyRefusesOpensAnIncidentAndCreatesNothing() {
        String[][] cases = {
            {"image-not-allowed", "image 'alpine:3' is not allowed", text("image", "alpine:3")},
            {"namespace-not-allowed", "namespace 'forbidden' is not allowed", text("namespace", "forbidden")},
            {
                "memory-above-max",
                "parameter 'memoryLimit' is '4Gi', above max-memory-limit ('2Gi')",
                text("memoryLimit", "4Gi")
            },
            {"cpu-above-max", "parameter 'cpuLimit' is '3', above max-cpu-limit ('2')", text("cpuLimit", "3")},
            {
                "deadline-above-max",
                "parameter 'activeDeadlineSeconds' is 21601; allowed: 1 to 21600",
                text("activeDeadlineSeconds", "21601")
            },
            {
                "env-not-allowed",
                "environment variable 'LD_PRELOAD' is not allowed",
                map("env", Map.of("LD_PRELOAD", "/x.so"))
            },
            {
                "secret-not-allowed",
                "references Secret 'other', which is not allowed",
                map("secretEnv", Map.of("GREETING", "other:key"))
            },
            {"unknown-parameter", "unknown parameter(s) [privileged]", text("privileged", "true")},
        };
        for (String[] c : cases) {
            String[] inputs = c[0].equals("image-not-allowed")
                    ? new String[] {c[2], list("command", "true")}
                    : with(job("true"), c[2]);
            Models.deploy(engine, c[0], null, inputs);
        }
        for (String[] c : cases) {
            ProcessInstance instance = start(c[0]);
            Incident incident = awaitIncident(instance);
            assertThat(incident.getIncidentMessage()).as(c[0]).contains(c[1]);
        }
        assertThat(ClusterSupport.jobs()).isEmpty();
    }

    @Test
    void aStepWhoseProcessInstanceEndsLeavesNoJobBehind() {
        Models.deploy(engine, "orphan", null, job("sleep 300"));
        ProcessInstance instance = start("orphan");
        await().atMost(WAIT).until(() -> ClusterSupport.jobs().size() == 1);

        engine.getRuntimeService().deleteProcessInstance(instance.getId(), "cancelled by the test");

        await().atMost(WAIT)
                .pollInterval(Duration.ofSeconds(1))
                .until(() -> ClusterSupport.jobs().isEmpty());
    }
}
