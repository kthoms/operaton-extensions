/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static io.github.kthoms.operaton.connector.kubernetesjob.Models.list;
import static io.github.kthoms.operaton.connector.kubernetesjob.Models.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.ClusterClients;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.KubernetesJobWorker;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.externaltask.LockedExternalTask;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.slf4j.LoggerFactory;

/**
 * The paths of the worker that a Job that ends normally never reaches, on the real cluster and the embedded engine:
 * the client-side timeout backstop (a Job that Kubernetes itself no longer limits) and the two ways the lock of a
 * waiting task is lost.
 */
class KubernetesJobBackstopTest extends AbstractClusterEngineTest {

    private static final String TOPIC_WORKER = "backstop-worker";

    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final Logger workerLogger = (Logger) LoggerFactory.getLogger(KubernetesJobWorker.class);
    private Level before;

    @BeforeEach
    void captureLogAndStopThePluginsWorker() {
        // only the worker of the test serves the topic, and no task of another test is left for it to pick up
        plugin().getWorker().close();
        cancelRunningInstances();
        before = workerLogger.getLevel();
        workerLogger.setLevel(Level.WARN);
        log.start();
        workerLogger.addAppender(log);
    }

    @AfterEach
    void releaseLog() {
        cancelRunningInstances();
        workerLogger.detachAppender(log);
        workerLogger.setLevel(before);
        log.stop();
    }

    private static KubernetesJobSettings settings(Duration waitGrace, int maxConcurrentJobs) {
        KubernetesJobConfig config = ClusterSupport.config();
        config.setWorkerId(TOPIC_WORKER);
        config.setWaitGrace(waitGrace);
        config.setMaxConcurrentJobs(maxConcurrentJobs);
        return config.resolve();
    }

    private static Job awaitJob() {
        return await().atMost(WAIT)
                .until(() -> ClusterSupport.jobs().stream().findFirst().orElse(null), job -> job != null);
    }

    private List<String> logged() {
        return log.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());
    }

    @Test
    void aJobThatKubernetesNoLongerLimitsIsGivenUpAfterItsDeadlinePlusGraceAndDeleted() {
        Models.deploy(
                engine,
                "backstop",
                "KUBERNETES_JOB_FAILED",
                text("image", ClusterSupport.IMAGE),
                list("command", "sh", "-c"),
                list("args", "sleep 300"),
                text("onFailure", "bpmn-error"),
                text("activeDeadlineSeconds", "3"),
                // cleanup=never: only the timeout deletes the Job it gave up on
                text("cleanup", "never"));
        KubernetesJobSettings settings = settings(Duration.ofSeconds(2), 4);
        try (KubernetesClient client = ClusterClients.create(settings);
                KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings)) {
            worker.start();
            ProcessInstance instance = start("backstop");
            Job job = awaitJob();
            // a suspended Job stops the clock of its active deadline: Kubernetes never fails it, the connector must
            // the Job controller updates the Job at the same time: an edit that lost that race (HTTP 409) is repeated
            await().atMost(Duration.ofSeconds(30))
                    .pollInterval(Duration.ofMillis(100))
                    .ignoreExceptions()
                    .until(() -> {
                        ClusterSupport.client()
                                .batch()
                                .v1()
                                .jobs()
                                .inNamespace(ClusterSupport.BATCH)
                                .withName(job.getMetadata().getName())
                                .edit(j -> {
                                    j.getSpec().setSuspend(true);
                                    return j;
                                });
                        return true;
                    });

            assertThat(awaitEnd(instance)).isEqualTo("failed");
            assertThat(historic(instance, "kubernetesJobStatus")).isEqualTo("FAILED");
            assertThat(historic(instance, "kubernetesJobReason")).isEqualTo("Timeout");
            String message = (String) historic(instance, "kubernetesJobMessage");
            assertThat(message)
                    .startsWith("Job batch/" + job.getMetadata().getName() + " was still running at ")
                    .endsWith("PT2S after its active deadline of 3 seconds");
            await().atMost(WAIT).until(() -> ClusterSupport.jobs().isEmpty());
            assertThat(worker.trackedJobs()).isZero();
        }
    }

    @Test
    void aTaskThatAnotherWorkerLockedIsNotWaitedForAnyMoreAndItsJobIsKept() {
        Models.deploy(
                engine,
                "stolen",
                null,
                text("image", ClusterSupport.IMAGE),
                list("command", "sh", "-c"),
                list("args", "sleep 300"));
        KubernetesJobSettings settings = settings(Duration.ofMinutes(2), 4);
        try (KubernetesClient client = ClusterClients.create(settings);
                KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings)) {
            worker.start();
            ProcessInstance instance = start("stolen");
            Job job = awaitJob();
            await().atMost(WAIT).until(() -> worker.trackedJobs() == 1);
            ExternalTask task = engine.getExternalTaskService()
                    .createExternalTaskQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();

            // another node takes the task over: unlock, and lock it before the first worker fetches it again
            String thief = "thief-node";
            await().atMost(WAIT).pollInterval(Duration.ofMillis(50)).until(() -> {
                engine.getExternalTaskService().unlock(task.getId());
                List<LockedExternalTask> got = engine.getExternalTaskService()
                        .fetchAndLock(1, thief)
                        .topic("kubernetes-job", 600_000)
                        .execute();
                return !got.isEmpty();
            });

            await().atMost(WAIT).until(() -> worker.trackedJobs() == 0);
            assertThat(logged())
                    .anySatisfy(m -> assertThat(m)
                            .contains("Task " + task.getId() + " is locked by worker " + thief)
                            .contains("no longer waiting for Job batch/"
                                    + job.getMetadata().getName()));
            // the Job belongs to the node that owns the task now: it stays
            assertThat(ClusterSupport.jobs())
                    .extracting(j -> j.getMetadata().getUid())
                    .containsExactly(job.getMetadata().getUid());
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceId(instance.getId())
                            .count())
                    .isEqualTo(1);
            assertThat(engine.getExternalTaskService()
                            .createExternalTaskQuery()
                            .externalTaskId(task.getId())
                            .singleResult()
                            .getWorkerId())
                    .isEqualTo(thief);
        }
    }

    @Test
    void aLockThatCannotBeExtendedForNowIsRetriedAndTheJobIsStillWaitedFor() {
        Models.deploy(
                engine,
                "hiccup",
                null,
                text("image", ClusterSupport.IMAGE),
                list("command", "sh", "-c"),
                list("args", "sleep 10; echo finished"));
        // one slot only: while the Job is tracked the worker does not fetch the unlocked task again by itself
        KubernetesJobSettings settings = settings(Duration.ofMinutes(2), 1);
        try (KubernetesClient client = ClusterClients.create(settings);
                KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings)) {
            worker.start();
            ProcessInstance instance = start("hiccup");
            Job job = awaitJob();
            await().atMost(WAIT).until(() -> worker.trackedJobs() == 1);
            ExternalTask task = engine.getExternalTaskService()
                    .createExternalTaskQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();

            // the lock disappears without anybody else taking the task: extendLock fails, the task is still ours
            engine.getExternalTaskService().unlock(task.getId());

            await().atMost(WAIT)
                    .untilAsserted(() -> assertThat(logged())
                            .anySatisfy(m -> assertThat(m)
                                    .startsWith("The lock of task " + task.getId()
                                            + " could not be extended; trying again")));
            assertThat(worker.trackedJobs()).isEqualTo(1);
            assertThat(ClusterSupport.jobs()).hasSize(1);
            assertThat(logged())
                    .noneMatch(m -> m.startsWith("Task " + task.getId() + " no longer exists")
                            || m.startsWith("Task " + task.getId() + " is locked by worker"));

            // the lock comes back (the engine hiccup is over): the worker finishes the step it still waited for
            await().atMost(WAIT)
                    .pollInterval(Duration.ofMillis(200))
                    .until(() -> !engine.getExternalTaskService()
                            .fetchAndLock(1, TOPIC_WORKER)
                            .topic("kubernetes-job", 600_000)
                            .execute()
                            .isEmpty());
            assertThat(awaitEnd(instance)).isEqualTo("done");
            assertThat(historic(instance, "kubernetesJobName"))
                    .isEqualTo(job.getMetadata().getName());
            assertThat(historic(instance, "kubernetesJobStatus")).isEqualTo("SUCCEEDED");
            assertThat(historic(instance, "kubernetesJobLogTail")).isEqualTo("finished\n");
        }
    }
}
