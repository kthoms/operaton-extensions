/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static io.github.kthoms.operaton.connector.kubernetesjob.Models.list;
import static io.github.kthoms.operaton.connector.kubernetesjob.Models.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.ClusterClients;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.KubernetesJobWorker;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * Retry idempotency: a node that dies while its Job runs loses its in-memory state only. Another node takes the task
 * over when the lock expires and waits for the Job of the same name: no second Job is started.
 */
class KubernetesJobRestartTest extends AbstractClusterEngineTest {

    @Test
    void aNodeThatTakesOverAdoptsTheRunningJobInsteadOfStartingASecondOne() {
        Models.deploy(
                engine,
                "restart",
                null,
                text("image", ClusterSupport.IMAGE),
                list("command", "sh", "-c"),
                list("args", "sleep 8; echo finished-after-takeover"));
        ProcessInstance instance = start("restart");
        Job running = await().atMost(WAIT)
                .until(() -> ClusterSupport.jobs().stream().findFirst().orElse(null), job -> job != null);
        String uid = running.getMetadata().getUid();

        // the first node dies: its worker stops, nothing is cleaned up, its lock stays until it expires
        plugin().getWorker().close();
        ExternalTask locked = engine.getExternalTaskService()
                .createExternalTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(locked.getWorkerId()).isEqualTo("test-worker");

        KubernetesJobConfig config = ClusterSupport.config();
        config.setWorkerId("second-node");
        KubernetesJobSettings settings = config.resolve();
        try (KubernetesClient client = ClusterClients.create(settings);
                KubernetesJobWorker second = new KubernetesJobWorker(engine, client, settings)) {
            second.start();

            await().atMost(WAIT).pollInterval(Duration.ofMillis(300)).until(() -> second.trackedJobs() == 1);
            assertThat(ClusterSupport.jobs()).hasSize(1);
            assertThat(ClusterSupport.jobs().get(0).getMetadata().getUid()).isEqualTo(uid);
            assertThat(awaitEnd(instance)).isEqualTo("done");
        }

        assertThat(historic(instance, "kubernetesJobName"))
                .isEqualTo(running.getMetadata().getName());
        assertThat(historic(instance, "kubernetesJobStatus")).isEqualTo("SUCCEEDED");
        assertThat(historic(instance, "kubernetesJobLogTail")).isEqualTo("finished-after-takeover\n");
        await().atMost(WAIT).until(() -> ClusterSupport.jobs().isEmpty());
    }
}
