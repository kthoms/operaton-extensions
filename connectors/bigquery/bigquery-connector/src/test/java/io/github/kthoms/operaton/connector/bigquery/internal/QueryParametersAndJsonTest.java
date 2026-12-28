/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.google.cloud.bigquery.QueryParameterValue;
import com.google.cloud.bigquery.StandardSQLTypeName;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The conversion of call parameters to BigQuery query parameters, and the capped JSON writer. */
class QueryParametersAndJsonTest {

    private static QueryParameterValue one(Object value) {
        return QueryParameters.of("query", Map.of("p", value)).get("p");
    }

    @Test
    void typesAreInferredFromTheJavaType() {
        assertThat(one("x").getType()).isEqualTo(StandardSQLTypeName.STRING);
        assertThat(one(1).getType()).isEqualTo(StandardSQLTypeName.INT64);
        assertThat(one(1L).getType()).isEqualTo(StandardSQLTypeName.INT64);
        assertThat(one(1.5d).getType()).isEqualTo(StandardSQLTypeName.FLOAT64);
        assertThat(one(new BigDecimal("1.10")).getType()).isEqualTo(StandardSQLTypeName.NUMERIC);
        assertThat(one(true).getType()).isEqualTo(StandardSQLTypeName.BOOL);
        assertThat(one(new byte[] {1}).getType()).isEqualTo(StandardSQLTypeName.BYTES);
        assertThat(one(Instant.EPOCH).getType()).isEqualTo(StandardSQLTypeName.TIMESTAMP);
        assertThat(one(LocalDate.of(2026, 1, 31)).getType()).isEqualTo(StandardSQLTypeName.DATE);
        assertThat(one(LocalDate.of(2026, 1, 31)).getValue()).isEqualTo("2026-01-31");
    }

    @Test
    void aMapWithTypeAndValueDeclaresTheTypeExplicitly() {
        QueryParameterValue date = one(Map.of("type", "date", "value", "2026-02-28"));
        assertThat(date.getType()).isEqualTo(StandardSQLTypeName.DATE);
        assertThat(date.getValue()).isEqualTo("2026-02-28");
    }

    @Test
    void aNullNeedsAnExplicitType() {
        Map<String, Object> explicit = new LinkedHashMap<>();
        explicit.put("type", "STRING");
        explicit.put("value", null);
        assertThat(one(explicit).getValue()).isNull();
        Map<String, Object> bare = new LinkedHashMap<>();
        bare.put("p", null);
        assertThatThrownBy(() -> QueryParameters.of("query", bare))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("query parameter 'p': is null, and BigQuery needs a type");
    }

    @Test
    void listsBecomeArraysOfOneElementType() {
        QueryParameterValue array = one(List.of(1, 2, 3));
        assertThat(array.getType()).isEqualTo(StandardSQLTypeName.ARRAY);
        assertThat(array.getArrayType()).isEqualTo(StandardSQLTypeName.INT64);
        assertThat(array.getArrayValues()).hasSize(3);
        assertThatThrownBy(() -> one(List.of()))
                .hasMessageContaining("is an empty list, and BigQuery needs the element type");
        assertThatThrownBy(() -> one(List.of(1, "a"))).hasMessageContaining("elements of one type");
        List<Object> withNull = new ArrayList<>();
        withNull.add(1);
        withNull.add(null);
        assertThatThrownBy(() -> one(withNull)).hasMessageContaining("must not contain null elements");
        assertThat(one(Map.of("type", "STRING", "value", List.of())).getArrayValues())
                .isEmpty();
    }

    @Test
    void badNamesTypesAndValuesAreRefusedNamingTheParameter() {
        for (String name : new String[] {"1abc", "a-b", "a b", "", "a;DROP"}) {
            assertThatThrownBy(() -> QueryParameters.of("query", Map.of(name, "x")))
                    .hasMessageContaining("query parameter name '" + name + "'");
        }
        assertThatThrownBy(() -> one(Map.of("type", "GEOGRAPHY", "value", "x")))
                .hasMessageContaining("unsupported type 'GEOGRAPHY'");
        assertThatThrownBy(() -> one(Map.of("type", "INT64", "value", "abc")))
                .hasMessageContaining("is not a valid INT64");
        assertThatThrownBy(() -> one(Map.of("type", "DATE", "value", "yesterday")))
                .hasMessageContaining("is not a valid DATE");
        assertThatThrownBy(() -> one(Map.of("type", "STRING")))
                .hasMessageContaining("exactly the keys 'type' and 'value'");
        assertThatThrownBy(() -> one(new Object())).hasMessageContaining("unsupported type java.lang.Object");
        assertThatThrownBy(() -> QueryParameters.of("query", "not a map"))
                .hasMessageContaining("must be a map of query parameter names to values");
        assertThat(QueryParameters.of("query", null)).isEmpty();
        assertThat(QueryParameters.of("query", Map.of("_ok1", 1))).containsKey("_ok1");
    }

    @Test
    void hostileTextStaysAParameterValue() {
        String hostile = "x'; DROP TABLE t; --";
        assertThat(one(hostile).getValue()).isEqualTo(hostile);
    }

    // ------------------------------------------------------------------------------------------ Json

    @Test
    void jsonEscapesAndTypesValues() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("s", "a\"b\\c\nd\u0001");
        row.put("n", 1);
        row.put("d", new BigDecimal("1.50"));
        row.put("nan", Double.NaN);
        row.put("nil", null);
        row.put("l", List.of(true, 2L));
        row.put("t", Instant.parse("2026-01-31T00:00:00Z"));
        assertThat(Json.write(row, 10_000, "the rows"))
                .isEqualTo("{\"s\":\"a\\\"b\\\\c\\nd\\u0001\",\"n\":1,\"d\":\"1.50\",\"nan\":\"NaN\",\"nil\":null,"
                        + "\"l\":[true,2],\"t\":\"2026-01-31T00:00:00Z\"}");
    }

    @Test
    void theByteCapIsExactInUtf8Bytes() {
        List<String> list = List.of("é");
        String json = Json.write(list, 100, "the rows");
        long size = json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assertThat(size).isEqualTo(6); // [ " é(2 bytes) " ]
        assertThat(Json.write(list, size, "the rows")).isEqualTo(json);
        assertThatThrownBy(() -> Json.write(list, size - 1, "the rows"))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("the rows");
    }

    @Test
    void nestingIsLimited() {
        Object deep = "x";
        for (int i = 0; i < Json.MAX_DEPTH; i++) {
            deep = List.of(deep);
        }
        assertThat(Json.write(deep, 100_000, "the rows")).startsWith("[[");
        Object tooDeep = List.of(deep);
        assertThatThrownBy(() -> Json.write(tooDeep, 100_000, "the rows"))
                .hasMessageContaining("nest deeper than " + Json.MAX_DEPTH);
    }

    @Test
    void anUnsupportedValueTypeFailsNamingTheType() {
        assertThatThrownBy(() -> Json.write(List.of(new Object()), 100, "the rows"))
                .hasMessageContaining("unsupported type java.lang.Object");
    }

    @Test
    void aHugeExponentIsRefusedQuicklyAndAnOrdinaryOneStillWorks() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThatThrownBy(() -> one(Map.of("type", "NUMERIC", "value", "1e500000000")))
                    .hasMessageContaining("is beyond what BigQuery stores");
            assertThatThrownBy(() -> one(Map.of("type", "BIGNUMERIC", "value", "1e-500000000")))
                    .hasMessageContaining("is beyond what BigQuery stores");
            assertThatThrownBy(() -> one(Map.of("type", "INT64", "value", "1e500000000")))
                    .hasMessageContaining("is not a valid INT64");
            assertThatThrownBy(() -> one(new BigDecimal("1e500000000")))
                    .hasMessageContaining("is beyond what BigQuery stores");
            assertThatThrownBy(() -> Json.write(List.of(new BigDecimal("1e500000000")), 100, "the rows"))
                    .hasMessageContaining("is beyond what BigQuery stores");
            assertThatThrownBy(() -> Rows.timestamp("1e500000000"))
                    .hasMessageContaining("is beyond what BigQuery stores");
        });
        assertThat(one(Map.of("type", "NUMERIC", "value", "1e5")).getValue()).isEqualTo("100000");
        assertThat(Rows.timestamp("1772600767000000")).isEqualTo("2026-03-04T05:06:07Z");
    }

    @Test
    void anEmojiCountsAsItsFourUtf8BytesAtTheCap() {
        String emoji = "\uD83D\uDE00"; // U+1F600, one code point, 4 bytes in UTF-8, 2 Java chars
        List<String> list = List.of("a" + emoji);
        String json = Json.write(list, 100, "the rows");
        long size = json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assertThat(size).isEqualTo(9); // [ " a 😀(4) " ]
        assertThat(Json.write(list, size, "the rows")).isEqualTo("[\"a" + emoji + "\"]");
        assertThat(Json.byteLength(list, size, "the rows")).isEqualTo(size);
        assertThatThrownBy(() -> Json.write(list, size - 1, "the rows"))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("exceed 8 bytes");
        assertThatThrownBy(() -> Json.byteLength(list, size - 1, "the rows"))
                .isInstanceOf(BigqueryConnectorException.class);
        // a lone surrogate half is written by Java's UTF-8 encoder as '?', 1 byte
        List<String> lone = List.of("\uD83D");
        assertThat(Json.byteLength(lone, 100, "the rows"))
                .isEqualTo(Json.write(lone, 100, "the rows").getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
    }

    @Test
    void badBase64ForBytesFailsAsTheConnectorsExceptionNamingTheParameter() {
        assertThatThrownBy(() -> QueryParameters.of("query", Map.of("blob", Map.of("type", "BYTES", "value", "%%%"))))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("query parameter 'blob'")
                .hasMessageContaining("is not valid Base64 for BYTES");
        assertThat(one(Map.of("type", "BYTES", "value", "AQID")).getValue()).isEqualTo("AQID");
    }

    @Test
    void aBooleanResultCellIsTrueOrFalseAndNothingElse() {
        List<Rows.Column> columns = List.of(new Rows.Column("b", "BOOLEAN", false, List.of()));
        assertThat(Rows.row(columns, cell("true"))).containsEntry("b", true);
        assertThat(Rows.row(columns, cell("false"))).containsEntry("b", false);
        for (String bad : new String[] {"yes", "TRUE", "1", ""}) {
            assertThatThrownBy(() -> Rows.row(columns, cell(bad)))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("Column 'b' (BOOLEAN) has a value in an unexpected form");
        }
    }

    private static com.google.gson.JsonObject cell(String value) {
        return com.google.gson.JsonParser.parseString("{\"f\":[{\"v\":\"" + value + "\"}]}")
                .getAsJsonObject();
    }

    @Test
    void onlyASingleSelectCountsAsReadingOnly() {
        for (String sql : new String[] {
            "SELECT 1",
            "  select * from t",
            "-- comment\nSELECT 1;",
            "/* c */ (SELECT 1) UNION ALL (SELECT 2)",
            "# c\nWITH a AS (SELECT 1) SELECT * FROM a",
        }) {
            assertThat(BigqueryAction.readsOnly(sql)).as(sql).isTrue();
        }
        for (String sql : new String[] {
            "INSERT INTO t VALUES (1)",
            "update t set a = 1 where true",
            "DELETE FROM t WHERE true",
            "MERGE t USING s ON false WHEN NOT MATCHED THEN INSERT ROW",
            "TRUNCATE TABLE t",
            "CREATE TABLE t (a INT64)",
            "EXPORT DATA OPTIONS(uri='gs://b/*') AS SELECT 1",
            "SELECT 1; DELETE FROM t WHERE true",
            "BEGIN SELECT 1; END",
            "DECLARE x INT64",
            "/* SELECT */ DELETE FROM t WHERE true",
        }) {
            assertThat(BigqueryAction.readsOnly(sql)).as(sql).isFalse();
        }
    }
}
