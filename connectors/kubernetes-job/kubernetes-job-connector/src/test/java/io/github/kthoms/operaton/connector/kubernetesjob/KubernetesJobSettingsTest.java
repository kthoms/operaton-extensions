/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class KubernetesJobSettingsTest {

    private static KubernetesJobConfig valid() {
        KubernetesJobConfig config = new KubernetesJobConfig();
        config.setAllowedNamespaces(List.of("batch"));
        config.setAllowedImages(List.of("registry\\.example\\.com/.*"));
        return config;
    }

    private static KubernetesJobConfig valid(Consumer<KubernetesJobConfig> change) {
        KubernetesJobConfig config = valid();
        change.accept(config);
        return config;
    }

    private static void refused(KubernetesJobConfig config, String message) {
        assertThatThrownBy(config::resolve)
                .isInstanceOf(KubernetesJobConnectorException.class)
                .hasMessageStartingWith("operaton.extensions.connector.kubernetes-job.")
                .hasMessageContaining(message);
    }

    @Test
    void theDefaultsAreSecureAndDocumented() {
        KubernetesJobSettings settings = valid().resolve();

        assertThat(settings.topic()).isEqualTo("kubernetes-job");
        assertThat(settings.defaultNamespace()).isEqualTo("batch");
        assertThat(settings.allowedEnvNames()).isEmpty();
        assertThat(settings.allowedSecrets()).isEmpty();
        assertThat(settings.defaultCpuLimit().toString()).isEqualTo("500m");
        assertThat(settings.maxCpuLimit().toString()).isEqualTo("2");
        assertThat(settings.defaultMemoryLimit().toString()).isEqualTo("512Mi");
        assertThat(settings.maxMemoryLimit().toString()).isEqualTo("2Gi");
        assertThat(settings.defaultActiveDeadlineSeconds()).isEqualTo(3600);
        assertThat(settings.maxActiveDeadlineSeconds()).isEqualTo(21_600);
        assertThat(settings.maxBackoffLimit()).isEqualTo(3);
        assertThat(settings.jobNamePrefix()).isEqualTo("operaton");
        assertThat(settings.ttlAfterFinished()).isEqualTo(86_400);
        assertThat(settings.stringVariableLimit()).isEqualTo(2000);
        assertThat(settings.kubeconfig()).isNull();
    }

    @Test
    void namespacesAndImagesAreRequired() {
        refused(new KubernetesJobConfig(), "allowed-namespaces is required");
        refused(valid(c -> c.setAllowedImages(List.of())), "allowed-images is required");
        refused(valid(c -> c.setAllowedImages(List.of(" "))), "allowed-images contains a blank entry");
    }

    @Test
    void theDefaultNamespaceMustBeAllowedAndIsRequiredAmongSeveral() {
        refused(
                valid(c -> c.setAllowedNamespaces(List.of("a", "b"))),
                "default-namespace is required when 2 namespaces");
        refused(
                valid(c -> {
                    c.setAllowedNamespaces(List.of("a", "b"));
                    c.setDefaultNamespace("c");
                }),
                "default-namespace 'c' is not one of allowed-namespaces");
        assertThat(valid(c -> {
                            c.setAllowedNamespaces(List.of("a", "b"));
                            c.setDefaultNamespace("b");
                        })
                        .resolve()
                        .defaultNamespace())
                .isEqualTo("b");
    }

    @Test
    void invalidNamesAndPatternsAreRefusedWithTheProperty() {
        refused(
                valid(c -> c.setAllowedNamespaces(List.of("Batch"))),
                "allowed-namespaces 'Batch' is not a valid Kubernetes name");
        refused(
                valid(c -> c.setAllowedImages(List.of("(unclosed"))),
                "allowed-images: '(unclosed' is not a regular expression");
        refused(
                valid(c -> c.setAllowedEnvNames(List.of("1BAD="))),
                "allowed-env-names '1BAD=' is not a valid environment variable name");
        refused(
                valid(c -> c.setAllowedSecrets(List.of("Upper"))),
                "allowed-secrets 'Upper' is not a valid Kubernetes name");
        refused(valid(c -> c.setJobNamePrefix("Not_Valid")), "job-name-prefix 'Not_Valid' must be a DNS label");
        refused(valid(c -> c.setJobNamePrefix("a".repeat(21))), "job-name-prefix");
        refused(valid(c -> c.setKubeconfig(" ")), "kubeconfig is blank");
    }

    @Test
    void quantitiesMustParseBePositiveAndTheDefaultMustNotExceedTheMaximum() {
        refused(valid(c -> c.setMaxCpuLimit("lots")), "max-cpu-limit 'lots' is not a Kubernetes quantity");
        refused(valid(c -> c.setDefaultMemoryLimit("0")), "default-memory-limit '0' must be greater than zero");
        refused(valid(c -> c.setDefaultCpuLimit("3")), "default-cpu-limit '3' is above max-cpu-limit ('2')");
        refused(
                valid(c -> c.setDefaultMemoryLimit("3Gi")),
                "default-memory-limit '3Gi' is above max-memory-limit ('2Gi')");
        assertThat(valid(c -> c.setDefaultCpuLimit("2"))
                        .resolve()
                        .defaultCpuLimit()
                        .toString())
                .isEqualTo("2");
    }

    @Test
    void deadlinesMustBePositiveWholeSecondsAndTheDefaultMustNotExceedTheMaximum() {
        refused(valid(c -> c.setDefaultActiveDeadline(Duration.ZERO)), "default-active-deadline is PT0S");
        refused(valid(c -> c.setMaxActiveDeadline(Duration.ofMillis(1500))), "max-active-deadline is PT1.5S");
        refused(
                valid(c -> c.setDefaultActiveDeadline(Duration.ofHours(7))),
                "default-active-deadline is 25200 seconds, above max-active-deadline (21600 seconds)");
        assertThat(valid(c -> c.setDefaultActiveDeadline(Duration.ofHours(6)))
                        .resolve()
                        .defaultActiveDeadlineSeconds())
                .isEqualTo(21_600);
    }

    @ParameterizedTest
    @CsvSource({"0,false", "1,true", "2000,true", "4000,true", "4001,false", "-1,false"})
    void theStringVariableLimitAcceptsOneToFourThousand(int limit, boolean accepted) {
        KubernetesJobConfig config = valid(c -> c.setStringVariableLimit(limit));
        if (accepted) {
            assertThat(config.resolve().stringVariableLimit()).isEqualTo(limit);
        } else {
            refused(config, "string-variable-limit is " + limit + ": it must be between 1 and 4000");
        }
    }

    @Test
    void theEngineIdentityIsAKubernetesLabelValueOrUnset() {
        assertThat(valid().resolve().engineId()).isNull();
        assertThat(valid(c -> c.setEngineId("billing-engine")).resolve().engineId())
                .isEqualTo("billing-engine");
        refused(valid(c -> c.setEngineId("bad id")), "engine-id 'bad id' is not a valid Kubernetes label value");
        refused(valid(c -> c.setEngineId("a".repeat(64))), "engine-id");
        refused(valid(c -> c.setEngineId(" ")), "engine-id is blank");
    }

    @Test
    void aFinishedJobOutlivesTheLockOfItsHolder() {
        refused(
                valid(c -> {
                    c.setLockDuration(Duration.ofMinutes(10));
                    c.setTtlAfterFinished(Duration.ofMinutes(19));
                }),
                "ttl-after-finished is 1140 seconds, below twice lock-duration (PT10M)");
        assertThat(valid(c -> {
                            c.setLockDuration(Duration.ofMinutes(10));
                            c.setTtlAfterFinished(Duration.ofMinutes(20));
                        })
                        .resolve()
                        .ttlAfterFinished())
                .isEqualTo(1200);
    }

    @Test
    void aNullListIsTreatedAsEmptySoTheMessageNamesTheProperty() {
        refused(valid(c -> c.setAllowedImages(null)), "allowed-images is required");
        refused(valid(c -> c.setAllowedNamespaces(null)), "allowed-namespaces is required");
        assertThat(valid(c -> c.setAllowedEnvNames(null)).resolve().allowedEnvNames())
                .isEmpty();
    }

    @Test
    void theLogCanBeSwitchedOffForTheWholeDeployment() {
        KubernetesJobSettings off = valid(c -> {
                    c.setMaxLogTailLines(0);
                    c.setDefaultLogTailLines(0);
                })
                .resolve();

        assertThat(off.maxLogTailLines()).isZero();
        assertThat(off.defaultLogTailLines()).isZero();
        // a default above the maximum is still refused: no silent clamping
        refused(valid(c -> c.setMaxLogTailLines(0)), "default-log-tail-lines is 100");
    }

    @Test
    void numbersAndTimingsAreBounded() {
        refused(valid(c -> c.setMaxBackoffLimit(101)), "max-backoff-limit is 101");
        refused(valid(c -> c.setMaxConcurrentJobs(0)), "max-concurrent-jobs is 0");
        refused(valid(c -> c.setMaxRetries(-1)), "max-retries is -1");
        refused(valid(c -> c.setLockDuration(Duration.ofSeconds(1))), "lock-duration is PT1S");
        refused(valid(c -> c.setResyncPeriod(Duration.ZERO)), "resync-period is PT0S");
        refused(valid(c -> c.setRequestTimeout(Duration.ofMillis(10))), "request-timeout is PT0.01S");
        refused(valid(c -> c.setMaxLogTailLines(-1)), "max-log-tail-lines is -1");
        refused(valid(c -> c.setDefaultLogTailLines(2000)), "default-log-tail-lines is 2000");
        refused(valid(c -> c.setDefaultLogTailLines(-1)), "default-log-tail-lines is -1");
        refused(
                valid(c -> c.setMaxLogTailChars(1999)),
                "max-log-tail-chars is 1999, below string-variable-limit (2000)");
    }
}
