/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.testcontainers.neo4j.Neo4jContainer;

/**
 * The server goes away while a call is in flight: Neo4j is killed (the Docker client of Testcontainers) while a slow
 * statement runs. A write then reports that it may or may not have been committed; a read does not say that. Every
 * test has its own Neo4j, because the test kills it.
 */
class Neo4jConnectionLossIT {

    private static final String SLOW_WRITE =
            "CREATE (:Slow) WITH 1 AS x UNWIND range(1, 2000000000) AS i WITH x, sum(i) AS s RETURN s";
    private static final String SLOW_READ = "UNWIND range(1, 2000000000) AS i WITH sum(i) AS s RETURN s AS slowread";

    private Neo4jContainer neo4j;
    private Neo4jDriverRegistry registry;
    private Driver raw;

    @BeforeEach
    void start() {
        neo4j = AbstractNeo4jIT.newContainer();
        neo4j.start();
        Neo4jConnectionProperties properties = AbstractNeo4jIT.properties(neo4j);
        properties.setConnectTimeout(Duration.ofSeconds(2));
        properties.setConnectionAcquisitionTimeout(Duration.ofSeconds(2));
        properties.setMaxTransactionRetryTime(Duration.ofSeconds(1));
        properties.setDefaultTimeout(Duration.ofMinutes(5));
        registry = new Neo4jDriverRegistry(Map.of("default", properties), Map.of());
        raw = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", AbstractNeo4jIT.PASSWORD));
    }

    @AfterEach
    void stop() {
        raw.close();
        registry.close();
        neo4j.stop();
    }

    private void awaitRunning(String marker) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            try (Session session = raw.session()) {
                long running = session.run(
                                "SHOW TRANSACTIONS YIELD currentQuery WHERE currentQuery CONTAINS $marker"
                                        + " AND NOT currentQuery STARTS WITH 'SHOW'"
                                        + " RETURN count(*) AS c",
                                Map.of("marker", marker))
                        .single()
                        .get("c")
                        .asLong();
                if (running > 0) {
                    return;
                }
            }
            Thread.sleep(200);
        }
        throw new AssertionError("the slow statement did not start");
    }

    private Throwable killNeo4jWhileRunning(Neo4jOperation operation, String query, String marker) throws Exception {
        CompletableFuture<Object> call = CompletableFuture.supplyAsync(
                () -> new Neo4jOperations(registry).execute(operation, AbstractNeo4jIT.in("query", query), Map.of()));
        awaitRunning(marker);
        neo4j.getDockerClient().killContainerCmd(neo4j.getContainerId()).exec();
        try {
            call.get(120, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return e.getCause();
        }
        throw new AssertionError("the call did not fail although Neo4j was killed");
    }

    @Test
    void aWriteWhoseConnectionIsLostSaysItMayOrMayNotHaveBeenCommitted() throws Exception {
        Throwable failure = killNeo4jWhileRunning(Neo4jOperation.WRITE, SLOW_WRITE, "Slow");

        assertThat(failure)
                .isInstanceOfSatisfying(
                        Neo4jConnectorException.class,
                        e -> assertThat(e.getMessage())
                                .contains("neo4j-write on connection 'default'")
                                .contains("the connection was lost, so the write may or may not have been committed"));
    }

    @Test
    void aReadWhoseConnectionIsLostFailsWithoutThatClaim() throws Exception {
        Throwable failure = killNeo4jWhileRunning(Neo4jOperation.QUERY, SLOW_READ, "slowread");

        assertThat(failure)
                .isInstanceOfSatisfying(
                        Neo4jConnectorException.class,
                        e -> assertThat(e.getMessage())
                                .contains("neo4j-query on connection 'default'")
                                .doesNotContain("may or may not"));
    }
}
