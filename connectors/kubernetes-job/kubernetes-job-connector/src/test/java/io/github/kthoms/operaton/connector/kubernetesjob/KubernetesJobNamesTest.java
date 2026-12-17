/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class KubernetesJobNamesTest {

    @Test
    void theNameOfAnActivityInstanceIsStable() {
        String id = "run:2f8e7a52-8c0e-11ef-9a0e-0242ac120002";

        assertThat(KubernetesJobNames.jobName("operaton", "default", id))
                .isEqualTo(KubernetesJobNames.jobName("operaton", "default", id));
        assertThat(KubernetesJobNames.jobName("operaton", "default", id)).matches("operaton-[0-9a-f]{24}");
    }

    @Test
    void differentActivityInstancesGetDifferentNamesThatAreValidDnsLabels() {
        var names = IntStream.range(0, 2000)
                .mapToObj(i -> KubernetesJobNames.jobName(
                        "nightly", "default", UUID.randomUUID().toString()))
                .toList();

        assertThat(names).doesNotHaveDuplicates();
        assertThat(names)
                .allSatisfy(
                        name -> assertThat(name).matches("nightly-[0-9a-f]{24}").hasSizeLessThanOrEqualTo(63));
    }

    @Test
    void theSameActivityInstanceIdOfTwoEnginesGetsTwoNames() {
        String id = "run:1";

        assertThat(KubernetesJobNames.jobName("operaton", "engine-a", id))
                .isNotEqualTo(KubernetesJobNames.jobName("operaton", "engine-b", id));
    }

    @Test
    void labelValuesFollowTheKubernetesRule() {
        assertThat(KubernetesJobNames.isLabelValue("default")).isTrue();
        assertThat(KubernetesJobNames.isLabelValue("Engine_1.a-b")).isTrue();
        assertThat(KubernetesJobNames.isLabelValue("a".repeat(63))).isTrue();
        assertThat(KubernetesJobNames.isLabelValue("a".repeat(64))).isFalse();
        assertThat(KubernetesJobNames.isLabelValue("-a")).isFalse();
        assertThat(KubernetesJobNames.isLabelValue("a-")).isFalse();
        assertThat(KubernetesJobNames.isLabelValue("a b")).isFalse();
        assertThat(KubernetesJobNames.isLabelValue("")).isFalse();
        assertThat(KubernetesJobNames.isLabelValue(null)).isFalse();
    }

    @Test
    void aMissingActivityInstanceIdIsAnError() {
        assertThatThrownBy(() -> KubernetesJobNames.jobName("operaton", "default", null))
                .isInstanceOf(KubernetesJobConnectorException.class)
                .hasMessageContaining("no activity instance id");
        assertThatThrownBy(() -> KubernetesJobNames.jobName("operaton", "default", " "))
                .isInstanceOf(KubernetesJobConnectorException.class);
    }

    @Test
    void environmentNamesFollowTheKubernetesRule() {
        assertThat(KubernetesJobNames.isEnvName("CUSTOMER_FILE")).isTrue();
        assertThat(KubernetesJobNames.isEnvName("a.b-c_d")).isTrue();
        assertThat(KubernetesJobNames.isEnvName("1ABC")).isFalse();
        assertThat(KubernetesJobNames.isEnvName("A=B")).isFalse();
        assertThat(KubernetesJobNames.isEnvName("")).isFalse();
        assertThat(KubernetesJobNames.isEnvName(null)).isFalse();
    }
}
