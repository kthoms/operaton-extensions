/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConfig;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JobFactoryTest {

    private static final KubernetesJobSettings SETTINGS = settings();

    private static KubernetesJobSettings settings() {
        KubernetesJobConfig config = new KubernetesJobConfig();
        config.setAllowedNamespaces(List.of("batch"));
        config.setAllowedImages(List.of("busybox:.*"));
        config.setAllowedEnvNames(List.of("A", "B", "S"));
        config.setAllowedSecrets(List.of("sec"));
        return config.resolve();
    }

    private static Job build(Map<String, Object> variables) {
        Map<String, Object> call = new HashMap<>(variables);
        call.put("image", "busybox:1");
        return JobFactory.build(
                "operaton-0123",
                JobRequest.parse(call, SETTINGS),
                new JobOrigin("engine-a", "pi-1", "run:ai-1", "et-1"),
                SETTINGS);
    }

    @Test
    void theJobCarriesIdentityLimitsAndSafeDefaults() {
        Job job = build(Map.of());

        assertThat(job.getMetadata().getName()).isEqualTo("operaton-0123");
        assertThat(job.getMetadata().getNamespace()).isEqualTo("batch");
        assertThat(job.getMetadata().getLabels())
                .containsOnly(
                        Map.entry("app.kubernetes.io/managed-by", "operaton-kubernetes-job-connector"),
                        Map.entry("operaton.org/engine-id", "engine-a"));
        assertThat(job.getSpec().getTemplate().getMetadata().getLabels())
                .containsEntry("operaton.org/engine-id", "engine-a");
        assertThat(job.getMetadata().getAnnotations())
                .containsEntry("operaton.org/process-instance-id", "pi-1")
                .containsEntry("operaton.org/activity-instance-id", "run:ai-1")
                .containsEntry("operaton.org/external-task-id", "et-1");
        assertThat(job.getSpec().getActiveDeadlineSeconds()).isEqualTo(3600L);
        assertThat(job.getSpec().getBackoffLimit()).isZero();
        assertThat(job.getSpec().getTtlSecondsAfterFinished()).isEqualTo(86_400);
        assertThat(job.getSpec().getTemplate().getSpec().getRestartPolicy()).isEqualTo("Never");
        assertThat(job.getSpec().getTemplate().getSpec().getAutomountServiceAccountToken())
                .isFalse();
        Container container =
                job.getSpec().getTemplate().getSpec().getContainers().get(0);
        assertThat(container.getName()).isEqualTo("job");
        assertThat(container.getCommand()).isEmpty();
        assertThat(container.getArgs()).isEmpty();
        assertThat(container.getResources().getLimits().get("cpu").toString()).isEqualTo("500m");
        assertThat(container.getResources().getLimits().get("memory").toString())
                .isEqualTo("512Mi");
        assertThat(container.getResources().getRequests())
                .isEqualTo(container.getResources().getLimits());
        // as far as the "restricted" Pod Security level goes without refusing root images (no runAsNonRoot)
        assertThat(container.getSecurityContext().getAllowPrivilegeEscalation()).isFalse();
        assertThat(container.getSecurityContext().getCapabilities().getDrop()).containsExactly("ALL");
        assertThat(container.getSecurityContext().getCapabilities().getAdd()).isEmpty();
        assertThat(job.getSpec()
                        .getTemplate()
                        .getSpec()
                        .getSecurityContext()
                        .getSeccompProfile()
                        .getType())
                .isEqualTo("RuntimeDefault");
        assertThat(container.getSecurityContext().getPrivileged()).isNull();
        assertThat(job.getSpec().getTemplate().getSpec().getSecurityContext().getRunAsNonRoot())
                .isNull();
    }

    @Test
    void environmentVariablesAreSortedAndSecretsAreReferencesOnly() {
        Job job = build(Map.of(
                "env", Map.of("B", "2", "A", "1"),
                "secretEnv", Map.of("S", "sec:key"),
                "command", List.of("run"),
                "args", List.of("x", "y")));

        Container container =
                job.getSpec().getTemplate().getSpec().getContainers().get(0);
        assertThat(container.getCommand()).containsExactly("run");
        assertThat(container.getArgs()).containsExactly("x", "y");
        assertThat(container.getEnv()).extracting("name").containsExactly("A", "B", "S");
        assertThat(container.getEnv().get(0).getValue()).isEqualTo("1");
        assertThat(container.getEnv().get(2).getValue()).isNull();
        assertThat(container.getEnv().get(2).getValueFrom().getSecretKeyRef().getName())
                .isEqualTo("sec");
        assertThat(container.getEnv().get(2).getValueFrom().getSecretKeyRef().getKey())
                .isEqualTo("key");
    }

    @Test
    void aKeptJobHasNoTtl() {
        assertThat(build(Map.of("cleanup", "never")).getSpec().getTtlSecondsAfterFinished())
                .isNull();
        assertThat(build(Map.of("cleanup", "on-success")).getSpec().getTtlSecondsAfterFinished())
                .isEqualTo(86_400);
    }
}
