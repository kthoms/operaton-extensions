/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the payment-check process end to end: PostgreSQL for the engine, Neo4j (seeded by the application) for the graph. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    /** A throwaway of the test container. */
    static final String PASSWORD = "test-password-123";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static Neo4jContainer neo4j = new Neo4jContainer("neo4j:5")
            .withAdminPassword(PASSWORD)
            .withEnv("NEO4J_server_memory_heap_max__size", "512m");

    @DynamicPropertySource
    static void graph(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.neo4j.connections.default.uri", neo4j::getBoltUrl);
        registry.add("operaton.extensions.connector.neo4j.connections.default.password", () -> PASSWORD);
    }

    static Driver driver;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    private static Driver driver() {
        if (driver == null) {
            driver = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", PASSWORD));
        }
        return driver;
    }

    @AfterAll
    static void closeDriver() {
        if (driver != null) {
            driver.close();
        }
    }

    /** Removes the payments of earlier tests; the seeded customers, devices and history stay. */
    @BeforeEach
    void resetPayments() {
        try (Session session = driver().session()) {
            session.run("MATCH (p:Payment) WHERE NOT p.id STARTS WITH 'P-HISTORY-' DETACH DELETE p")
                    .consume();
            session.run("MATCH (c:Customer) WHERE NOT c.id STARTS WITH 'C-' DETACH DELETE c")
                    .consume();
        }
    }

    private long count(String cypher, Object... keysAndValues) {
        Map<String, Object> parameters = new java.util.HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        try (Session session = driver().session()) {
            return session.run(cypher, parameters).single().get(0).asLong();
        }
    }

    private String status(String paymentId) {
        try (Session session = driver().session()) {
            return session.run("MATCH (p:Payment {id: $id}) RETURN p.status", Map.of("id", paymentId))
                    .single()
                    .get(0)
                    .asString();
        }
    }

    private ProcessInstance check(String paymentId, String customerId) {
        return runtimeService.startProcessInstanceByKey(
                "payment-check",
                Map.of("paymentId", paymentId, "customerId", customerId, "merchantId", "M-1", "amountCents", 12_990L));
    }

    private String endEvent(ProcessInstance instance) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .filter(id -> id.equals("paymentApproved") || id.equals("paymentHeld"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aPaymentOfACustomerWithoutSuspiciousLinksIsApproved() {
        ProcessInstance instance = check("P-1", "C-1");

        assertThat(instance.isEnded()).isTrue();
        assertThat(endEvent(instance)).isEqualTo("paymentApproved");
        assertThat(status("P-1")).isEqualTo("APPROVED");
        assertThat(
                        count(
                                "MATCH (:Customer {id: 'C-1'})-[:MADE]->(:Payment {id: 'P-1'})-[:TO]->(:Merchant {id: 'M-1'}) RETURN count(*)"))
                .isEqualTo(1);
        assertThat(count("MATCH (p:Payment {id: 'P-1'}) RETURN p.amountCents")).isEqualTo(12_990L);
    }

    @Test
    void aCustomerSharingADeviceWithAFlaggedCustomerIsHeldForReview() {
        ProcessInstance instance = check("P-2", "C-2");

        assertThat(endEvent(instance)).isEqualTo("paymentHeld");
        assertThat(status("P-2")).isEqualTo("HELD");
        // the path the model found is in the variable history: customer, device, flagged customer
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("links")
                        .singleResult()
                        .getValue())
                .asList()
                .hasSize(1);
    }

    @Test
    void aCustomerWithManyPaymentsIsHeldForReview() {
        ProcessInstance instance = check("P-3", "C-3");

        assertThat(endEvent(instance)).isEqualTo("paymentHeld");
        assertThat(status("P-3")).isEqualTo("HELD");
    }

    @Test
    void runningTheSamePaymentAgainIsRetrySafe() {
        // a job retry or a restart after an incident runs the same steps with the same inputs again
        check("P-RETRY", "C-1");
        ProcessInstance again = check("P-RETRY", "C-1");

        assertThat(endEvent(again)).isEqualTo("paymentApproved");
        assertThat(count("MATCH (p:Payment {id: 'P-RETRY'}) RETURN count(p)")).isEqualTo(1);
        assertThat(count("MATCH (:Customer {id: 'C-1'})-[r:MADE]->(:Payment {id: 'P-RETRY'}) RETURN count(r)"))
                .isEqualTo(1);
    }

    @Test
    void anInjectionAttemptInTheCustomerIdIsJustAnUnknownCustomerId() {
        String hostile = "C-1'}) MATCH (x) DETACH DELETE x //";
        long before = count("MATCH (n) RETURN count(n)");

        ProcessInstance instance = check("P-INJ", hostile);

        assertThat(endEvent(instance)).isEqualTo("paymentApproved");
        assertThat(count("MATCH (c:Customer {id: $id}) RETURN count(c)", "id", hostile))
                .isEqualTo(1);
        // the graph only gained the payment, the customer and nothing was deleted
        assertThat(count("MATCH (n) RETURN count(n)")).isGreaterThanOrEqualTo(before + 2);
        assertThat(count("MATCH (c:Customer {id: 'C-666'}) RETURN count(c)")).isEqualTo(1);
    }

    @Test
    void aMissingPaymentIdFailsTheProcessAndWritesNothing() {
        long before = count("MATCH (n) RETURN count(n)");

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey(
                        "payment-check", Map.of("customerId", "C-1", "merchantId", "M-1", "amountCents", 1L)))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("paymentId");
        // the start fails synchronously (no incident): no instance is left, and Neo4j was never called
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("payment-check")
                        .active()
                        .count())
                .isZero();
        assertThat(count("MATCH (n) RETURN count(n)")).isEqualTo(before);
    }
}
