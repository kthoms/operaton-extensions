/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.batch.v1.JobBuilder;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class DeadlineTest {

    private static Job createdAt(String timestamp) {
        return new JobBuilder()
                .withNewMetadata()
                .withNamespace("batch")
                .withName("operaton-1")
                .withCreationTimestamp(timestamp)
                .endMetadata()
                .build();
    }

    @Test
    void theBackstopIsCreationPlusActiveDeadlinePlusGrace() {
        Instant deadline = KubernetesJobWorker.deadline(createdAt("2026-12-17T10:00:00Z"), 900, Duration.ofMinutes(2));

        assertThat(deadline).isEqualTo(Instant.parse("2026-12-17T10:17:00Z"));
    }

    @Test
    void aZeroGraceEndsAtTheActiveDeadline() {
        assertThat(KubernetesJobWorker.deadline(createdAt("2026-12-17T10:00:00Z"), 1, Duration.ZERO))
                .isEqualTo(Instant.parse("2026-12-17T10:00:01Z"));
    }

    @Test
    void aMissingOrUnreadableCreationTimestampIsAnError() {
        assertThatThrownBy(() -> KubernetesJobWorker.deadline(createdAt(null), 1, Duration.ZERO))
                .isInstanceOf(KubernetesJobConnectorException.class)
                .hasMessage("Job batch/operaton-1 has no creation timestamp");
        assertThatThrownBy(() -> KubernetesJobWorker.deadline(createdAt("yesterday"), 1, Duration.ZERO))
                .isInstanceOf(KubernetesJobConnectorException.class)
                .hasMessage("Job batch/operaton-1 has an unreadable creation timestamp ('yesterday')");
    }
}
