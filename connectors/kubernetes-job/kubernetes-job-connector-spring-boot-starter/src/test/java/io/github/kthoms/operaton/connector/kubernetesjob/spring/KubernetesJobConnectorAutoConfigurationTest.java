/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorPlugin;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class KubernetesJobConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.kubernetes-job.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KubernetesJobConnectorAutoConfiguration.class));

    private static String[] valid() {
        return new String[] {
            P + "kubeconfig=/etc/operaton/kubeconfig",
            P + "context=prod",
            P + "topic=run-job",
            P + "allowed-namespaces=batch,reports",
            P + "default-namespace=reports",
            P + "allowed-images=registry\\.example\\.com/batch/.*,busybox:.*",
            P + "allowed-env-names=CUSTOMER_FILE,MODE",
            P + "allowed-secrets=db-credentials",
            P + "default-cpu-limit=250m",
            P + "max-cpu-limit=4",
            P + "default-memory-limit=256Mi",
            P + "max-memory-limit=4Gi",
            P + "default-active-deadline=PT30M",
            P + "max-active-deadline=PT2H",
            P + "max-backoff-limit=2",
            P + "job-name-prefix=nightly",
            P + "ttl-after-finished=PT12H",
            P + "wait-grace=PT5M",
            P + "lock-duration=PT45S",
            P + "poll-interval=PT3S",
            P + "resync-period=PT20S",
            P + "max-concurrent-jobs=7",
            P + "max-retries=5",
            P + "retry-timeout=PT10S",
            P + "request-timeout=PT15S",
            P + "connect-timeout=PT4S",
            P + "string-variable-limit=4000",
            P + "default-log-tail-lines=50",
            P + "max-log-tail-lines=500",
            P + "max-log-tail-chars=8000",
            P + "worker-id=node-1"
        };
    }

    @Test
    void bindsEveryPropertyAndRegistersThePlugin() {
        runner.withPropertyValues(valid()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(KubernetesJobConnectorPlugin.class);
            KubernetesJobConnectorProperties properties = context.getBean(KubernetesJobConnectorProperties.class);
            KubernetesJobSettings settings = properties.resolve();
            assertThat(settings.kubeconfig()).isEqualTo("/etc/operaton/kubeconfig");
            assertThat(settings.context()).isEqualTo("prod");
            assertThat(settings.topic()).isEqualTo("run-job");
            assertThat(settings.allowedNamespaces()).containsExactly("batch", "reports");
            assertThat(settings.defaultNamespace()).isEqualTo("reports");
            assertThat(settings.allowedImages()).hasSize(2);
            assertThat(settings.allowedEnvNames()).containsExactlyInAnyOrder("CUSTOMER_FILE", "MODE");
            assertThat(settings.allowedSecrets()).containsExactly("db-credentials");
            assertThat(settings.defaultCpuLimit().toString()).isEqualTo("250m");
            assertThat(settings.maxCpuLimit().toString()).isEqualTo("4");
            assertThat(settings.defaultMemoryLimit().toString()).isEqualTo("256Mi");
            assertThat(settings.maxMemoryLimit().toString()).isEqualTo("4Gi");
            assertThat(settings.defaultActiveDeadlineSeconds()).isEqualTo(1800);
            assertThat(settings.maxActiveDeadlineSeconds()).isEqualTo(7200);
            assertThat(settings.maxBackoffLimit()).isEqualTo(2);
            assertThat(settings.jobNamePrefix()).isEqualTo("nightly");
            assertThat(settings.ttlAfterFinished()).isEqualTo(43_200);
            assertThat(settings.waitGrace()).isEqualTo(Duration.ofMinutes(5));
            assertThat(settings.lockDuration()).isEqualTo(Duration.ofSeconds(45));
            assertThat(settings.pollInterval()).isEqualTo(Duration.ofSeconds(3));
            assertThat(settings.resyncPeriod()).isEqualTo(Duration.ofSeconds(20));
            assertThat(settings.maxConcurrentJobs()).isEqualTo(7);
            assertThat(settings.maxRetries()).isEqualTo(5);
            assertThat(settings.retryTimeout()).isEqualTo(Duration.ofSeconds(10));
            assertThat(settings.requestTimeout()).isEqualTo(Duration.ofSeconds(15));
            assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(4));
            assertThat(settings.stringVariableLimit()).isEqualTo(4000);
            assertThat(settings.defaultLogTailLines()).isEqualTo(50);
            assertThat(settings.maxLogTailLines()).isEqualTo(500);
            assertThat(settings.maxLogTailChars()).isEqualTo(8000);
            assertThat(settings.workerId()).isEqualTo("node-1");
        });
    }

    @Test
    void disabledRegistersNothing() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(KubernetesJobConnectorPlugin.class));
    }

    @Test
    void anExistingPluginBeanIsKept() {
        runner.withPropertyValues(valid())
                .withBean("own", KubernetesJobConnectorPlugin.class, KubernetesJobConnectorPlugin::new)
                .run(context -> assertThat(context)
                        .hasSingleBean(KubernetesJobConnectorPlugin.class)
                        .hasBean("own"));
    }

    @Test
    void refusesToStartWithoutNamespacesAndImages() {
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining(P + "allowed-namespaces is required"));
        runner.withPropertyValues(P + "allowed-namespaces=batch")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(P + "allowed-images is required"));
    }

    @Test
    void refusesToStartWithAStringVariableLimitOutsideTheBounds() {
        for (String limit : new String[] {"0", "4001"}) {
            runner.withPropertyValues(valid())
                    .withPropertyValues(P + "string-variable-limit=" + limit)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(P + "string-variable-limit is " + limit));
        }
    }
}
