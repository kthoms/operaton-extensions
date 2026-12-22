/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.fabric8.kubernetes.api.model.DeletionPropagation;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.LogWatch;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobRefusedException;
import java.io.IOException;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The cluster operations of the connector on one Kubernetes client: create a Job idempotently, read it, delete it
 * with foreground propagation, read the tail of its log. Every failure is a {@link KubernetesJobConnectorException}
 * that names the Job and the operation. Thread-safe; the client is shared and closed by its owner. Not API.
 */
public final class JobCluster {

    private static final int HTTP_CONFLICT = 409;
    private static final int HTTP_NOT_FOUND = 404;

    private final KubernetesClient client;
    private final ScheduledExecutorService scheduler;
    private final Duration requestTimeout;

    /**
     * @param client the Kubernetes client
     * @param scheduler runs the deadline of a log read
     * @param requestTimeout the deadline of one request, a log read included
     */
    public JobCluster(KubernetesClient client, ScheduledExecutorService scheduler, Duration requestTimeout) {
        this.client = client;
        this.scheduler = scheduler;
        this.requestTimeout = requestTimeout;
    }

    /** The outcome of {@link #createOrAdopt(Job)}. */
    public record Created(Job job, boolean adopted) {}

    /**
     * Creates the Job, or returns the Job of the same name when it exists already and belongs to the same activity
     * instance of the same engine (the step is being retried). A Job of the same name that belongs to another
     * activity instance or to another engine identity is never adopted: the call is refused (a retry cannot change
     * that). A Job that is being deleted fails the call, which is retried.
     */
    public Created createOrAdopt(Job desired) {
        String namespace = desired.getMetadata().getNamespace();
        String name = desired.getMetadata().getName();
        try {
            Job created = client.batch()
                    .v1()
                    .jobs()
                    .inNamespace(namespace)
                    .resource(desired)
                    .create();
            return new Created(created, false);
        } catch (KubernetesClientException e) {
            if (e.getCode() != HTTP_CONFLICT) {
                throw failure("create", namespace, name, e);
            }
        }
        Job existing = get(namespace, name)
                .orElseThrow(() -> new KubernetesJobConnectorException("Job " + namespace + "/" + name
                        + " exists according to the API server (409) but cannot be read; will be retried"));
        String expectedEngine = desired.getMetadata().getLabels().get(JobOrigin.ENGINE_LABEL);
        String actualEngine = existing.getMetadata().getLabels() == null
                ? null
                : existing.getMetadata().getLabels().get(JobOrigin.ENGINE_LABEL);
        if (!expectedEngine.equals(actualEngine)) {
            throw new KubernetesJobRefusedException("Job " + namespace + "/" + name
                    + " exists but belongs to another engine (label " + JobOrigin.ENGINE_LABEL + " is '"
                    + actualEngine + "', this engine is '" + expectedEngine
                    + "'); refusing to adopt it. Engines that share a namespace need different engine-id values");
        }
        String expected = desired.getMetadata().getAnnotations().get(JobOrigin.ACTIVITY_INSTANCE_ANNOTATION);
        String actual = existing.getMetadata().getAnnotations() == null
                ? null
                : existing.getMetadata().getAnnotations().get(JobOrigin.ACTIVITY_INSTANCE_ANNOTATION);
        if (!expected.equals(actual)) {
            throw new KubernetesJobRefusedException("Job " + namespace + "/" + name
                    + " exists but belongs to another activity instance (annotation "
                    + JobOrigin.ACTIVITY_INSTANCE_ANNOTATION + " is '" + actual + "', expected '" + expected
                    + "'); refusing to adopt it");
        }
        if (existing.getMetadata().getDeletionTimestamp() != null) {
            throw new KubernetesJobConnectorException("Job " + namespace + "/" + name
                    + " of this activity instance is still being deleted; will be retried");
        }
        return new Created(existing, true);
    }

    /** The Job, or empty when it does not exist. */
    public Optional<Job> get(String namespace, String name) {
        try {
            return Optional.ofNullable(client.batch()
                    .v1()
                    .jobs()
                    .inNamespace(namespace)
                    .withName(name)
                    .get());
        } catch (KubernetesClientException e) {
            if (e.getCode() == HTTP_NOT_FOUND) {
                return Optional.empty();
            }
            throw failure("read", namespace, name, e);
        }
    }

    /** Deletes the Job and, by foreground propagation, its pods. A Job that is gone already is not an error. */
    public void delete(String namespace, String name) {
        try {
            client.batch()
                    .v1()
                    .jobs()
                    .inNamespace(namespace)
                    .withName(name)
                    .withPropagationPolicy(DeletionPropagation.FOREGROUND)
                    .delete();
        } catch (KubernetesClientException e) {
            if (e.getCode() != HTTP_NOT_FOUND) {
                throw failure("delete", namespace, name, e);
            }
        }
    }

    /**
     * The last {@code chars} characters of the last {@code lines} lines of the log of the Job's newest pod, or empty
     * when the Job has no pod (yet). The read is bounded in bytes and by the request timeout.
     */
    public Optional<String> logTail(String namespace, String name, int lines, int chars) {
        try {
            Optional<Job> job = get(namespace, name);
            if (job.isEmpty()) {
                return Optional.empty();
            }
            String jobUid = job.get().getMetadata().getUid();
            List<Pod> pods = client.pods()
                    .inNamespace(namespace)
                    .withLabel("job-name", name)
                    .list()
                    .getItems();
            // a pod that merely carries the label is not the Job's: only a pod the Job controller owns is read
            Optional<Pod> newest = pods.stream()
                    .filter(pod -> pod.getMetadata().getOwnerReferences().stream()
                            .anyMatch(owner -> "Job".equals(owner.getKind()) && jobUid.equals(owner.getUid())))
                    .max(Comparator.comparing(pod -> pod.getMetadata().getCreationTimestamp() == null
                            ? ""
                            : pod.getMetadata().getCreationTimestamp()));
            if (newest.isEmpty()) {
                return Optional.empty();
            }
            String podName = newest.get().getMetadata().getName();
            String what = "pod " + namespace + "/" + podName + " of Job " + name;
            LogWatch watch = client.pods()
                    .inNamespace(namespace)
                    .withName(podName)
                    .inContainer(JobFactory.CONTAINER)
                    .tailingLines(lines)
                    .watchLog();
            ScheduledFuture<?> guard =
                    scheduler.schedule(watch::close, requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
            try {
                return Optional.of(LogTail.read(watch.getOutput(), chars, LogTail.MAX_READ_BYTES, what));
            } finally {
                guard.cancel(false);
                watch.close();
            }
        } catch (KubernetesClientException | IOException e) {
            throw new KubernetesJobConnectorException(
                    "Cannot read the log of Job " + namespace + "/" + name + ": " + e.getMessage(), e);
        }
    }

    private static KubernetesJobConnectorException failure(
            String operation, String namespace, String name, KubernetesClientException cause) {
        return new KubernetesJobConnectorException(
                "Cannot " + operation + " Job " + namespace + "/" + name + ": HTTP " + cause.getCode() + " "
                        + cause.getMessage(),
                cause);
    }
}
