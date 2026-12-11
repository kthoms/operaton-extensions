/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.example;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the ticket-intake process end to end: PostgreSQL for the engine, Elasticsearch for the tickets. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static ElasticsearchContainer elasticsearch = new ElasticsearchContainer(
                    // the build runs every Elasticsearch line it claims: -Delasticsearch.image picks the image
                    System.getProperty("elasticsearch.image", "docker.elastic.co/elasticsearch/elasticsearch:8.19.6"))
            .withEnv("xpack.security.enabled", "false")
            .withEnv("discovery.type", "single-node")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            // scratch space and data in memory: nothing is written to the container layer or to a volume
            .withTmpFs(Map.of(
                    "/tmp", "rw,size=128m,uid=1000,gid=1000",
                    "/usr/share/elasticsearch/data", "rw,size=384m,uid=1000,gid=1000",
                    "/usr/share/elasticsearch/logs", "rw,size=64m,uid=1000,gid=1000"))
            .withStartupTimeout(Duration.ofMinutes(3));

    @DynamicPropertySource
    static void ticketStore(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.elasticsearch.connections.default.uris",
                () -> "http://" + elasticsearch.getHttpHostAddress());
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void emptyTicketIndex() throws Exception {
        send("DELETE", "/tickets?ignore_unavailable=true");
    }

    private static JsonNode send(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://%s:%d%s".formatted(elasticsearch.getHost(), elasticsearch.getMappedPort(9200), path)))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return JSON.readTree(
                HTTP.send(request, HttpResponse.BodyHandlers.ofString()).body());
    }

    private static JsonNode ticket(String id) throws Exception {
        send("POST", "/tickets/_refresh");
        return send("GET", "/tickets/_doc/" + id).path("_source");
    }

    /** The id of the process instance that handled the ticket; it must have ended. */
    private String receive(String ticketId, String customerId, String subject, String priority) {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "ticket-intake",
                Map.of(
                        "ticketId", ticketId,
                        "customerId", customerId,
                        "subject", subject,
                        "priority", priority,
                        "createdAt", java.time.Instant.now().toString()));
        assertThat(instance.isEnded()).isTrue();
        return instance.getId();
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

    @Test
    void aNewTicketIsStoredAndCounted() throws Exception {
        String instance = receive("T-1", "C-1", "Printer on fire", "HIGH");

        assertThat(endEvent(instance)).isEqualTo("ticketCreated");
        assertThat(variable(instance, "openTickets")).isEqualTo(1L);
        JsonNode stored = ticket("T-1");
        assertThat(stored.path("status").asText()).isEqualTo("OPEN");
        assertThat(stored.path("mentions").asInt()).isEqualTo(1);
        assertThat(stored.path("customerId").asText()).isEqualTo("C-1");
    }

    @Test
    void theSameProblemFromTheSameCustomerIsMergedNotStoredTwice() throws Exception {
        receive("T-1", "C-1", "Printer on fire", "HIGH");

        String instance = receive("T-2", "C-1", "printer fire again", "HIGH");

        assertThat(endEvent(instance)).isEqualTo("ticketMerged");
        assertThat(ticket("T-1").path("mentions").asInt()).isEqualTo(2);
        assertThat(ticket("T-2").isMissingNode()).isTrue();
    }

    @Test
    void anotherCustomerOrAnotherProblemIsANewTicket() throws Exception {
        receive("T-1", "C-1", "Printer on fire", "HIGH");

        assertThat(endEvent(receive("T-2", "C-2", "Printer on fire", "LOW"))).isEqualTo("ticketCreated");
        String third = receive("T-3", "C-1", "Cannot log in", "LOW");

        assertThat(endEvent(third)).isEqualTo("ticketCreated");
        assertThat(variable(third, "openTickets")).isEqualTo(3L);
        assertThat((List<?>) variable(third, "byPriority")).hasSize(2);
    }

    @Test
    void aTicketIdIsStoredOnlyOnce() throws Exception {
        receive("T-1", "C-1", "Printer on fire", "HIGH");

        // same id, another customer: createOnly makes the second write fail instead of replacing the ticket
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> receive("T-1", "C-9", "Cannot log in", "LOW"))
                .hasStackTraceContaining("version_conflict_engine_exception");
        assertThat(ticket("T-1").path("customerId").asText()).isEqualTo("C-1");
    }
}
