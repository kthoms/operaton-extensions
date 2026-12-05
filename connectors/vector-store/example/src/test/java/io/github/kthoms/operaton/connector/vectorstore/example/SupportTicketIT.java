/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Runs both processes end to end on PostgreSQL with the pgvector extension (Testcontainers): the knowledge
 * base import at application start, then support tickets that retrieve articles. The embedding model is a
 * local fake of the OpenAI embeddings API (a deterministic word-hash model), so the test runs offline;
 * the engine, Connect, the connectors, LangChain4j and pgvector are real.
 */
@SpringBootTest(properties = "example.knowledge-base.load-on-startup=true")
@Testcontainers
class SupportTicketIT {

    static final FakeEmbeddingsServer EMBEDDINGS = new FakeEmbeddingsServer();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.vector-store.";
        registry.add(prefix + "embedding-models.local.base-url", EMBEDDINGS::baseUrl);
        registry.add(prefix + "embedding-models.local.model", () -> "fake-embed");
        registry.add(prefix + "stores.kb.host", postgres::getHost);
        registry.add(prefix + "stores.kb.port", () -> postgres.getMappedPort(5432));
        registry.add(prefix + "stores.kb.database", postgres::getDatabaseName);
        registry.add(prefix + "stores.kb.user", postgres::getUsername);
        registry.add(prefix + "stores.kb.password", postgres::getPassword);
        registry.add(prefix + "stores.kb.dimension", () -> FakeEmbeddingsServer.DIMENSIONS);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    @Autowired
    KnowledgeBaseLoader loader;

    @AfterAll
    static void stop() {
        EMBEDDINGS.close();
    }

    @BeforeEach
    void reset() {
        EMBEDDINGS.reset();
    }

    ProcessInstance receive(String subject, String description) {
        return runtimeService.startProcessInstanceByKey(
                "support-ticket", Map.of("ticketId", "T-1", "subject", subject, "description", description));
    }

    Task awaitTask(ProcessInstance instance) {
        return await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceId(instance.getId())
                                .singleResult(),
                        task -> task != null);
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> articles(ProcessInstance instance) {
        ObjectValue articles = runtimeService.getVariableTyped(instance.getId(), "articles");
        assertThat(articles.getSerializationDataFormat()).isEqualTo("application/json");
        return (List<Map<String, Object>>) articles.getValue();
    }

    @Test
    void theKnowledgeBaseImportStoredEveryArticleInPgvector() throws SQLException {
        // the import at start (and the one of the re-import test, if it ran first) finished; none is stuck
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("knowledge-base-import")
                        .finished()
                        .count())
                .isGreaterThanOrEqualTo(1);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("knowledge-base-import")
                        .count())
                .isZero();
        try (Connection connection = postgres.createConnection("");
                Statement statement = connection.createStatement();
                ResultSet rows =
                        statement.executeQuery("select count(distinct metadata->>'documentId') from kb_articles")) {
            rows.next();
            assertThat(rows.getInt(1)).isEqualTo(5);
        }
    }

    @Test
    void importingAgainReplacesTheArticlesInsteadOfDuplicatingThem() throws SQLException {
        int before = chunkCount();

        loader.importArticles();

        assertThat(chunkCount()).isEqualTo(before);
    }

    private int chunkCount() throws SQLException {
        try (Connection connection = postgres.createConnection("");
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("select count(*) from kb_articles")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    @Test
    void aDamagedParcelTicketGetsTheRefundArticleSuggested() {
        ProcessInstance ticket = receive(
                "Parcel arrived damaged", "The goods in my parcel arrived broken, I want a refund or a replacement.");

        Task task = awaitTask(ticket);

        assertThat(task.getTaskDefinitionKey()).isEqualTo("ReplyWithArticles");
        assertThat(taskService.getIdentityLinksForTask(task.getId()))
                .anySatisfy(link -> assertThat(link.getGroupId()).isEqualTo("support"));
        List<Map<String, Object>> articles = articles(ticket);
        assertThat(articles).isNotEmpty().hasSizeLessThanOrEqualTo(3);
        Map<String, Object> best = articles.get(0);
        assertThat(best.get("documentId")).isEqualTo("refund-policy");
        assertThat(best.get("text").toString()).contains("full refund or a free replacement");
        assertThat(((Map<?, ?>) best.get("metadata")).get("title")).isEqualTo("Refunds for damaged or wrong goods");
        assertThat(((Map<?, ?>) best.get("metadata")).get("category")).isEqualTo("billing");
        assertThat((Double) best.get("score")).isGreaterThan(0.6);
        assertThat(runtimeService.getVariable(ticket.getId(), "relatedCount")).isEqualTo(articles.size());

        taskService.complete(task.getId());
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(ticket.getId())
                        .singleResult()
                        .getEndActivityId())
                .isEqualTo("TicketAnswered");
    }

    @Test
    void aPasswordTicketFindsThePasswordArticleFirst() {
        ProcessInstance ticket = receive("Cannot log in", "I forgot my password and need a link to reset it.");

        awaitTask(ticket);

        assertThat(articles(ticket).get(0).get("documentId")).isEqualTo("password-reset");
    }

    @Test
    void aTicketWithoutAnyRelatedArticleGoesToTheLead() {
        ProcessInstance ticket = receive("Pelican costumes", "Do you sell zebra costumes for pelicans?");

        Task task = awaitTask(ticket);

        assertThat(task.getTaskDefinitionKey()).isEqualTo("EscalateTicket");
        assertThat(taskService.getIdentityLinksForTask(task.getId()))
                .anySatisfy(link -> assertThat(link.getGroupId()).isEqualTo("leads"));
        assertThat(runtimeService.getVariable(ticket.getId(), "relatedCount")).isEqualTo(0);
        assertThat(articles(ticket)).isEmpty();
    }

    @Test
    void anOutageOfTheEmbeddingServiceRaisesAnIncidentAndARetryContinuesTheTicket() {
        String description = "private customer text SECRET-TICKET-TEXT about a damaged parcel";
        EMBEDDINGS.failWith(503, "{\"error\":\"overloaded: " + description + "\"}");
        ProcessInstance ticket = receive("Damaged parcel", description);

        Incident incident = await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(ticket.getId())
                                .singleResult(),
                        found -> found != null);

        assertThat(incident.getActivityId()).isEqualTo("FindRelatedArticles");
        assertThat(incident.getIncidentMessage())
                .contains("embedding the query with model 'local'")
                .doesNotContain("SECRET-TICKET-TEXT");

        // the service is back: retrying the failed job lets the ticket continue
        EMBEDDINGS.reset();
        managementService.setJobRetries(incident.getConfiguration(), 1);
        Task task = awaitTask(ticket);
        assertThat(task.getTaskDefinitionKey()).isEqualTo("ReplyWithArticles");
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(ticket.getId())
                        .count())
                .isZero();
    }
}
