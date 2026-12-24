/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.neo4j.internal.RedactedCause;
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
        properties.setCallTimeout(Duration.ofMinutes(6));
        registry = new Neo4jDriverRegistry(Map.of("default", properties), Map.of());
        raw = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", AbstractNeo4jIT.PASSWORD));
    }

    @AfterEach
    void stop() {
        raw.close();
        registry.close();
        neo4j.stop();
    }

    private void awaitRunning(String marker) {
        await("the slow statement starts")
                .atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    try (Session session = raw.session()) {
                        return session.run(
                                                "SHOW TRANSACTIONS YIELD currentQuery WHERE currentQuery CONTAINS $marker"
                                                        + " AND NOT currentQuery STARTS WITH 'SHOW'"
                                                        + " RETURN count(*) AS c",
                                                Map.of("marker", marker))
                                        .single()
                                        .get("c")
                                        .asLong()
                                > 0;
                    }
                });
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

    private static final Duration PAUSE_DEADLINE = Duration.ofSeconds(20);

    /** The connection stays open but Neo4j stops answering: only the client-side deadline can end the call. */
    private Throwable pauseNeo4jWhileRunning(Neo4jOperation operation, String query, String marker) throws Exception {
        Neo4jConnectionProperties properties = AbstractNeo4jIT.properties(neo4j);
        properties.setDefaultTimeout(PAUSE_DEADLINE);
        properties.setCallTimeout(PAUSE_DEADLINE);
        try (Neo4jDriverRegistry bounded = new Neo4jDriverRegistry(Map.of("default", properties), Map.of())) {
            long start = System.nanoTime();
            CompletableFuture<Object> call = CompletableFuture.supplyAsync(() ->
                    new Neo4jOperations(bounded).execute(operation, AbstractNeo4jIT.in("query", query), Map.of()));
            awaitRunning(marker);
            neo4j.getDockerClient().pauseContainerCmd(neo4j.getContainerId()).exec();
            try {
                call.get(PAUSE_DEADLINE.plusSeconds(30).toSeconds(), TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(PAUSE_DEADLINE.plusSeconds(30));
                return e.getCause();
            } finally {
                neo4j.getDockerClient()
                        .unpauseContainerCmd(neo4j.getContainerId())
                        .exec();
            }
            throw new AssertionError("the call did not fail although Neo4j stopped answering");
        }
    }

    @Test
    void aReadAgainstAServerThatStoppedAnsweringFailsAtTheCallTimeout() throws Exception {
        Throwable failure = pauseNeo4jWhileRunning(Neo4jOperation.QUERY, SLOW_READ, "slowread");

        assertThat(failure)
                .isInstanceOfSatisfying(
                        Neo4jConnectorException.class,
                        e -> assertThat(e.getMessage())
                                .contains("neo4j-query on connection 'default'")
                                .contains("call-timeout")
                                .doesNotContain("may or may not"));
    }

    @Test
    void aWriteAgainstAServerThatStoppedAnsweringFailsAtTheCallTimeoutAndMayHaveBeenCommitted() throws Exception {
        Throwable failure = pauseNeo4jWhileRunning(Neo4jOperation.WRITE, SLOW_WRITE, "Slow");

        assertThat(failure)
                .isInstanceOfSatisfying(
                        Neo4jConnectorException.class,
                        e -> assertThat(e.getMessage())
                                .contains("neo4j-write on connection 'default'")
                                .contains("call-timeout")
                                .contains("may or may not have been committed"));
    }

    @Test
    void aFullPoolFailsTheNextCallAtTheConnectionAcquisitionTimeoutInsteadOfHanging() throws Exception {
        Neo4jConnectionProperties properties = AbstractNeo4jIT.properties(neo4j);
        properties.setMaxPoolSize(1);
        properties.setConnectionAcquisitionTimeout(Duration.ofSeconds(3));
        properties.setDefaultTimeout(PAUSE_DEADLINE);
        properties.setCallTimeout(PAUSE_DEADLINE);
        try (Neo4jDriverRegistry small = new Neo4jDriverRegistry(Map.of("default", properties), Map.of())) {
            CompletableFuture<Object> holder = CompletableFuture.supplyAsync(() -> new Neo4jOperations(small)
                    .execute(Neo4jOperation.QUERY, AbstractNeo4jIT.in("query", SLOW_READ), Map.of()));
            awaitRunning("slowread");
            neo4j.getDockerClient().pauseContainerCmd(neo4j.getContainerId()).exec();
            try {
                long start = System.nanoTime();
                assertThatThrownBy(() -> new Neo4jOperations(small)
                                .execute(Neo4jOperation.VALUE, AbstractNeo4jIT.in("query", "RETURN 1"), Map.of()))
                        .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                            assertThat(e.getMessage())
                                    .contains("neo4j-value on connection 'default'")
                                    .doesNotContain("call-timeout");
                            // the driver's own failure for a full pool, not the client-side deadline
                            assertThat(e.getCause()).isInstanceOf(RedactedCause.class);
                            assertThat(e.getCause().getMessage())
                                    .isEqualTo("org.neo4j.driver.exceptions.ClientException (N/A)");
                        });
                assertThat(Duration.ofNanos(System.nanoTime() - start))
                        .isGreaterThanOrEqualTo(Duration.ofMillis(2500))
                        .isLessThan(Duration.ofSeconds(15));
            } finally {
                neo4j.getDockerClient()
                        .unpauseContainerCmd(neo4j.getContainerId())
                        .exec();
                // the held call fails at the call-timeout or finishes after the unpause: either ends it
                holder.handle((result, error) -> null)
                        .get(PAUSE_DEADLINE.plusSeconds(30).toSeconds(), TimeUnit.SECONDS);
            }
        }
    }
}
