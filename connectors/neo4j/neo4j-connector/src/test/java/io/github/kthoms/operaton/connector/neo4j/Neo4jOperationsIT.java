/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.operaton.bpm.engine.delegate.BpmnError;

/** Every operation against a real Neo4j. */
class Neo4jOperationsIT extends AbstractNeo4jIT {

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> outputs) {
        return (List<Map<String, Object>>) outputs.get(Neo4jParameters.RESULT);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return (List<Object>) value;
    }

    // ------------------------------------------------------------------ neo4j-query

    @Test
    void queryReturnsRowsAsMapsInColumnOrder() {
        exec("CREATE (:Customer {id: 'c1', name: 'Ada', score: 90}), (:Customer {id: 'c2', name: 'Bob', score: 40})");

        Map<String, Object> out = call(
                Neo4jOperation.QUERY,
                in(
                        "query",
                        "MATCH (c:Customer) WHERE c.score >= $min RETURN c.id AS id, c.name AS name ORDER BY id",
                        "min",
                        50));

        assertThat(rows(out)).containsExactly(Map.of("id", "c1", "name", "Ada"));
        assertThat(rows(out).get(0).keySet()).containsExactly("id", "name");
        assertThat(out)
                .containsEntry(Neo4jParameters.COUNT, 1)
                .containsEntry(Neo4jParameters.TRUNCATED, false)
                .containsEntry(Neo4jParameters.COLUMNS, List.of("id", "name"));
    }

    @Test
    void parametersCanComeInTheParametersMap() {
        exec("CREATE (:Customer {id: 'c1'})");
        Map<String, Object> out = call(
                Neo4jOperation.QUERY,
                in("query", "MATCH (c:Customer {id: $id}) RETURN c.id AS id", "parameters", Map.of("id", "c1")));
        assertThat(rows(out)).hasSize(1);
    }

    @Test
    void anEmptyResultIsAnEmptyList() {
        Map<String, Object> out = call(Neo4jOperation.QUERY, in("query", "MATCH (c:Nothing) RETURN c.id AS id"));
        assertThat(rows(out)).isEmpty();
        assertThat(out).containsEntry(Neo4jParameters.COUNT, 0).containsEntry(Neo4jParameters.TRUNCATED, false);
        // the columns are known even without rows
        assertThat(out).containsEntry(Neo4jParameters.COLUMNS, List.of("id"));
    }

    @Test
    void anEmptyResultCanRaiseABpmnError() {
        assertThatThrownBy(() -> call(
                        Neo4jOperation.QUERY,
                        in("query", "MATCH (c:Nothing) RETURN c", "emptyResultErrorCode", "NOT_FOUND")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND"));
    }

    @Test
    void nodesBecomeMaps() {
        exec("CREATE (:Customer:Vip {id: 'c1', tags: ['a', 'b'], born: date('1990-02-03')})");
        Map<String, Object> node = map(rows(call(Neo4jOperation.QUERY, in("query", "MATCH (c:Customer) RETURN c")))
                .get(0)
                .get("c"));
        assertThat(node.keySet()).containsExactly("elementId", "labels", "properties");
        assertThat(node.get("elementId")).isInstanceOf(String.class);
        assertThat(list(node.get("labels"))).containsExactlyInAnyOrder("Customer", "Vip");
        Map<String, Object> properties = map(node.get("properties"));
        assertThat(properties).containsEntry("id", "c1").containsEntry("born", LocalDate.of(1990, 2, 3));
        assertThat(list(properties.get("tags"))).containsExactly("a", "b");
    }

    @Test
    void relationshipsAndPathsBecomeMaps() {
        exec("CREATE (:Customer {id: 'c1'})-[:PAID {amount: 12}]->(:Account {id: 'a1'})"
                + "-[:PAID {amount: 5}]->(:Account {id: 'a2'})");

        Map<String, Object> relationship = map(rows(call(
                        Neo4jOperation.QUERY,
                        in("query", "MATCH (:Customer)-[r:PAID]->(:Account {id: 'a1'}) RETURN r")))
                .get(0)
                .get("r"));
        assertThat(relationship.keySet())
                .containsExactly("elementId", "type", "startNodeElementId", "endNodeElementId", "properties");
        assertThat(relationship).containsEntry("type", "PAID");
        assertThat(map(relationship.get("properties"))).containsEntry("amount", 12L);

        Map<String, Object> path = map(rows(call(
                        Neo4jOperation.QUERY,
                        in("query", "MATCH p = (:Customer)-[:PAID*2]->(:Account {id: 'a2'}) RETURN p")))
                .get(0)
                .get("p"));
        assertThat(path.keySet()).containsExactly("nodes", "relationships");
        assertThat(list(path.get("nodes"))).hasSize(3);
        assertThat(list(path.get("relationships"))).hasSize(2);
        // path order: the relationships connect the nodes in sequence
        List<Object> nodes = list(path.get("nodes"));
        List<Object> rels = list(path.get("relationships"));
        assertThat(map(rels.get(0)).get("startNodeElementId"))
                .isEqualTo(map(nodes.get(0)).get("elementId"));
        assertThat(map(rels.get(1)).get("endNodeElementId"))
                .isEqualTo(map(nodes.get(2)).get("elementId"));
    }

    @Test
    void valuesKeepTheirTypes() {
        Map<String, Object> row = rows(call(
                        Neo4jOperation.QUERY,
                        in(
                                "query",
                                "RETURN 1 AS i, 1.5 AS d, true AS b, 'x' AS s, null AS n, [1, [2, 3]] AS l,"
                                        + " {a: {b: 1}} AS m, date('2026-01-02') AS day,"
                                        + " datetime('2026-01-02T03:04:05Z') AS ts, duration('P1DT2H') AS dur,"
                                        + " point({x: 1.0, y: 2.0}) AS p2, point({x: 1.0, y: 2.0, z: 3.0}) AS p3")))
                .get(0);
        assertThat(row)
                .containsEntry("i", 1L)
                .containsEntry("d", 1.5d)
                .containsEntry("b", true)
                .containsEntry("s", "x")
                .containsEntry("n", null)
                .containsEntry("l", List.of(1L, List.of(2L, 3L)))
                .containsEntry("m", Map.of("a", Map.of("b", 1L)))
                .containsEntry("day", LocalDate.of(2026, 1, 2));
        assertThat(row.get("ts")).isInstanceOf(ZonedDateTime.class);
        assertThat((ZonedDateTime) row.get("ts")).isEqualTo(ZonedDateTime.parse("2026-01-02T03:04:05Z"));
        assertThat(row.get("dur"))
                .isInstanceOf(String.class)
                .asString()
                .startsWith("P")
                .contains("D");
        assertThat(map(row.get("p2")))
                .containsEntry("x", 1.0)
                .containsEntry("y", 2.0)
                .doesNotContainKey("z");
        assertThat(map(row.get("p3"))).containsEntry("z", 3.0);
        assertThat(map(row.get("p2")).get("srid")).isEqualTo(7203);
    }

    @Test
    void parametersOfEveryNeo4jTypeRoundTrip() {
        Map<String, Object> out = call(
                Neo4jOperation.QUERY,
                in(
                        "query",
                        "RETURN $s AS s, $l AS l, $d AS d, $day AS day, $m AS m, $id AS id, $n AS n, $bytes AS bytes",
                        "s",
                        "text",
                        "l",
                        List.of(1, 2),
                        "d",
                        2.5d,
                        "day",
                        LocalDate.of(2026, 5, 6),
                        "m",
                        Map.of("k", "v"),
                        "id",
                        java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"),
                        "n",
                        null,
                        "bytes",
                        new byte[] {1, 2, 3}));
        Map<String, Object> row = rows(out).get(0);
        assertThat(row)
                .containsEntry("s", "text")
                .containsEntry("l", List.of(1L, 2L))
                .containsEntry("d", 2.5d)
                .containsEntry("day", LocalDate.of(2026, 5, 6))
                .containsEntry("m", Map.of("k", "v"))
                .containsEntry("id", "00000000-0000-0000-0000-000000000001")
                .containsEntry("n", null);
        assertThat((byte[]) row.get("bytes")).containsExactly(1, 2, 3);
    }

    @Test
    void aParameterValueIsDataAndNeverQueryText() {
        exec("CREATE (:Customer {id: 'c1', name: 'Ada'})");
        String hostile = "x' OR 1=1 //";
        Map<String, Object> out = call(
                Neo4jOperation.QUERY,
                in("query", "MATCH (c:Customer) WHERE c.name = $name RETURN c.id AS id", "name", hostile));
        assertThat(rows(out)).isEmpty();
        out = call(
                Neo4jOperation.QUERY,
                in(
                        "query",
                        "MATCH (c:Customer) WHERE c.name = $name RETURN c.id AS id",
                        "name",
                        "Ada' RETURN 'pwned' AS id //"));
        assertThat(rows(out)).isEmpty();
        assertThat(count("MATCH (c:Customer) RETURN count(c)")).isEqualTo(1);
    }

    @Test
    void moreRowsThanTheLimitFailUnlessTruncateIsSet() {
        exec("UNWIND range(1, 5) AS i CREATE (:Item {n: i})");

        assertThatThrownBy(() -> call(
                        Neo4jOperation.QUERY, in("query", "MATCH (i:Item) RETURN i.n AS n ORDER BY n", "maxRows", 3)))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("more than 3 rows")
                .hasMessageContaining("truncate=true");

        Map<String, Object> out = call(
                Neo4jOperation.QUERY,
                in("query", "MATCH (i:Item) RETURN i.n AS n ORDER BY n", "maxRows", 3, "truncate", true));
        assertThat(rows(out)).extracting(r -> r.get("n")).containsExactly(1L, 2L, 3L);
        assertThat(out).containsEntry(Neo4jParameters.TRUNCATED, true).containsEntry(Neo4jParameters.COUNT, 3);
    }

    @Test
    void exactlyTheLimitIsNotTruncated() {
        exec("UNWIND range(1, 3) AS i CREATE (:Item {n: i})");
        Map<String, Object> out =
                call(Neo4jOperation.QUERY, in("query", "MATCH (i:Item) RETURN i.n AS n", "maxRows", 3));
        assertThat(rows(out)).hasSize(3);
        assertThat(out).containsEntry(Neo4jParameters.TRUNCATED, false);
    }

    @Test
    void maxRowsMustBeBetweenOneAndTheLimitOfTheConnection() {
        exec("UNWIND range(1, 12) AS i CREATE (:Item {n: i})");
        Neo4jConnectionProperties small = properties(neo4j);
        small.setMaxRowsLimit(10);
        small.setDefaultMaxRows(10);
        try (Neo4jDriverRegistry limited = new Neo4jDriverRegistry(Map.of("default", small), Map.of())) {
            Neo4jOperations limitedOperations = new Neo4jOperations(limited);
            // the limit itself passes (and 12 rows are more than 10: truncated)
            Map<String, Object> out = limitedOperations.execute(
                    Neo4jOperation.QUERY,
                    in("query", "MATCH (i:Item) RETURN i.n AS n", "maxRows", 10, "truncate", true),
                    Map.of());
            assertThat(rows(out)).hasSize(10);
            // one above the limit, zero (no longer "unbounded") and a negative number are refused before the call
            for (int refused : new int[] {11, 0, -1}) {
                assertThatThrownBy(() -> limitedOperations.execute(
                                Neo4jOperation.QUERY,
                                in("query", "MATCH (i:Item) RETURN i.n AS n", "maxRows", refused),
                                Map.of()))
                        .isInstanceOf(Neo4jConnectorException.class)
                        .hasMessageContaining("'maxRows'");
            }
            // the connection default applies when the call gives none
            assertThatThrownBy(() -> limitedOperations.execute(
                            Neo4jOperation.QUERY, in("query", "MATCH (i:Item) RETURN i.n AS n"), Map.of()))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("more than 10 rows");
        }
    }

    @Test
    void aTimeoutThatCannotBeBoundedIsRefused() {
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "RETURN 1", "timeout", 0)))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'timeout' must be positive");
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "RETURN 1", "timeout", "PT1H")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("call-timeout");
    }

    @Test
    void theTimeoutAcceptsAnIsoDurationOrWholeSeconds() {
        for (Object timeout : new Object[] {"PT10S", "10", 10, Duration.ofSeconds(10)}) {
            assertThat(call(Neo4jOperation.VALUE, in("query", "RETURN 1", "timeout", timeout)))
                    .containsEntry(Neo4jParameters.VALUE, 1L);
        }
        // a short ISO timeout really is the server-side transaction timeout
        assertThatThrownBy(() -> call(
                        Neo4jOperation.QUERY,
                        in(
                                "query",
                                "UNWIND range(1, 2000000000) AS x WITH x WHERE x % 7 = 0 RETURN count(x) AS c",
                                "timeout",
                                "PT1S")))
                .isInstanceOfSatisfying(
                        Neo4jConnectorException.class,
                        e -> assertThat(e.getCode()).contains("Transaction"));
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "RETURN 1", "timeout", "soon")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'timeout'");
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "RETURN 1", "timeout", "PT-5S")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("negative");
    }

    @Test
    void aQueryCannotWrite() {
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in("query", "CREATE (:Customer {id: 'c1'}) RETURN 1")))
                .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                    assertThat(e.getCode()).startsWith("Neo.ClientError");
                    assertThat(e.getMessage()).contains("neo4j-query", "connection 'default'");
                });
        assertThat(count("MATCH (n) RETURN count(n)")).isZero();
    }

    @Test
    void aValueQueryCannotWriteEither() {
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "CREATE (n:Customer) RETURN 1")))
                .isInstanceOf(Neo4jConnectorException.class);
        assertThat(count("MATCH (n) RETURN count(n)")).isZero();
    }

    @Test
    void resultsAreBoundedByDepthAndValueCount() {
        Neo4jConnectionProperties tight = properties(neo4j);
        tight.setMaxDepth(3);
        tight.setMaxValues(20);
        try (Neo4jDriverRegistry limited = new Neo4jDriverRegistry(Map.of("default", tight), Map.of())) {
            Neo4jOperations bounded = new Neo4jOperations(limited);
            assertThat(rows(bounded.execute(Neo4jOperation.QUERY, in("query", "RETURN [[1]] AS l"), Map.of())))
                    .hasSize(1);
            assertThatThrownBy(
                            () -> bounded.execute(Neo4jOperation.QUERY, in("query", "RETURN [[[[1]]]] AS l"), Map.of()))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("max-depth (3)");
            assertThatThrownBy(() ->
                            bounded.execute(Neo4jOperation.QUERY, in("query", "RETURN range(1, 50) AS l"), Map.of()))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("max-values (20)");
        }
    }

    // ------------------------------------------------------------------ errors

    @Test
    void aSyntaxErrorFailsWithTheStatusCodeAndNoQueryText() {
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in("query", "MATCH (n RETURN secretword")))
                .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("Neo.ClientError.Statement.SyntaxError");
                    assertThat(e.getMessage()).contains("Neo.ClientError.Statement.SyntaxError");
                    assertThat(e.getMessage()).doesNotContain("secretword");
                    assertThat(e.getCause()).isInstanceOf(RuntimeException.class);
                    assertThat(e.getCause().getMessage()).contains("Neo.ClientError.Statement.SyntaxError");
                    for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
                        assertThat(String.valueOf(cause.getMessage())).doesNotContain("secretword");
                    }
                });
    }

    @Test
    void aMissingParameterFails() {
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in("query", "RETURN $missing AS m")))
                .isInstanceOfSatisfying(
                        Neo4jConnectorException.class,
                        e -> assertThat(e.getCode()).isEqualTo("Neo.ClientError.Statement.ParameterMissing"));
    }

    @Test
    void aUnknownDatabaseFailsAndNamesIt() {
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in("query", "RETURN 1", "database", "nosuchdb")))
                .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("Neo.ClientError.Database.DatabaseNotFound");
                    assertThat(e.getMessage()).contains("database nosuchdb");
                });
    }

    @Test
    void theDatabaseOfACallDefaultsToTheConnectionsAndCanBeOverridden() {
        Neo4jConnectionProperties pinned = properties(neo4j);
        pinned.setDatabase("nosuchdb");
        try (Neo4jDriverRegistry other = new Neo4jDriverRegistry(Map.of("default", pinned), Map.of())) {
            Neo4jOperations pinnedOperations = new Neo4jOperations(other);
            assertThatThrownBy(() -> pinnedOperations.execute(Neo4jOperation.QUERY, in("query", "RETURN 1"), Map.of()))
                    .hasMessageContaining("database nosuchdb");
            assertThat(rows(pinnedOperations.execute(
                            Neo4jOperation.QUERY, in("query", "RETURN 1 AS x", "database", "neo4j"), Map.of())))
                    .hasSize(1);
        }
    }

    @Test
    void wrongCredentialsFailWithoutQuotingThem() {
        Neo4jConnectionProperties wrong = properties(neo4j);
        wrong.setPassword("wrong-password-xyz");
        try (Neo4jDriverRegistry other = new Neo4jDriverRegistry(Map.of("default", wrong), Map.of())) {
            assertThatThrownBy(() ->
                            new Neo4jOperations(other).execute(Neo4jOperation.QUERY, in("query", "RETURN 1"), Map.of()))
                    .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                        assertThat(e.getCode()).isEqualTo("Neo.ClientError.Security.Unauthorized");
                        assertThat(e.getMessage()).doesNotContain("wrong-password-xyz", neo4j.getBoltUrl());
                    });
        }
    }

    @Test
    void aDatabaseErrorMessageNeverQuotesTheOffendingValue() {
        exec("CREATE CONSTRAINT customer_id FOR (c:Customer) REQUIRE c.id IS UNIQUE");
        exec("CREATE (:Customer {id: 'duplicate-secret-value'})");
        assertThatThrownBy(() -> call(
                        Neo4jOperation.WRITE,
                        in("query", "CREATE (:Customer {id: $id})", "id", "duplicate-secret-value")))
                .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("Neo.ClientError.Schema.ConstraintValidationFailed");
                    assertThat(e.getMessage()).doesNotContain("duplicate-secret-value");
                    assertThat(e.getCause()).isNotNull();
                    for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
                        assertThat(String.valueOf(cause.getMessage()))
                                .contains(cause == e.getCause() ? "ConstraintValidationFailed" : "")
                                .doesNotContain("duplicate-secret-value");
                    }
                });
        assertThat(count("MATCH (c:Customer) RETURN count(c)")).isEqualTo(1);
    }

    @Test
    void aSlowQueryIsStoppedByTheTransactionTimeout() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> call(
                        Neo4jOperation.QUERY,
                        in(
                                "query",
                                "UNWIND range(1, 2000000000) AS x WITH x WHERE x % 7 = 0 RETURN count(x) AS c",
                                "timeout",
                                1)))
                .isInstanceOfSatisfying(
                        Neo4jConnectorException.class,
                        e -> assertThat(e.getCode()).contains("Transaction"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(30));
    }

    @Test
    void anInputThatTheOperationDoesNotReadFails() {
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in("query", "RETURN 1", "allowEmpty", true)))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'allowEmpty' is not used by neo4j-query");
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "RETURN 1", "maxRows", 1)))
                .hasMessageContaining("'maxRows' is not used by neo4j-value");
        assertThatThrownBy(() -> call(Neo4jOperation.WRITE, in("query", "CREATE (n)", "truncate", true)))
                .hasMessageContaining("'truncate' is not used by neo4j-write");
    }

    @Test
    void aQueryIsRequiredAndAConnectionMustExist() {
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in()))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'query' is required");
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in("query", "  ")))
                .hasMessageContaining("'query' is required");
        assertThatThrownBy(() -> call(Neo4jOperation.QUERY, in("query", "RETURN 1", "connection", "other")))
                .hasMessageContaining("No Neo4j connection named 'other'");
    }

    @Test
    void aParameterWithoutANeo4jTypeFailsBeforeAnythingIsSent() {
        assertThatThrownBy(() ->
                        call(Neo4jOperation.WRITE, in("query", "CREATE (:Price {v: $v})", "v", new BigDecimal("1.10"))))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'v'")
                .hasMessageContaining("BigDecimal");
        assertThat(count("MATCH (p:Price) RETURN count(p)")).isZero();
    }

    // ------------------------------------------------------------------ neo4j-write

    @Test
    void writeReturnsTheCounters() {
        Map<String, Object> out = call(
                Neo4jOperation.WRITE,
                in(
                        "query",
                        "CREATE (c:Customer {id: $id, name: $name})-[:PLACED]->(:Order {id: 'o1'})",
                        "id",
                        "c1",
                        "name",
                        "Ada"));

        Map<String, Object> counters = map(out.get(Neo4jParameters.COUNTERS));
        assertThat(counters)
                .containsEntry("nodesCreated", 2)
                .containsEntry("relationshipsCreated", 1)
                .containsEntry("propertiesSet", 3)
                .containsEntry("labelsAdded", 2)
                .containsEntry("nodesDeleted", 0)
                .containsEntry("relationshipsDeleted", 0)
                .containsEntry("labelsRemoved", 0)
                .containsEntry("containsUpdates", true);
        assertThat(counters.keySet())
                .contains("indexesAdded", "indexesRemoved", "constraintsAdded", "constraintsRemoved");
        // no RETURN: no rows
        assertThat(rows(out)).isEmpty();
        assertThat(out).containsEntry(Neo4jParameters.COUNT, 0).containsEntry(Neo4jParameters.TRUNCATED, false);
        assertThat(count("MATCH (:Customer {id: 'c1', name: 'Ada'})-[:PLACED]->(:Order) RETURN count(*)"))
                .isEqualTo(1);
    }

    @Test
    void writeCanReturnRows() {
        Map<String, Object> out = call(
                Neo4jOperation.WRITE,
                in("query", "CREATE (c:Customer {id: $id}) RETURN c.id AS id, c AS node", "id", "c9"));
        assertThat(rows(out)).hasSize(1);
        assertThat(rows(out).get(0)).containsEntry("id", "c9");
        assertThat(map(rows(out).get(0).get("node")).get("labels")).isEqualTo(List.of("Customer"));
        assertThat(out).containsEntry(Neo4jParameters.COLUMNS, List.of("id", "node"));
    }

    @Test
    void writeWithMergeIsIdempotent() {
        Map<String, Object> first =
                call(Neo4jOperation.WRITE, in("query", "MERGE (c:Customer {id: $id}) SET c.seen = true", "id", "c1"));
        Map<String, Object> second =
                call(Neo4jOperation.WRITE, in("query", "MERGE (c:Customer {id: $id}) SET c.seen = true", "id", "c1"));
        assertThat(map(first.get(Neo4jParameters.COUNTERS))).containsEntry("nodesCreated", 1);
        assertThat(map(second.get(Neo4jParameters.COUNTERS))).containsEntry("nodesCreated", 0);
        assertThat(count("MATCH (c:Customer) RETURN count(c)")).isEqualTo(1);
    }

    @Test
    void writeReportsDeletesAndSchemaChanges() {
        exec("CREATE (:Customer {id: 'c1'})-[:KNOWS]->(:Customer {id: 'c2'})");
        Map<String, Object> deleted = call(Neo4jOperation.WRITE, in("query", "MATCH (c:Customer) DETACH DELETE c"));
        assertThat(map(deleted.get(Neo4jParameters.COUNTERS)))
                .containsEntry("nodesDeleted", 2)
                .containsEntry("relationshipsDeleted", 1);

        Map<String, Object> schema = call(
                Neo4jOperation.WRITE, in("query", "CREATE CONSTRAINT person_id FOR (p:Person) REQUIRE p.id IS UNIQUE"));
        assertThat(map(schema.get(Neo4jParameters.COUNTERS))).containsEntry("constraintsAdded", 1);
    }

    @Test
    void aFailedWriteRollsBackCompletely() {
        exec("CREATE CONSTRAINT customer_id FOR (c:Customer) REQUIRE c.id IS UNIQUE");
        assertThatThrownBy(() ->
                        call(Neo4jOperation.WRITE, in("query", "CREATE (:Customer {id: 'a'}), (:Customer {id: 'a'})")))
                .isInstanceOf(Neo4jConnectorException.class);
        assertThat(count("MATCH (c:Customer) RETURN count(c)")).isZero();
    }

    @Test
    void returnedRowsOverTheLimitAreCutAfterTheCommitNotFailed() {
        Map<String, Object> out = call(
                Neo4jOperation.WRITE,
                in("query", "UNWIND range(1, 5) AS i CREATE (n:Item {n: i}) RETURN n.n AS n", "maxRows", 2));
        // ERR-9: the write is committed, so the call completes with the first rows and truncated=true
        assertThat(count("MATCH (i:Item) RETURN count(i)")).isEqualTo(5);
        assertThat(rows(out)).hasSize(2);
        assertThat(out).containsEntry(Neo4jParameters.TRUNCATED, true);
        assertThat(map(out.get(Neo4jParameters.COUNTERS))).containsEntry("nodesCreated", 5);
    }

    @Test
    void rowsThatCannotBeMappedAfterTheCommitLeaveTheRowOutputsNullAndDoNotFailTheCall() {
        Neo4jConnectionProperties tight = properties(neo4j);
        tight.setMaxValues(3);
        try (Neo4jDriverRegistry limited = new Neo4jDriverRegistry(Map.of("default", tight), Map.of())) {
            Map<String, Object> out = new Neo4jOperations(limited)
                    .execute(
                            Neo4jOperation.WRITE,
                            in("query", "CREATE (n:Customer {id: 'c1'}) RETURN range(1, 10) AS numbers"),
                            Map.of());

            // committed, and the call did not fail
            assertThat(count("MATCH (c:Customer) RETURN count(c)")).isEqualTo(1);
            assertThat(map(out.get(Neo4jParameters.COUNTERS))).containsEntry("nodesCreated", 1);
            assertThat(out)
                    .containsEntry(Neo4jParameters.RESULT, null)
                    .containsEntry(Neo4jParameters.COUNT, null)
                    .containsEntry(Neo4jParameters.TRUNCATED, null)
                    .containsEntry(Neo4jParameters.COLUMNS, null);
        }
    }

    @Test
    void theWarnAfterTheCommitNamesTheExceptionClassAndNeverItsMessage() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(Neo4jOperations.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Neo4jConnectionProperties tight = properties(neo4j);
        tight.setMaxValues(3);
        try (Neo4jDriverRegistry limited = new Neo4jDriverRegistry(Map.of("default", tight), Map.of())) {
            new Neo4jOperations(limited)
                    .execute(
                            Neo4jOperation.WRITE,
                            in("query", "CREATE (n:Customer {id: 'c1'}) RETURN range(1, 10) AS numbers"),
                            Map.of());
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list)
                .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                .singleElement()
                .satisfies(e -> {
                    assertThat(e.getFormattedMessage())
                            .contains("committed")
                            .contains(Neo4jConnectorException.class.getName())
                            .doesNotContain("max-values");
                    assertThat(e.getThrowableProxy()).isNull();
                });
    }

    // ------------------------------------------------------------------ neo4j-value

    @Test
    void valueReturnsTheSingleValue() {
        exec("CREATE (:Customer {id: 'c1', score: 90, name: 'Ada'})");
        assertThat(call(Neo4jOperation.VALUE, in("query", "MATCH (c:Customer) RETURN c.score AS s"))
                        .get(Neo4jParameters.VALUE))
                .isEqualTo(90L);
        assertThat(call(Neo4jOperation.VALUE, in("query", "MATCH (c:Customer {id: $id}) RETURN c.name", "id", "c1"))
                        .get(Neo4jParameters.VALUE))
                .isEqualTo("Ada");
        assertThat(call(Neo4jOperation.VALUE, in("query", "MATCH (c:Customer) RETURN count(c)"))
                        .get(Neo4jParameters.VALUE))
                .isEqualTo(1L);
        assertThat(map(call(Neo4jOperation.VALUE, in("query", "MATCH (c:Customer) RETURN c"))
                                .get(Neo4jParameters.VALUE))
                        .get("labels"))
                .isEqualTo(List.of("Customer"));
    }

    @Test
    void aNullValueIsAValue() {
        assertThat(call(Neo4jOperation.VALUE, in("query", "RETURN null AS v")))
                .containsEntry(Neo4jParameters.VALUE, null);
    }

    @Test
    void valueWithoutARowFailsUnlessAllowEmpty() {
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "MATCH (c:Nothing) RETURN c.id")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("allowEmpty=true");
        assertThat(call(Neo4jOperation.VALUE, in("query", "MATCH (c:Nothing) RETURN c.id", "allowEmpty", true)))
                .containsEntry(Neo4jParameters.VALUE, null);
    }

    @Test
    void valueWithoutARowCanRaiseABpmnErrorWhichWinsOverAllowEmpty() {
        assertThatThrownBy(() -> call(
                        Neo4jOperation.VALUE,
                        in(
                                "query",
                                "MATCH (c:Nothing) RETURN c.id",
                                "allowEmpty",
                                true,
                                "emptyResultErrorCode",
                                "GONE")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GONE"));
    }

    @Test
    void valueFailsForSeveralRowsOrColumns() {
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "UNWIND [1, 2] AS x RETURN x")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("more");
        assertThatThrownBy(() -> call(Neo4jOperation.VALUE, in("query", "RETURN 1 AS a, 2 AS b")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("exactly one column");
    }

    @Test
    void aGivenDriverServesTheCalls() {
        try (Driver driver = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", PASSWORD))) {
            Neo4jDriverRegistry borrowed = new Neo4jDriverRegistry(Map.of(), Map.of("default", driver));
            assertThat(new Neo4jOperations(borrowed)
                            .execute(Neo4jOperation.VALUE, in("query", "RETURN 7"), Map.of())
                            .get(Neo4jParameters.VALUE))
                    .isEqualTo(7L);
            borrowed.close();
            assertThat(driver.session().run("RETURN 1").single().get(0).asLong())
                    .isEqualTo(1L);
        }
    }
}
