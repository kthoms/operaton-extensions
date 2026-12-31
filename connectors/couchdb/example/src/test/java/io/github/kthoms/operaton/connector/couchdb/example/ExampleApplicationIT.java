/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.example;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the field-inspection process end to end: PostgreSQL for the engine, CouchDB for the inspections. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    private static final String PASSWORD = "throwaway-test-password";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final Map<String, Object> FINDINGS =
            Map.of("findings", "two extinguishers expired", "passed", false);

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> couchdb = new GenericContainer<>("couchdb:3.5.1")
            .withEnv("COUCHDB_USER", "admin")
            .withEnv("COUCHDB_PASSWORD", PASSWORD)
            .withCopyToContainer(
                    Transferable.of("[couchdb]\nsingle_node = true\n"), "/opt/couchdb/etc/local.d/single-node.ini")
            .withTmpFs(Map.of("/opt/couchdb/data", "rw,size=256m,uid=5984,gid=5984"))
            .withExposedPorts(5984)
            .waitingFor(
                    Wait.forHttp("/_up").forPort(5984).forStatusCode(200).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void inspectionStore(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.couchdb.connections.default.url", ExampleApplicationIT::url);
        registry.add("operaton.extensions.connector.couchdb.connections.default.password", () -> PASSWORD);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private static String url() {
        return "http://%s:%d".formatted(couchdb.getHost(), couchdb.getMappedPort(5984));
    }

    private static HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url() + path))
                .header("Content-Type", "application/json")
                .header(
                        "Authorization",
                        "Basic "
                                + Base64.getEncoder()
                                        .encodeToString(("admin:" + PASSWORD).getBytes(StandardCharsets.UTF_8)))
                .method(
                        method,
                        body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @BeforeEach
    void emptyInspectionDatabase() throws Exception {
        send("DELETE", "/inspections", null);
        assertThat(send("PUT", "/inspections", null).statusCode()).isEqualTo(201);
    }

    private static JsonNode inspection(String id) throws Exception {
        return JSON.readTree(send("GET", "/inspections/" + id, null).body());
    }

    private String plan(String inspectionId, String site) {
        return runtimeService
                .startProcessInstanceByKey(
                        "field-inspection", Map.of("inspectionId", inspectionId, "site", site, "inspector", "demo"))
                .getId();
    }

    private Task task(String processInstanceId) {
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
    }

    private String endEvent(String processInstanceId) {
        List<HistoricActivityInstance> ends = historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .activityType("noneEndEvent")
                .list();
        assertThat(ends).hasSize(1);
        return ends.get(0).getActivityId();
    }

    @Test
    void anInspectionIsRegisteredClosedWithItsFindingsAndTheSiteCleared() throws Exception {
        String instance = plan("insp-1", "Plant North");

        JsonNode registered = inspection("insp-1");
        assertThat(registered.path("status").asText()).isEqualTo("OPEN");
        assertThat(registered.path("inspector").asText()).isEqualTo("demo");
        Task recordFindings = task(instance);
        assertThat(recordFindings.getTaskDefinitionKey()).isEqualTo("recordFindings");
        assertThat(recordFindings.getAssignee()).isEqualTo("demo");

        taskService.complete(recordFindings.getId(), FINDINGS);

        JsonNode closed = inspection("insp-1");
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("findings").asText()).isEqualTo("two extinguishers expired");
        assertThat(closed.path("passed").isBoolean()).isTrue();
        assertThat(closed.path("passed").asBoolean()).isFalse();
        assertThat(closed.path("_rev").asText()).startsWith("2-");
        assertThat(endEvent(instance)).isEqualTo("siteCleared");
    }

    @Test
    void anotherOpenInspectionKeepsTheSiteOpen() throws Exception {
        String first = plan("insp-1", "Plant North");
        String second = plan("insp-2", "Plant North");
        plan("insp-3", "Plant South");

        taskService.complete(task(first).getId(), FINDINGS);

        assertThat(endEvent(first)).isEqualTo("siteStillOpen");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(first)
                        .variableName("openInspections")
                        .singleResult()
                        .getValue())
                .isEqualTo(1L);

        taskService.complete(task(second).getId(), FINDINGS);
        assertThat(endEvent(second)).isEqualTo("siteCleared");
    }

    @Test
    void aConcurrentChangeIsReviewedAndThenClosedWithTheCurrentRevision() throws Exception {
        String instance = plan("insp-1", "Plant North");
        // the site office adds a note while the inspector is on site: the revision the process read is now stale
        ObjectNode read = (ObjectNode) inspection("insp-1");
        read.put("note", "gate code changed");
        assertThat(send("PUT", "/inspections/insp-1", read.toString()).statusCode())
                .isEqualTo(201);
        String officeRev = inspection("insp-1").path("_rev").asText();

        taskService.complete(task(instance).getId(), FINDINGS);

        Task review = task(instance);
        assertThat(review.getTaskDefinitionKey()).isEqualTo("reviewChange");
        assertThat(runtimeService.getVariable(instance, "inspectionRev")).isEqualTo(officeRev);
        assertThat(runtimeService.getVariable(instance, "currentNote")).isEqualTo("gate code changed");
        assertThat((String) runtimeService.getVariable(instance, "conflictMessage"))
                .contains("Revision conflict: document 'insp-1' in database 'inspections' has changed");
        assertThat(inspection("insp-1").path("status").asText()).isEqualTo("OPEN");

        taskService.complete(review.getId());

        JsonNode closed = inspection("insp-1");
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("_rev").asText()).startsWith("3-");
        assertThat(closed.path("note").asText()).isEqualTo("gate code changed");
        assertThat(endEvent(instance)).isEqualTo("siteCleared");
    }
}
