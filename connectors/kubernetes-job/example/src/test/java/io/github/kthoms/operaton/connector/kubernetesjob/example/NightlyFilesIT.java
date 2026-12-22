/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.k3s.K3sContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Runs the customer file process end to end: PostgreSQL and a real k3s cluster via Testcontainers. The Job runs in the
 * cluster, the process waits at the external task, and the effect is asserted on the cluster itself.
 */
@SpringBootTest
@Testcontainers
class NightlyFilesIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static K3sContainer k3s = new K3sContainer(DockerImageName.parse("rancher/k3s:v1.33.5-k3s1"));

    static {
        // Test cluster only, for small CI and developer disks: a Docker host with less than 5 % free disk would taint
        // the node with disk-pressure and every pod would stay Pending. Never set this on a real cluster.
        k3s.withCommand(
                "server",
                "--disable=traefik",
                "--disable=metrics-server",
                "--tls-san=" + k3s.getHost(),
                "--kubelet-arg=eviction-hard=imagefs.available<1%,nodefs.available<1%,nodefs.inodesFree<1%");
    }

    private static final Path KUBECONFIG = kubeconfigFile();

    private static Path kubeconfigFile() {
        try {
            return Files.createTempFile("k3s-kubeconfig", ".yaml");
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create the kubeconfig file of the test cluster", e);
        }
    }

    @DynamicPropertySource
    static void cluster(DynamicPropertyRegistry registry) throws IOException {
        Files.writeString(KUBECONFIG, k3s.getKubeConfigYaml());
        registry.add("operaton.extensions.connector.kubernetes-job.kubeconfig", KUBECONFIG::toString);
    }

    @AfterAll
    static void deleteKubeconfig() throws IOException {
        Files.deleteIfExists(KUBECONFIG);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private HistoricProcessInstance awaitFinished(ProcessInstance instance) {
        return await().atMost(Duration.ofMinutes(3))
                .pollInterval(Duration.ofMillis(500))
                .until(
                        () -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .singleResult(),
                        finished -> finished != null);
    }

    private Object variable(ProcessInstance instance, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private KubernetesClient admin() {
        return new KubernetesClientBuilder()
                .withConfig(Config.fromKubeconfig(k3s.getKubeConfigYaml()))
                .build();
    }

    @Test
    void aProcessedFileEndsTheProcessAndLeavesNoJobInTheCluster() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "customer-file-processing", Map.of("customerFile", "customers-2026-12-17.csv"));

        assertThat(awaitFinished(instance).getEndActivityId()).isEqualTo("fileProcessed");
        assertThat(variable(instance, "kubernetesJobStatus")).isEqualTo("SUCCEEDED");
        assertThat(variable(instance, "kubernetesJobLogTail"))
                .isEqualTo("processed customers-2026-12-17.csv: 3 records\n");
        try (KubernetesClient admin = admin()) {
            await().atMost(Duration.ofMinutes(1))
                    .until(() -> admin.batch()
                            .v1()
                            .jobs()
                            .inNamespace("default")
                            .list()
                            .getItems()
                            .isEmpty());
        }
    }

    @Test
    void aFileThatCannotBeProcessedGoesToReviewWithTheEndOfTheLog() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "customer-file-processing", Map.of("customerFile", "customers-corrupt.csv"));

        Task review = await().atMost(Duration.ofMinutes(3))
                .pollInterval(Duration.ofMillis(500))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceId(instance.getId())
                                .singleResult(),
                        task -> task != null);
        assertThat(review.getTaskDefinitionKey()).isEqualTo("reviewFailedFile");
        assertThat(taskService
                        .createTaskQuery()
                        .taskId(review.getId())
                        .taskCandidateGroup("operations")
                        .count())
                .isEqualTo(1);
        assertThat(runtimeService.getVariable(instance.getId(), "kubernetesJobStatus"))
                .isEqualTo("FAILED");
        assertThat(runtimeService.getVariable(instance.getId(), "kubernetesJobReason"))
                .isEqualTo("BackoffLimitExceeded");
        assertThat(runtimeService.getVariable(instance.getId(), "kubernetesJobLogTail"))
                .isEqualTo("cannot parse customers-corrupt.csv\n");
        assertThat((String) runtimeService.getVariable(instance.getId(), "processingError"))
                .contains("failed: BackoffLimitExceeded");
        // the failed Job is cleaned up too (cleanup=always)
        try (KubernetesClient admin = admin()) {
            await().atMost(Duration.ofMinutes(1))
                    .until(() -> admin.batch()
                            .v1()
                            .jobs()
                            .inNamespace("default")
                            .list()
                            .getItems()
                            .isEmpty());
        }

        taskService.complete(review.getId());

        assertThat(awaitFinished(instance).getEndActivityId()).isEqualTo("fileRejected");
    }
}
