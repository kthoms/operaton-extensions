/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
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
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the release deployment end to end: a real OpenSSH target host (the throwaway host key of
 * {@code ssh/}, whose fingerprint is pinned in {@code application.yaml}) and PostgreSQL via
 * Testcontainers; the disk check, the approval and the deployment run against the host, and the
 * effect is asserted on the host itself.
 */
@SpringBootTest
@Testcontainers
class ReleaseDeploymentIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> web01 = new GenericContainer<>(
                    DockerImageName.parse("lscr.io/linuxserver/openssh-server:10.3_p1-r2-ls246"))
            .withExposedPorts(2222)
            .withEnv("PUID", "1000")
            .withEnv("PGID", "1000")
            .withEnv("USER_NAME", "deployer")
            .withEnv("USER_PASSWORD", "deployer")
            .withEnv("PASSWORD_ACCESS", "true")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("ssh/ssh_host_ed25519_key", 0600),
                    "/config/ssh_host_keys/ssh_host_ed25519_key")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("ssh/ssh_host_ed25519_key.pub", 0644),
                    "/config/ssh_host_keys/ssh_host_ed25519_key.pub")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("ssh/deploy-release", 0755), "/usr/local/bin/deploy-release")
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*\\[ls\\.io-init\\] done\\..*\\n", 1))
                    .withStrategy(Wait.forListeningPort())
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void targetHost(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.ssh.servers.web-01.";
        registry.add(prefix + "host", web01::getHost);
        registry.add(prefix + "port", () -> web01.getMappedPort(2222));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private Task taskOf(ProcessInstance instance) {
        return taskService.createTaskQuery().processInstanceId(instance.getId()).singleResult();
    }

    private HistoricProcessInstance history(ProcessInstance instance) {
        return historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private static String onHost(String command) throws Exception {
        ExecResult result = web01.execInContainer("sh", "-c", command);
        return result.getStdout() + result.getStderr();
    }

    private ProcessInstance requestAndApprove(String release, boolean approved) {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("release-deployment", Map.of("release", release));
        // the disk check runs asynchronously in the job executor; the approval follows it
        Task approval = await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> taskOf(instance), task -> task != null);
        assertThat(approval.getTaskDefinitionKey()).isEqualTo("approveDeployment");
        assertThat(taskService
                        .createTaskQuery()
                        .taskId(approval.getId())
                        .taskCandidateUser("alice")
                        .count())
                .isEqualTo(1);
        assertThat(Long.parseLong((String) runtimeService.getVariable(instance.getId(), "freeKb")))
                .isGreaterThanOrEqualTo(102400);
        taskService.claim(approval.getId(), "alice");
        taskService.complete(approval.getId(), Map.of("approved", approved));
        return instance;
    }

    @Test
    void anApprovedReleaseIsDeployedOnTheTargetHost() throws Exception {
        ProcessInstance instance = requestAndApprove("2.4.1", true);

        // the deployment runs asynchronously in the job executor
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(
                        () -> assertThat(history(instance).getEndActivityId()).isEqualTo("releaseDeployed"));
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("deployStdout")
                        .singleResult()
                        .getValue())
                .isEqualTo("release 2.4.1 is live\n");
        assertThat(onHost("cat /config/current/VERSION")).isEqualTo("2.4.1\n");
    }

    @Test
    void aReleaseTheHostRefusesEndsInAnInvestigationWithTheReason() throws Exception {
        // the argument is quoted: the shell syntax reaches deploy-release as text and is refused there
        ProcessInstance instance = requestAndApprove("2.5.0; touch /config/pwned", true);

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            Task task = taskOf(instance);
            assertThat(task).isNotNull();
            assertThat(task.getTaskDefinitionKey()).isEqualTo("investigateFailedDeployment");
        });
        Map<String, Object> variables = runtimeService.getVariables(instance.getId());
        assertThat(variables)
                .containsEntry("deployExitCode", 65)
                .containsEntry("deploySuccess", false)
                .containsEntry(
                        "deployStderr",
                        "deploy-release: '2.5.0; touch /config/pwned' is not a release version (expected x.y.z)\n");
        assertThat((String) variables.get("deploymentError")).contains("exited with code 65");
        assertThat(onHost("test -e /config/pwned && echo present || echo absent"))
                .isEqualTo("absent\n");

        taskService.complete(taskOf(instance).getId());
        assertThat(history(instance).getEndActivityId()).isEqualTo("deploymentAbandoned");
    }

    @Test
    void aRejectedReleaseIsNotDeployed() throws Exception {
        ProcessInstance instance = requestAndApprove("9.9.9", false);

        assertThat(history(instance).getEndActivityId()).isEqualTo("deploymentRejected");
        assertThat(onHost("test -e /config/releases/9.9.9 && echo present || echo absent"))
                .isEqualTo("absent\n");
    }
}
