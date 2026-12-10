/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.AuthorizationService;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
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
import org.testcontainers.utility.MountableFile;

/**
 * Runs the expense claim process end to end against PostgreSQL and a separate HTTP collector (a WireMock container
 * standing in for the SIEM): the approval and an authorization change reach the collector, and when the collector fails
 * for a while the same events arrive once it recovers, each exactly once among the accepted requests.
 */
@SpringBootTest(
        properties = {
            "operaton.extensions.plugin.audit-export.poll-interval=300ms",
            "operaton.extensions.plugin.audit-export.commit-lag=0s",
            "operaton.extensions.plugin.audit-export.max-backoff=1s",
            "operaton.extensions.plugin.audit-export.http.timeout=5s"
        })
@Testcontainers
class ExpenseClaimAuditExportIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> siem = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withExposedPorts(8080)
            // the same stub the compose file mounts: POST /siem/events answers 200
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("wiremock").toAbsolutePath()), "/home/wiremock")
            .waitingFor(Wait.forHttp("/__admin/health").forPort(8080));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.plugin.audit-export.http.url",
                () -> "http://" + siem.getHost() + ":" + siem.getMappedPort(8080) + "/siem/events");
    }

    @Autowired
    RuntimeService runtime;

    @Autowired
    TaskService tasks;

    @Autowired
    IdentityService identity;

    @Autowired
    AuthorizationService authorizations;

    @Autowired
    HistoryService history;

    @Autowired
    ManagementService management;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    private String admin(String path) {
        return "http://" + siem.getHost() + ":" + siem.getMappedPort(8080) + "/__admin" + path;
    }

    private void stub(String body) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create(admin("/mappings")))
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(201);
    }

    /** What the collector received: {status the collector answered, events in the request body}. */
    private List<Map.Entry<Integer, List<JsonNode>>> received() throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create(admin("/requests"))).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        List<Map.Entry<Integer, List<JsonNode>>> result = new ArrayList<>();
        for (JsonNode entry : json.readTree(response.body()).get("requests")) {
            if (!"/siem/events".equals(entry.at("/request/url").asText())) {
                continue;
            }
            List<JsonNode> events = new ArrayList<>();
            json.readTree(entry.at("/request/body").asText()).forEach(events::add);
            result.add(Map.entry(entry.at("/response/status").asInt(), events));
        }
        return result;
    }

    private List<JsonNode> accepted() throws IOException, InterruptedException {
        List<JsonNode> events = new ArrayList<>();
        for (Map.Entry<Integer, List<JsonNode>> request : received()) {
            if (request.getKey() == 200) {
                events.addAll(request.getValue());
            }
        }
        return events;
    }

    private ProcessInstance submitAndDecide(String approver, boolean approved) {
        identity.setAuthenticatedUserId("alice");
        ProcessInstance instance;
        try {
            instance = runtime.startProcessInstanceByKey("expense-claim");
        } finally {
            identity.clearAuthentication();
        }
        identity.setAuthenticatedUserId(approver);
        try {
            Task task =
                    tasks.createTaskQuery().processInstanceId(instance.getId()).singleResult();
            tasks.claim(task.getId(), approver);
            tasks.complete(task.getId(), Map.of("approved", approved));
        } finally {
            identity.clearAuthentication();
        }
        return instance;
    }

    @Test
    void theApprovalAndAnAuthorizationChangeReachTheSiemExactlyOnce() throws Exception {
        ProcessInstance instance = submitAndDecide("bob", true);
        identity.setAuthenticatedUserId("demo");
        try {
            Authorization grant = authorizations.createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
            grant.setUserId("alice");
            grant.setResource(Resources.PROCESS_DEFINITION);
            grant.setResourceId("expense-claim");
            grant.addPermission(Permissions.READ);
            authorizations.saveAuthorization(grant);
        } finally {
            identity.clearAuthentication();
        }

        assertThat(history.createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            List<JsonNode> events = accepted();
            assertThat(events)
                    .anySatisfy(e -> {
                        assertThat(e.get("entityType").asText()).isEqualTo("Task");
                        assertThat(e.get("operationType").asText()).isEqualTo("Complete");
                        assertThat(e.get("userId").asText()).isEqualTo("bob");
                        assertThat(e.get("processInstanceId").asText()).isEqualTo(instance.getId());
                    })
                    .anySatisfy(e -> {
                        assertThat(e.get("entityType").asText()).isEqualTo("Authorization");
                        assertThat(e.get("operationType").asText()).isEqualTo("Create");
                        assertThat(e.get("userId").asText()).isEqualTo("demo");
                        assertThat(e.get("category").asText()).isEqualTo("Admin");
                    });
        });

        List<JsonNode> events = accepted();
        List<String> ids = events.stream().map(e -> e.get("id").asText()).toList();
        assertThat(ids).doesNotHaveDuplicates();
        assertThat(management.getProperties()).containsKey("audit-export.cursor.default");
    }

    @Test
    void eventsSentWhileTheSiemFailsArriveAfterItRecoversAndNotTwice() throws Exception {
        stub("""
                {"id":"5b3a1f10-0000-4000-8000-000000000001","priority":1,
                 "request":{"method":"POST","urlPath":"/siem/events"},
                 "response":{"status":503}}""");
        ProcessInstance instance = submitAndDecide("bob", false);

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(received()).anySatisfy(r -> {
                    assertThat(r.getKey()).isEqualTo(503);
                    assertThat(r.getValue())
                            .anyMatch(e -> instance.getId()
                                    .equals(e.path("processInstanceId").asText()));
                }));
        assertThat(accepted())
                .noneMatch(
                        e -> instance.getId().equals(e.path("processInstanceId").asText()));

        http.send(
                HttpRequest.newBuilder(URI.create(admin("/mappings/5b3a1f10-0000-4000-8000-000000000001")))
                        .DELETE()
                        .build(),
                HttpResponse.BodyHandlers.discarding());

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(accepted())
                        .anyMatch(e -> instance.getId()
                                        .equals(e.path("processInstanceId").asText())
                                && "Complete".equals(e.path("operationType").asText())));
        List<String> ids = accepted().stream().map(e -> e.get("id").asText()).toList();
        assertThat(ids).doesNotHaveDuplicates();
    }
}
