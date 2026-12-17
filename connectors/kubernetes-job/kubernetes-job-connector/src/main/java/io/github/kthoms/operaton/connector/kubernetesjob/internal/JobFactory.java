/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.ContainerBuilder;
import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.api.model.EnvVarBuilder;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.batch.v1.JobBuilder;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Builds the Job of a call. Stateless. Not API. */
final class JobFactory {

    /** The name of the one container of the Job's pod. */
    static final String CONTAINER = "job";

    private JobFactory() {}

    static Job build(String name, JobRequest request, JobOrigin origin, KubernetesJobSettings settings) {
        Map<String, String> labels = Map.of(
                JobOrigin.MANAGED_BY_LABEL, JobOrigin.MANAGED_BY_VALUE, JobOrigin.ENGINE_LABEL, origin.engineId());
        Map<String, String> annotations = new TreeMap<>();
        annotations.put(JobOrigin.ACTIVITY_INSTANCE_ANNOTATION, origin.activityInstanceId());
        annotations.put(JobOrigin.PROCESS_INSTANCE_ANNOTATION, origin.processInstanceId());
        annotations.put(JobOrigin.EXTERNAL_TASK_ANNOTATION, origin.externalTaskId());

        Quantity cpu = request.cpuLimit();
        Quantity memory = request.memoryLimit();
        Map<String, Quantity> resources = Map.of("cpu", cpu, "memory", memory);

        ContainerBuilder container = new ContainerBuilder()
                .withName(CONTAINER)
                .withImage(request.image())
                .withEnv(env(request))
                .withNewResources()
                .withLimits(resources)
                .withRequests(resources)
                .endResources()
                .withNewSecurityContext()
                .withAllowPrivilegeEscalation(false)
                // no capability is needed by a batch container; root images such as busybox still run
                .withNewCapabilities()
                .withDrop("ALL")
                .endCapabilities()
                .endSecurityContext();
        if (request.command() != null) {
            container.withCommand(request.command());
        }
        if (request.args() != null) {
            container.withArgs(request.args());
        }
        Container built = container.build();

        JobBuilder job = new JobBuilder()
                .withNewMetadata()
                .withName(name)
                .withNamespace(request.namespace())
                .withLabels(labels)
                .withAnnotations(annotations)
                .endMetadata()
                .withNewSpec()
                .withBackoffLimit(request.backoffLimit())
                .withActiveDeadlineSeconds(request.activeDeadlineSeconds())
                .withNewTemplate()
                .withNewMetadata()
                .withLabels(labels)
                .endMetadata()
                .withNewSpec()
                .withRestartPolicy("Never")
                // a batch container has no business with the API server's credentials
                .withAutomountServiceAccountToken(false)
                .withNewSecurityContext()
                .withNewSeccompProfile()
                .withType("RuntimeDefault")
                .endSeccompProfile()
                .endSecurityContext()
                .withContainers(built)
                .endSpec()
                .endTemplate()
                .endSpec();
        if (request.cleanup() != JobRequest.Cleanup.NEVER) {
            job.editSpec()
                    .withTtlSecondsAfterFinished((int) Math.min(Integer.MAX_VALUE, settings.ttlAfterFinished()))
                    .endSpec();
        }
        return job.build();
    }

    private static List<EnvVar> env(JobRequest request) {
        List<EnvVar> env = new ArrayList<>();
        new TreeMap<>(request.env())
                .forEach((name, value) -> env.add(
                        new EnvVarBuilder().withName(name).withValue(value).build()));
        new TreeMap<>(request.secretEnv())
                .forEach((name, ref) -> env.add(new EnvVarBuilder()
                        .withName(name)
                        .withNewValueFrom()
                        .withNewSecretKeyRef()
                        .withName(ref.secret())
                        .withKey(ref.key())
                        .withOptional(false)
                        .endSecretKeyRef()
                        .endValueFrom()
                        .build()));
        return env;
    }
}
