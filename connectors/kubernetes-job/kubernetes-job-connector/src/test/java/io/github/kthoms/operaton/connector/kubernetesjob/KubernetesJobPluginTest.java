/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static io.github.kthoms.operaton.connector.kubernetesjob.Models.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** Lifecycle of the plugin: invalid configuration, one engine per plugin, close, an unreachable cluster. */
class KubernetesJobPluginTest extends AbstractClusterEngineTest {

    private static ProcessEngine build(KubernetesJobConnectorPlugin plugin) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setJdbcUrl("jdbc:h2:mem:plugin-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(plugin));
        return configuration.buildProcessEngine();
    }

    @Test
    void anInvalidConfigurationStopsTheEngineAndNamesTheProperty() {
        KubernetesJobConfig config = ClusterSupport.config();
        config.setStringVariableLimit(4001);

        assertThatThrownBy(() -> build(new KubernetesJobConnectorPlugin(config)))
                .hasStackTraceContaining(
                        "operaton.extensions.connector.kubernetes-job.string-variable-limit is 4001: it must be between 1 and 4000");
    }

    @Test
    void aMissingKubeconfigStopsTheEngine() {
        KubernetesJobConfig config = ClusterSupport.config();
        config.setKubeconfig("/nonexistent/kubeconfig.yaml");

        assertThatThrownBy(() -> build(new KubernetesJobConnectorPlugin(config)))
                .hasStackTraceContaining("operaton.extensions.connector.kubernetes-job.kubeconfig"
                        + " '/nonexistent/kubeconfig.yaml' does not exist or is not readable");
    }

    @Test
    void aPluginServesOneEngine() {
        assertThatThrownBy(() -> plugin().postProcessEngineBuild(engine))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("serves one engine already");
    }

    @Test
    void aPluginThatWasNotInitialisedHasNoSettingsAndNoWorker() {
        KubernetesJobConnectorPlugin fresh = new KubernetesJobConnectorPlugin(ClusterSupport.config());

        assertThatThrownBy(fresh::getSettings).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(fresh::getWorker).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> fresh.postProcessEngineBuild(engine))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not configured by a process engine configuration");
        assertThatCode(fresh::close).doesNotThrowAnyException();
    }

    @Test
    void closeIsIdempotentAndStopsTheWorker() {
        KubernetesJobConnectorPlugin own = new KubernetesJobConnectorPlugin(ClusterSupport.config());
        ProcessEngine second = build(own);
        try {
            assertThat(own.getWorker().workerId()).isEqualTo("test-worker");

            own.close();
            own.close();

            Models.deploy(second, "closed", null, text("image", ClusterSupport.IMAGE));
            ProcessInstance instance = second.getRuntimeService().startProcessInstanceByKey("closed");
            // the closed worker never locks the task: not now, and not after several of its poll intervals (300 ms)
            await().during(Duration.ofSeconds(3))
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> second.getExternalTaskService()
                                    .createExternalTaskQuery()
                                    .processInstanceId(instance.getId())
                                    .singleResult()
                                    .getWorkerId()
                            == null);
        } finally {
            second.close();
        }
    }

    @Test
    void aClusterCallThatFailsIsRetriedThenOpensAnIncident() {
        // the namespace is allowed but does not exist in the cluster: creating the Job fails with HTTP 404
        KubernetesJobConfig config = ClusterSupport.config();
        config.setAllowedNamespaces(List.of("batch", "missing"));
        config.setDefaultNamespace("batch");
        config.setMaxRetries(2);
        config.setWorkerId("retrying-worker");
        KubernetesJobConnectorPlugin retrying = new KubernetesJobConnectorPlugin(config);
        ProcessEngine second = build(retrying);
        try {
            Models.deploy(second, "retrying", null, text("image", ClusterSupport.IMAGE), text("namespace", "missing"));
            ProcessInstance instance = second.getRuntimeService().startProcessInstanceByKey("retrying");

            var incident = await().atMost(Duration.ofSeconds(60))
                    .until(
                            () -> second.getRuntimeService()
                                    .createIncidentQuery()
                                    .processInstanceId(instance.getId())
                                    .singleResult(),
                            found -> found != null);

            assertThat(incident.getIncidentMessage()).startsWith("Cannot create Job missing/operaton-");
            assertThat(incident.getIncidentMessage()).contains(": HTTP 404 ");
            ExternalTask task = second.getExternalTaskService()
                    .createExternalTaskQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            assertThat(task.getRetries()).isZero();
        } finally {
            retrying.close();
            second.close();
        }
    }

    @Test
    void anUnreachableClusterStopsTheEngineAtStartupAndNamesTheNamespace() throws IOException {
        Path kubeconfig = Files.createTempFile("unreachable-kubeconfig", ".yaml");
        try {
            Files.writeString(kubeconfig, """
                    apiVersion: v1
                    kind: Config
                    clusters:
                    - name: nowhere
                      cluster:
                        server: http://127.0.0.1:1
                    users:
                    - name: nobody
                      user: {}
                    contexts:
                    - name: unreachable
                      context:
                        cluster: nowhere
                        user: nobody
                    current-context: unreachable
                    """);
            KubernetesJobConfig config = ClusterSupport.config();
            config.setKubeconfig(kubeconfig.toString());
            config.setConnectTimeout(Duration.ofSeconds(1));
            config.setRequestTimeout(Duration.ofSeconds(1));

            assertThatThrownBy(() -> build(new KubernetesJobConnectorPlugin(config)))
                    .hasStackTraceContaining("Cannot watch the Jobs of namespace 'batch': is the cluster reachable");
        } finally {
            Files.delete(kubeconfig);
        }
    }
}
