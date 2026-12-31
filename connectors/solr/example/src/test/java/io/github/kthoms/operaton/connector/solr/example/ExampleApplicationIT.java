/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The document-intake walkthrough of the README against real PostgreSQL and Solr containers. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    @SuppressWarnings("resource")
    static GenericContainer<?> solr = new GenericContainer<>(
                    // the build runs every Solr line it claims: failsafe passes the `solr.image` property of the
                    // extension's pom.xml (there is no second copy of the image name here)
                    solrImage())
            .withExposedPorts(8983)
            .withEnv("SOLR_ULIMIT_CHECKS", "false")
            // data in memory: nothing is written to the container layer or to a volume
            .withTmpFs(Map.of("/var/solr", "rw,size=512m,uid=8983,gid=8983"))
            .withCommand("solr-precreate", "documents")
            .waitingFor(Wait.forHttp("/solr/documents/admin/ping")
                    .forPort(8983)
                    .forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void documentIndex(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.solr.connections.default.base-url", ExampleApplicationIT::solrUrl);
    }

    private static String solrImage() {
        String image = System.getProperty("solr.image");
        if (image == null || image.isBlank()) {
            throw new IllegalStateException(
                    "The system property solr.image is not set: run the test through Maven (failsafe passes it from"
                            + " the solr.image property of pom.xml) or pass -Dsolr.image=<image>");
        }
        return image;
    }

    private static String solrUrl() {
        return "http://" + solr.getHost() + ":" + solr.getMappedPort(8983) + "/solr";
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void emptyIndex() throws Exception {
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(URI.create(solrUrl() + "/documents/update?commit=true"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"delete\": {\"query\": \"*:*\"}}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static Map<String, Object> get(String pathAndQuery) throws Exception {
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(URI.create(solrUrl() + pathAndQuery)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JsonParserFactory.getJsonParser().parseMap(response.body());
    }

    /** The stored document with the id (after a commit), or null. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> document(String id) throws Exception {
        get("/documents/update?commit=true");
        Map<String, Object> answer = get("/documents/select?wt=json&q=" + encode("id:\"" + id + "\""));
        List<Map<String, Object>> docs =
                (List<Map<String, Object>>) ((Map<String, Object>) answer.get("response")).get("docs");
        return docs.isEmpty() ? null : docs.get(0);
    }

    private ProcessInstance receive(String id, String title, String checksum, Object pages) {
        return runtimeService.startProcessInstanceByKey(
                "document-intake",
                Map.of(
                        "documentId", id,
                        "title", title,
                        "checksum", checksum,
                        "pages", pages,
                        "receivedAt", "2026-12-30T08:15:00Z"));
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

    private Object variable(String processInstanceId, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private void approve(ProcessInstance instance) {
        Task task = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("approveDocument")
                .singleResult();
        assertThat(task.getAssignee()).isEqualTo("demo");
        taskService.complete(task.getId());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aNewDocumentIsIndexedApprovedAndCounted() throws Exception {
        ProcessInstance instance = receive("DOC-1", "Invoice 4711", "sha256:aa11", 3);

        assertThat(instance.isEnded()).isFalse();
        Map<String, Object> indexed = document("DOC-1");
        assertThat(indexed)
                .containsEntry("title_s", "Invoice 4711")
                .containsEntry("pages_i", 3)
                .containsEntry("status_s", "received")
                .containsEntry("received_dt", "2026-12-30T08:15:00Z");

        approve(instance);

        assertThat(endEvent(instance.getId())).isEqualTo("approved");
        assertThat(variable(instance.getId(), "duplicateCount")).isEqualTo(0L);
        assertThat((Map<String, Long>) variable(instance.getId(), "statusCounts"))
                .containsExactly(Map.entry("approved", 1L));
        assertThat(document("DOC-1")).containsEntry("status_s", "approved");
    }

    @Test
    void theSameFileAgainIsRejectedAndCountedOnTheOriginal() throws Exception {
        approve(receive("DOC-1", "Invoice 4711", "sha256:aa11", 3));

        ProcessInstance second = receive("DOC-2", "Invoice 4711 (scan)", "sha256:aa11", 3);
        ProcessInstance third = receive("DOC-3", "Invoice 4711 (mail)", "sha256:aa11", 3);

        assertThat(second.isEnded()).isTrue();
        assertThat(endEvent(second.getId())).isEqualTo("rejected");
        assertThat(endEvent(third.getId())).isEqualTo("rejected");
        assertThat(document("DOC-1")).containsEntry("duplicates_i", 2);
        assertThat(document("DOC-2")).isNull();
    }

    @Test
    void aHostileChecksumIsJustTextThatMatchesNothing() throws Exception {
        approve(receive("DOC-1", "Invoice 4711", "sha256:aa11", 3));

        ProcessInstance instance = receive("DOC-9", "Other", "x\" OR *:* OR \"", 1);

        assertThat(instance.isEnded()).isFalse();
        assertThat(document("DOC-9")).containsEntry("status_s", "received");
    }

    @Test
    void aValueSolrRefusesFailsTheStartAndNothingIsStored() throws Exception {
        assertThatThrownBy(() -> receive("DOC-5", "Broken", "sha256:bb22", "many"))
                .hasMessageContaining("solr-add on collection 'documents' (connection 'default') failed with HTTP 400")
                .hasMessageContaining("pages_i");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("document-intake")
                        .count())
                .isZero();
        assertThat(document("DOC-5")).isNull();
    }
}
