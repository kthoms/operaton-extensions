/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.github.kthoms.operaton.connector.kubernetesjob.ClusterSupport;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobNames;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobRefusedException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The cluster operations against a real cluster: idempotent create, adoption, delete, log. */
class JobClusterTest {

    private static final KubernetesJobSettings SETTINGS =
            ClusterSupport.config().resolve();
    private static ScheduledExecutorService scheduler;
    private static JobCluster cluster;

    @BeforeAll
    static void setUp() {
        scheduler = Executors.newSingleThreadScheduledExecutor();
        cluster = new JobCluster(ClusterSupport.client(), scheduler, Duration.ofSeconds(30));
    }

    @AfterAll
    static void tearDown() {
        scheduler.shutdownNow();
    }

    @BeforeEach
    void clean() {
        ClusterSupport.deleteAllJobs();
    }

    private static Job desired(String activityInstanceId, String script) {
        return desired("engine-a", activityInstanceId, script);
    }

    private static Job desired(String engineId, String activityInstanceId, String script) {
        JobRequest request = JobRequest.parse(
                Map.of("image", ClusterSupport.IMAGE, "command", List.of("sh", "-c"), "args", List.of(script)),
                SETTINGS);
        return JobFactory.build(
                KubernetesJobNames.jobName("operaton", engineId, activityInstanceId),
                request,
                new JobOrigin(engineId, "pi", activityInstanceId, "task-1"),
                SETTINGS);
    }

    @Test
    void creatingTheJobOfAnActivityInstanceTwiceStartsOneJob() {
        JobCluster.Created first = cluster.createOrAdopt(desired("run:1", "sleep 60"));
        JobCluster.Created again = cluster.createOrAdopt(desired("run:1", "sleep 60"));

        assertThat(first.adopted()).isFalse();
        assertThat(again.adopted()).isTrue();
        assertThat(again.job().getMetadata().getUid())
                .isEqualTo(first.job().getMetadata().getUid());
        assertThat(ClusterSupport.jobs()).hasSize(1);
    }

    @Test
    void anotherActivityInstanceGetsItsOwnJob() {
        cluster.createOrAdopt(desired("run:1", "sleep 60"));
        cluster.createOrAdopt(desired("run:2", "sleep 60"));

        assertThat(ClusterSupport.jobs()).hasSize(2);
    }

    @Test
    void aJobOfTheSameNameThatBelongsToAnotherActivityInstanceIsNotAdopted() {
        Job other = desired("run:1", "sleep 60");
        cluster.createOrAdopt(other);
        Job collision = desired("run:2", "sleep 60");
        collision.getMetadata().setName(other.getMetadata().getName());

        assertThatThrownBy(() -> cluster.createOrAdopt(collision))
                .isInstanceOf(KubernetesJobRefusedException.class)
                .hasMessageContaining("batch/" + other.getMetadata().getName())
                .hasMessageContaining("belongs to another activity instance")
                .hasMessageContaining("is 'run:1', expected 'run:2'");
    }

    @Test
    void aJobOfTheSameNameThatCarriesAnotherEngineIdentityIsNotAdoptedEvenForTheSameActivityInstance() {
        Job ofEngineA = desired("engine-a", "run:1", "sleep 60");
        cluster.createOrAdopt(ofEngineA);
        // engine B has the same activity instance id (separate databases hand out the same ids), and is forced onto
        // the name of A's Job to prove the adoption check on its own
        Job ofEngineB = desired("engine-b", "run:1", "sleep 60");
        ofEngineB.getMetadata().setName(ofEngineA.getMetadata().getName());

        assertThatThrownBy(() -> cluster.createOrAdopt(ofEngineB))
                .isInstanceOf(KubernetesJobRefusedException.class)
                .hasMessageContaining("belongs to another engine")
                .hasMessageContaining("is 'engine-a', this engine is 'engine-b'")
                .hasMessageContaining("engine-id");
        assertThat(ClusterSupport.jobs()).hasSize(1);
    }

    @Test
    void twoEnginesWithTheSameActivityInstanceIdGetTheirOwnJobs() {
        Job a = cluster.createOrAdopt(desired("engine-a", "run:1", "sleep 60")).job();
        Job b = cluster.createOrAdopt(desired("engine-b", "run:1", "sleep 60")).job();

        assertThat(b.getMetadata().getName()).isNotEqualTo(a.getMetadata().getName());
        assertThat(ClusterSupport.jobs()).hasSize(2);
    }

    @Test
    void deletingRemovesTheJobAndItsPodsAndTolerates404() {
        Job job = cluster.createOrAdopt(desired("run:1", "sleep 60")).job();
        String name = job.getMetadata().getName();
        await().atMost(Duration.ofSeconds(60))
                .until(() -> !ClusterSupport.client()
                        .pods()
                        .inNamespace("batch")
                        .withLabel("job-name", name)
                        .list()
                        .getItems()
                        .isEmpty());

        cluster.delete("batch", name);

        await().atMost(Duration.ofSeconds(60))
                .until(() -> cluster.get("batch", name).isEmpty());
        await().atMost(Duration.ofSeconds(60))
                .until(() -> ClusterSupport.client()
                        .pods()
                        .inNamespace("batch")
                        .withLabel("job-name", name)
                        .list()
                        .getItems()
                        .isEmpty());
        cluster.delete("batch", name);
    }

    @Test
    void aJobWithoutPodsHasNoLogTailAndAMissingJobIsEmpty() {
        assertThat(cluster.get("batch", "operaton-does-not-exist")).isEmpty();
        assertThat(cluster.logTail("batch", "operaton-does-not-exist", 10, 100)).isEmpty();
    }

    @Test
    void theLogTailOfARunningJobIsReadable() {
        Job job = cluster.createOrAdopt(desired("run:1", "echo first; echo second; sleep 60"))
                .job();
        String name = job.getMetadata().getName();

        String tail = await().atMost(Duration.ofSeconds(90))
                .pollInterval(Duration.ofSeconds(1))
                .ignoreExceptions()
                .until(() -> cluster.logTail("batch", name, 10, 100).orElse(""), text -> text.contains("second"));

        assertThat(tail).isEqualTo("first\nsecond\n");
    }
}
