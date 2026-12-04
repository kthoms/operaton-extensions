/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the escalation against a real Mattermost server (team edition, PostgreSQL), and checks the
 * result where a user would look: the posts of the channel, the reply threaded under the alert.
 * Slack stays on WireMock. The image is amd64 only; on Apple silicon it runs emulated and takes a
 * minute or two to start.
 */
@SpringBootTest
@Testcontainers
class MattermostServerIT {

    static final Network NETWORK = Network.newNetwork();
    static final WireMockServer SLACK = new WireMockServer(wireMockConfig().dynamicPort());
    static MattermostSetup mattermostSetup;

    static {
        SLACK.start();
        Runtime.getRuntime().addShutdownHook(new Thread(SLACK::stop));
        SLACK.stubFor(post("/api/chat.postMessage")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true,\"channel\":\"C0APPROVALS\",\"ts\":\"1700000000.000100\"}")));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static PostgreSQLContainer mattermostDb = new PostgreSQLContainer("postgres:17-alpine")
            .withNetwork(NETWORK)
            .withNetworkAliases("mattermost-db")
            .withDatabaseName("mattermost")
            .withUsername("mattermost")
            .withPassword("mattermost");

    @Container
    static GenericContainer<?> mattermost = new GenericContainer<>("mattermost/mattermost-team-edition:11.11")
            .withCreateContainerCmdModifier(cmd -> cmd.withPlatform("linux/amd64"))
            .withNetwork(NETWORK)
            .dependsOn(mattermostDb)
            .withEnv("MM_SQLSETTINGS_DRIVERNAME", "postgres")
            .withEnv(
                    "MM_SQLSETTINGS_DATASOURCE",
                    "postgres://mattermost:mattermost@mattermost-db:5432/mattermost?sslmode=disable&connect_timeout=10")
            .withEnv("MM_SERVICESETTINGS_ENABLEUSERACCESSTOKENS", "true")
            .withExposedPorts(8065)
            .waitingFor(
                    Wait.forHttp("/api/v4/system/ping").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(6)));

    @DynamicPropertySource
    static void chatProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.chat.channels.";
        registry.add(prefix + "ops-slack.base-url", () -> "http://localhost:" + SLACK.port());
        registry.add(prefix + "ops-mattermost.base-url", () -> mattermostSetup().baseUrl);
        registry.add(prefix + "ops-mattermost.token", () -> mattermostSetup().token);
    }

    static synchronized MattermostSetup mattermostSetup() {
        if (mattermostSetup == null) {
            mattermostSetup =
                    MattermostSetup.prepare("http://" + mattermost.getHost() + ":" + mattermost.getMappedPort(8065));
        }
        return mattermostSetup;
    }

    @Autowired
    ApprovalService service;

    @Autowired
    HistoryService historyService;

    @Autowired
    TaskService taskService;

    @Autowired
    ManagementService managementService;

    @Test
    void theAlertAndTheReplyAreVisibleInTheMattermostChannelAsAThread() {
        String id = service.request("REQ-7", "alice", "EUR 9,000", "PT1H");
        Job timer = managementService
                .createJobQuery()
                .processInstanceId(id)
                .timers()
                .singleResult();
        managementService.executeJob(timer.getId());

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        taskService.complete(task.getId(), Map.of("decision", "approved"));

        List<Map<String, Object>> posts = mattermostSetup().posts();
        assertThat(posts)
                .filteredOn(p -> "".equals(p.get("root_id")) && "".equals(p.get("type")))
                .hasSize(1);
        Map<String, Object> alert = posts.stream()
                .filter(p -> "".equals(p.get("type")) && "".equals(p.get("root_id")))
                .findFirst()
                .orElseThrow();
        assertThat(alert.get("message")).isEqualTo("@here");
        assertThat(alert.get("props").toString())
                .contains("Approval REQ-7 is overdue", "alice", "EUR 9,000", "#ECB22E");
        assertThat(alert.get("id"))
                .isEqualTo(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("mattermostThreadId")
                        .singleResult()
                        .getValue());

        Map<String, Object> reply = posts.stream()
                .filter(p -> alert.get("id").equals(p.get("root_id")))
                .findFirst()
                .orElseThrow();
        assertThat(reply.get("props").toString()).contains("Approval REQ-7 was handled: **approved**.");
    }
}
