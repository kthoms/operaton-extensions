/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the GitOps release end to end against the same Gitea as {@code compose.yaml} (the same image,
 * the same {@code gitea/bootstrap.sh}) and PostgreSQL via Testcontainers; the commit and the tag are
 * asserted on the Git server itself through its API.
 */
@SpringBootTest
@Testcontainers
class GitopsReleaseIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> gitea = new GenericContainer<>(DockerImageName.parse("gitea/gitea:28.5.0-rootless"))
            .withEnv("GITEA__security__INSTALL_LOCK", "true")
            .withEnv("GITEA__database__DB_TYPE", "sqlite3")
            .withEnv("GITEA__server__DOMAIN", "127.0.0.1")
            .withEnv("GITEA__service__DISABLE_REGISTRATION", "true")
            .withEnv("GITEA__repository__DEFAULT_BRANCH", "main")
            .withEnv("GITEA__log__LEVEL", "Warn")
            .withTmpFs(Map.of(
                    "/var/lib/gitea", "rw,size=256m,uid=1000,gid=1000",
                    "/etc/gitea", "rw,size=8m,uid=1000,gid=1000"))
            .withCopyFileToContainer(
                    MountableFile.forHostPath(
                            java.nio.file.Path.of(System.getProperty("basedir", "."))
                                    .resolve("gitea/bootstrap.sh")
                                    .toAbsolutePath(),
                            0755),
                    "/bootstrap.sh")
            .withCreateContainerCmdModifier(
                    cmd -> cmd.withEntrypoint("/usr/bin/dumb-init", "--", "/bin/sh", "/bootstrap.sh"))
            .withExposedPorts(3000)
            .waitingFor(Wait.forLogMessage(".*bootstrap complete.*\\n", 1).withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void gitServer(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.git.repositories.deployments.url",
                () -> "http://127.0.0.1:" + gitea.getMappedPort(3000) + "/demo/deployments.git");
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    ManagementService managementService;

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

    private HttpResponse<String> api(String method, String path, String json) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + gitea.getMappedPort(3000) + path))
                .timeout(Duration.ofSeconds(30))
                .header(
                        "Authorization",
                        "Basic "
                                + Base64.getEncoder()
                                        .encodeToString("demo:demo-password-123".getBytes(StandardCharsets.UTF_8)))
                .header("Content-Type", "application/json");
        builder.method(
                method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String valuesOnMain() throws Exception {
        return api("GET", "/api/v1/repos/demo/deployments/raw/deploy/values.yaml?ref=main", null)
                .body();
    }

    private Task waitForTask(ProcessInstance instance) {
        // the clone, commit, tag and push run asynchronously in the job executor
        return await().atMost(Duration.ofSeconds(90))
                .pollInterval(Duration.ofMillis(250))
                .until(() -> taskOf(instance), task -> task != null);
    }

    @Test
    void anApprovedReleaseIsCommittedTaggedAndPushedToTheGitServer() throws Exception {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("gitops-release", Map.of("imageTag", "2.4.1"));

        Task approval = waitForTask(instance);
        assertThat(approval.getTaskDefinitionKey()).isEqualTo("approveRollout");
        assertThat(valuesOnMain()).isEqualTo("image:\n  tag: 2.4.1\n");
        assertThat(api("GET", "/api/v1/repos/demo/deployments/tags/v2.4.1", null)
                        .statusCode())
                .isEqualTo(200);
        assertThat(api("GET", "/api/v1/repos/demo/deployments/git/commits/main?stat=false&verification=false", null)
                        .body())
                .contains("Release 2.4.1")
                .contains("Release Bot");

        taskService.complete(approval.getId(), Map.of("approved", true));
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () -> assertThat(history(instance).getEndActivityId()).isEqualTo("rolloutApproved"));
    }

    @Test
    void aPushTheServerRejectsBecauseSomebodyElsePushedFirstEndsInTheConflictTaskAndForcesNothing() throws Exception {
        // hold the push job so that another writer gets in between the commit and the push
        String pushDefinition = managementService
                .createJobDefinitionQuery()
                .activityIdIn("pushRelease")
                .singleResult()
                .getId();
        managementService.suspendJobDefinitionById(pushDefinition);
        try {
            ProcessInstance instance =
                    runtimeService.startProcessInstanceByKey("gitops-release", Map.of("imageTag", "3.0.0"));
            await().atMost(Duration.ofSeconds(90))
                    .pollInterval(Duration.ofMillis(250))
                    .until(() -> managementService
                                    .createJobQuery()
                                    .processInstanceId(instance.getId())
                                    .suspended()
                                    .count()
                            == 1);
            String theirs = Base64.getEncoder().encodeToString("theirs\n".getBytes(StandardCharsets.UTF_8));
            assertThat(api(
                                    "POST",
                                    "/api/v1/repos/demo/deployments/contents/other-writer.txt",
                                    "{\"content\":\"" + theirs + "\",\"message\":\"Other writer\"}")
                            .statusCode())
                    .isEqualTo(201);
            managementService.activateJobDefinitionById(pushDefinition, true);

            Task conflict = waitForTask(instance);
            assertThat(conflict.getTaskDefinitionKey()).isEqualTo("resolveConflict");
            assertThat(runtimeService.getVariable(instance.getId(), "failureCode"))
                    .isEqualTo("GIT_PUSH_REJECTED");
            assertThat(api("GET", "/api/v1/repos/demo/deployments/tags/v3.0.0", null)
                            .statusCode())
                    .isEqualTo(404);
            assertThat(valuesOnMain()).doesNotContain("3.0.0");
        } finally {
            managementService.activateJobDefinitionById(pushDefinition, true);
        }
    }

    @Test
    void aTagThatNamesAnInvalidReleaseStopsTheProcessWithAnIncidentAndPushesNothing() throws Exception {
        String before = valuesOnMain();
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("gitops-release", Map.of("imageTag", "bad tag"));

        await().atMost(Duration.ofSeconds(90))
                .pollInterval(Duration.ofMillis(250))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(instance.getId())
                                .count())
                        .isEqualTo(1));
        assertThat(valuesOnMain()).isEqualTo(before);
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getIncidentMessage())
                .contains("git-tag")
                .contains("deployments")
                .doesNotContain("demo-password-123")
                .doesNotContain("127.0.0.1");
    }
}
