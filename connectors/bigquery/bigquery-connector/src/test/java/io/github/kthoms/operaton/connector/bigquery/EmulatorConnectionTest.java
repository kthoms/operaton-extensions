/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.cloud.bigquery.StandardSQLTypeName;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import io.github.kthoms.operaton.connector.bigquery.internal.CallContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The three operations against the BigQuery emulator, through the same entry point the connectors use
 * ({@link BigqueryAction}): happy paths, row and byte caps, hostile input.
 */
class EmulatorConnectionTest {

    static String dataset;
    static BigqueryConnectionRegistry registry;

    @BeforeAll
    static void setUp() {
        dataset = EmulatorSupport.newDataset();
        EmulatorSupport.newTable(
                dataset,
                "people",
                "id",
                StandardSQLTypeName.INT64,
                "name",
                StandardSQLTypeName.STRING,
                "score",
                StandardSQLTypeName.FLOAT64,
                "joined",
                StandardSQLTypeName.TIMESTAMP);
        EmulatorSupport.seed(
                dataset,
                "people",
                List.of(
                        Map.of("id", 1, "name", "Ada", "score", 1.5, "joined", "2026-02-01T08:00:00Z"),
                        Map.of("id", 2, "name", "Grace", "score", 2.5, "joined", "2026-02-02T08:00:00Z"),
                        Map.of("id", 3, "name", "Linus", "score", 3.5, "joined", "2026-02-03T08:00:00Z"),
                        Map.of("id", 4, "name", "Margaret", "score", 4.5, "joined", "2026-02-04T08:00:00Z"),
                        Map.of("id", 5, "name", "Dennis", "score", 5.5, "joined", "2026-02-05T08:00:00Z")));
        registry = new BigqueryConnectionRegistry(Map.of("test", connection(null)), "test");
    }

    @AfterAll
    static void tearDown() {
        registry.close();
    }

    static BigqueryConnectionConfig connection(java.util.function.Consumer<BigqueryConnectionConfig> tweak) {
        BigqueryConnectionConfig config = EmulatorSupport.config();
        config.setAllowInlineQueries(true);
        config.setMaxRowLimit(100);
        config.setDefaultRowLimit(3);
        if (tweak != null) {
            tweak.accept(config);
        }
        return config;
    }

    static Map<String, Object> run(BigqueryConnectionRegistry r, BigqueryAction action, Map<String, Object> params) {
        return action.execute(r, params, CallContext.none(), true);
    }

    static Map<String, Object> query(String sql, Map<String, Object> parameters) {
        Map<String, Object> params = new HashMap<>();
        params.put("query", sql);
        params.put("parameters", parameters);
        return run(registry, BigqueryAction.QUERY, params);
    }

    // ------------------------------------------------------------------------------------ round 1: happy paths

    @Test
    void aParameterisedQueryReturnsTypedRowsAndTheJobFacts() {
        Map<String, Object> result = query(
                "SELECT id, name, score, joined FROM " + dataset
                        + ".people WHERE id >= @min AND name != @excluded ORDER BY id",
                Map.of("min", 2, "excluded", "Linus"));

        assertThat(result.get("rowCount")).isEqualTo(3);
        assertThat(result.get("truncated")).isEqualTo(false);
        assertThat((String) result.get("rowsJson"))
                .isEqualTo("[{\"id\":2,\"name\":\"Grace\",\"score\":2.5,\"joined\":\"2026-02-02T08:00:00Z\"},"
                        + "{\"id\":4,\"name\":\"Margaret\",\"score\":4.5,\"joined\":\"2026-02-04T08:00:00Z\"},"
                        + "{\"id\":5,\"name\":\"Dennis\",\"score\":5.5,\"joined\":\"2026-02-05T08:00:00Z\"}]");
        assertThat((String) result.get("jobId")).startsWith("operaton-q-");
        assertThat(result.get("jobReused")).isEqualTo(false);
    }

    @Test
    void everyParameterTypeIsBoundAsAParameter() {
        // one query per type: the emulator pairs several named parameters of different types by position
        assertThat(query("SELECT @n AS n", Map.of("n", 42L)).get("rowsJson")).isEqualTo("[{\"n\":42}]");
        assertThat(query("SELECT CONCAT(@s, '!') AS s", Map.of("s", "text")).get("rowsJson"))
                .isEqualTo("[{\"s\":\"text!\"}]");
        assertThat(query("SELECT NOT @b AS b", Map.of("b", true)).get("rowsJson"))
                .isEqualTo("[{\"b\":false}]");
        assertThat(query(
                                "SELECT id FROM " + dataset + ".people WHERE score > @f ORDER BY id LIMIT 1",
                                Map.of("f", 2.0d))
                        .get("rowsJson"))
                .isEqualTo("[{\"id\":2}]");
        assertThat(query(
                                "SELECT FORMAT_TIMESTAMP('%FT%TZ', @ts) AS ts",
                                Map.of("ts", Instant.parse("2026-03-04T05:06:07Z")))
                        .get("rowsJson"))
                .isEqualTo("[{\"ts\":\"2026-03-04T05:06:07Z\"}]");
    }

    @Test
    void nestedAndRepeatedColumnsBecomeMapsAndLists() {
        Map<String, Object> result = query("SELECT [1, 2] AS arr, STRUCT(1 AS a, 'x' AS b) AS rec", Map.of());

        assertThat((String) result.get("rowsJson")).isEqualTo("[{\"arr\":[1,2],\"rec\":{\"a\":1,\"b\":\"x\"}}]");
    }

    @Test
    void insertedRowsAreVisibleToAQuery() {
        EmulatorSupport.newTable(
                dataset,
                "inserted",
                "id",
                StandardSQLTypeName.INT64,
                "label",
                StandardSQLTypeName.STRING,
                "amount",
                StandardSQLTypeName.NUMERIC,
                "created",
                StandardSQLTypeName.TIMESTAMP);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 7);
        row.put("label", "seven");
        row.put("amount", new BigDecimal("12.34"));
        row.put("created", Instant.parse("2026-04-05T06:07:08Z"));

        Map<String, Object> result = run(
                registry,
                BigqueryAction.INSERT,
                Map.of("dataset", dataset, "table", "inserted", "rows", List.of(row), "idempotencyKey", "insert-1"));

        assertThat(result.get("insertedRows")).isEqualTo(1);
        assertThat((String) result.get("insertIdPrefix")).hasSize(32);
        assertThat(EmulatorSupport.select(
                        "SELECT id, label, CAST(amount AS STRING), FORMAT_TIMESTAMP('%FT%TZ', created) FROM " + dataset
                                + ".inserted"))
                .hasSize(1)
                .allSatisfy(r -> assertThat(r.get(1)).isEqualTo("seven"));
    }

    @Test
    void rowsGivenAsJsonTextAreInserted() {
        EmulatorSupport.newTable(
                dataset, "from_json", "id", StandardSQLTypeName.INT64, "label", StandardSQLTypeName.STRING);

        run(
                registry,
                BigqueryAction.INSERT,
                Map.of(
                        "dataset",
                        dataset,
                        "table",
                        "from_json",
                        "rows",
                        "[{\"id\":1,\"label\":\"a\"},{\"id\":2,\"label\":\"b\"}]",
                        "idempotencyKey",
                        "insert-json"));

        assertThat(EmulatorSupport.select("SELECT id, label FROM " + dataset + ".from_json ORDER BY id"))
                .containsExactly(List.of("1", "a"), List.of("2", "b"));
    }

    // ------------------------------------------------------------------------------ round 2: bad input and caps

    @Test
    void hostileParameterValuesStayData() {
        String hostile = "Ada'; DROP TABLE people; --";

        Map<String, Object> result =
                query("SELECT id FROM " + dataset + ".people WHERE name = @name", Map.of("name", hostile));
        Map<String, Object> alwaysTrue =
                query("SELECT id FROM " + dataset + ".people WHERE name = @name", Map.of("name", "x' OR '1'='1"));

        assertThat(result.get("rowCount")).isEqualTo(0);
        assertThat(alwaysTrue.get("rowCount")).isEqualTo(0);
        assertThat(query("SELECT COUNT(*) AS n FROM " + dataset + ".people", Map.of())
                        .get("rowsJson"))
                .isEqualTo("[{\"n\":5}]");
    }

    @Test
    void moreRowsThanTheLimitFailTheCallUnlessTruncateIsSet() {
        assertThatThrownBy(() -> query("SELECT id FROM " + dataset + ".people ORDER BY id", Map.of()))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("returned more than 3 rows")
                .hasMessageContaining("truncate=true");

        Map<String, Object> params = new HashMap<>();
        params.put("query", "SELECT id FROM " + dataset + ".people ORDER BY id");
        params.put("truncate", true);
        Map<String, Object> truncated = run(registry, BigqueryAction.QUERY, params);

        assertThat(truncated.get("rowCount")).isEqualTo(3);
        assertThat(truncated.get("truncated")).isEqualTo(true);
        assertThat((String) truncated.get("rowsJson")).isEqualTo("[{\"id\":1},{\"id\":2},{\"id\":3}]");
    }

    @Test
    void theRowLimitBoundaryIsExact() {
        Map<String, Object> exact = new HashMap<>();
        exact.put("query", "SELECT id FROM " + dataset + ".people ORDER BY id LIMIT 3");
        assertThat(run(registry, BigqueryAction.QUERY, exact).get("rowCount")).isEqualTo(3);

        Map<String, Object> raised = new HashMap<>();
        raised.put("query", "SELECT id FROM " + dataset + ".people ORDER BY id");
        raised.put("maxRows", 5);
        assertThat(run(registry, BigqueryAction.QUERY, raised).get("rowCount")).isEqualTo(5);

        for (int tooMany : new int[] {0, -1, 101}) {
            Map<String, Object> invalid = new HashMap<>();
            invalid.put("query", "SELECT 1");
            invalid.put("maxRows", tooMany);
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, invalid))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("maxRows must be between 1 and 100");
        }
    }

    @Test
    void theResultByteCapIsExactAtTheBoundary() {
        String json = "[{\"s\":\"abc\"}]";
        try (BigqueryConnectionRegistry exact = new BigqueryConnectionRegistry(
                        Map.of("t", connection(c -> c.setMaxResultBytes(json.length()))), "t");
                BigqueryConnectionRegistry oneLess = new BigqueryConnectionRegistry(
                        Map.of("t", connection(c -> c.setMaxResultBytes(json.length() - 1))), "t")) {
            Map<String, Object> ok = run(exact, BigqueryAction.QUERY, Map.of("query", "SELECT 'abc' AS s"));
            assertThat(ok.get("rowsJson")).isEqualTo(json);

            assertThatThrownBy(() -> run(oneLess, BigqueryAction.QUERY, Map.of("query", "SELECT 'abc' AS s")))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("exceed " + (json.length() - 1) + " bytes");
        }
    }

    @Test
    void aCostCapAboveTheConnectionsIsRefusedBeforeAnythingRuns() {
        Map<String, Object> params = new HashMap<>();
        params.put("query", "SELECT 1");
        params.put("maximumBytesBilled", BigqueryConnectionConfig.DEFAULT_MAXIMUM_BYTES_BILLED + 1);

        assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, params))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("maximumBytesBilled must be between 1 and the connection's maximum-bytes-billed");
    }

    @Test
    void aSyntaxErrorFailsWithTheJobIdAndBigQuerysMessage() {
        assertThatThrownBy(() -> query("SELECT 1 +", Map.of()))
                .isInstanceOfSatisfying(BigqueryJobException.class, e -> {
                    assertThat(e.getJobId()).startsWith("operaton-q-");
                    assertThat(e.getMessage()).contains("query failed: job " + e.getJobId());
                });
    }

    @Test
    void inputsOfTheWrongShapeFailWithTheParameterName() {
        assertThatThrownBy(() -> query("SELECT @x", Map.of("x", new Object())))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("query parameter 'x'")
                .hasMessageContaining("unsupported type");
        assertThatThrownBy(() -> query("SELECT 1", Map.of("1; DROP", "x")))
                .hasMessageContaining("query parameter name '1; DROP'");
        Map<String, Object> nullValue = new HashMap<>();
        nullValue.put("x", null);
        assertThatThrownBy(() -> query("SELECT @x", nullValue)).hasMessageContaining("needs a type");
        assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1", "bogus", 1)))
                .hasMessageContaining("unknown parameter(s) [bogus]");
        assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of()))
                .hasMessageContaining("give exactly one of 'queryName'");
    }

    @Test
    void inlineQueriesAreRefusedUnlessTheConnectionAllowsThem() {
        try (BigqueryConnectionRegistry strict = new BigqueryConnectionRegistry(
                Map.of("t", connection(c -> {
                    c.setAllowInlineQueries(false);
                    c.setQueries(Map.of("one", "SELECT 1 AS one"));
                })),
                "t")) {
            assertThatThrownBy(() -> run(strict, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("does not allow inline queries");
            assertThat(run(strict, BigqueryAction.QUERY, Map.of("queryName", "one"))
                            .get("rowsJson"))
                    .isEqualTo("[{\"one\":1}]");
            assertThatThrownBy(() -> run(strict, BigqueryAction.QUERY, Map.of("queryName", "two")))
                    .hasMessageContaining("unknown queryName 'two'")
                    .hasMessageContaining("[one]");
        }
    }

    @Test
    void insertRefusesWhatItCannotSendSafely() {
        Map<String, Object> row = Map.of("id", 1);
        assertThatThrownBy(() -> run(
                        registry,
                        BigqueryAction.INSERT,
                        Map.of("dataset", dataset, "table", "t", "rows", List.of(row))))
                .hasMessageContaining("needs an idempotency key")
                .hasMessageContaining("no process context");
        assertThatThrownBy(() -> insert("people; DROP", "t", List.of(row)))
                .hasMessageContaining("dataset must consist of letters");
        assertThatThrownBy(() -> insert(dataset, "x y", List.of(row))).hasMessageContaining("table must consist");
        assertThatThrownBy(() -> insert(dataset, "people", List.of()))
                .hasMessageContaining("'rows' must contain at least one row");
        assertThatThrownBy(() -> insert(dataset, "people", List.of(Map.of("id", new Object()))))
                .hasMessageContaining("unsupported type");
        assertThatThrownBy(() -> insert(dataset, "people", "not json"))
                .hasMessageContaining("not a JSON array of objects");
    }

    @Test
    void insertCapsRowsBytesAndDatasets() {
        try (BigqueryConnectionRegistry capped = new BigqueryConnectionRegistry(
                Map.of("t", connection(c -> {
                    c.setMaxInsertRows(2);
                    c.setMaxInsertBytes(20);
                    c.setAllowedDatasets(List.of(dataset));
                })),
                "t")) {
            assertThatThrownBy(() -> run(
                            capped,
                            BigqueryAction.INSERT,
                            insertParams(dataset, List.of(Map.of("a", 1), Map.of("a", 2), Map.of("a", 3)))))
                    .hasMessageContaining("3 rows exceed max-insert-rows (2)");
            // [{"a":"123456789012"}] is 22 bytes: two over the cap
            assertThatThrownBy(() -> run(
                            capped, BigqueryAction.INSERT, insertParams(dataset, List.of(Map.of("a", "123456789012")))))
                    .hasMessageContaining("max-insert-bytes");
            assertThatThrownBy(() -> run(capped, BigqueryAction.INSERT, insertParams("other", List.of(Map.of("a", 1)))))
                    .hasMessageContaining("dataset 'other' is not in allowed-datasets [" + dataset + "]");
        }
    }

    private static Map<String, Object> insert(String dataset, String table, Object rows) {
        Map<String, Object> params = insertParams(dataset, rows);
        params.put("table", table);
        return run(registry, BigqueryAction.INSERT, params);
    }

    private static Map<String, Object> insertParams(String dataset, Object rows) {
        Map<String, Object> params = new HashMap<>();
        params.put("dataset", dataset);
        params.put("table", "people");
        params.put("rows", rows);
        params.put("idempotencyKey", "caps");
        return params;
    }
}
