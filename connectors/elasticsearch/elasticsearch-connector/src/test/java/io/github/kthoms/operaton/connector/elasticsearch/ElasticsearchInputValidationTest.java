/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Input validation that happens before any request is sent; the connection points at a closed port, so a call that is
 * not rejected would fail with "cannot connect" instead of the expected message.
 */
class ElasticsearchInputValidationTest {

    private final ElasticsearchOperations operations;

    ElasticsearchInputValidationTest() {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setUris(List.of("http://127.0.0.1:1"));
        p.setDefaultIndex("orders");
        operations = new ElasticsearchOperations(new ElasticsearchClientRegistry(Map.of("default", p)));
    }

    private Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static final String[] DOT_NAMES = {".", "..", "a,..", ".,b"};

    @Test
    void dotSegmentsAreRejectedInEveryPathBuildingOperation() {
        for (String dot : DOT_NAMES) {
            // as the id
            for (ElasticsearchOperation op : List.of(
                    ElasticsearchOperation.INDEX,
                    ElasticsearchOperation.GET,
                    ElasticsearchOperation.UPDATE,
                    ElasticsearchOperation.DELETE)) {
                Map<String, Object> inputs = in("id", dot);
                if (op == ElasticsearchOperation.INDEX || op == ElasticsearchOperation.UPDATE) {
                    inputs.put("document", Map.of("a", 1));
                }
                if (op == ElasticsearchOperation.INDEX && dot.contains(",")) {
                    continue; // an id may contain a comma; only whole segments '.' and '..' are special
                }
                if (dot.contains(",")) {
                    continue;
                }
                assertRejected(op, inputs, "id " + dot);
            }
            // as the index
            assertRejected(ElasticsearchOperation.INDEX, in("index", dot, "document", Map.of()), "index " + dot);
            assertRejected(ElasticsearchOperation.GET, in("index", dot, "id", "1"), "index " + dot);
            assertRejected(
                    ElasticsearchOperation.UPDATE, in("index", dot, "id", "1", "document", Map.of()), "index " + dot);
            assertRejected(ElasticsearchOperation.DELETE, in("index", dot, "id", "1"), "index " + dot);
            assertRejected(
                    ElasticsearchOperation.DELETE,
                    in("index", dot, "query", Map.of("match_all", Map.of())),
                    "delete by query index " + dot);
            assertRejected(ElasticsearchOperation.SEARCH, in("index", dot), "search index " + dot);
            assertRejected(
                    ElasticsearchOperation.BULK,
                    in("index", dot, "documents", List.of(Map.of("a", 1))),
                    "bulk index " + dot);
        }
    }

    private void assertRejected(ElasticsearchOperation op, Map<String, Object> inputs, String what) {
        // an index with a comma is rejected for single-index operations for that reason first; both are rejections
        assertThatThrownBy(() -> operations.execute(op, inputs))
                .as(op + " with " + what)
                .isInstanceOf(ElasticsearchConnectorException.class)
                .satisfies(e -> assertThat(e.getMessage())
                        .as(op + " with " + what)
                        .doesNotContain("cannot connect")
                        .containsAnyOf("'.' or '..'", "must name one index"));
    }

    @Test
    void namesThatMerelyContainDotsAreFine() {
        // not rejected by validation: the call proceeds to the (closed) port
        for (String name : List.of(".kibana", "a.b", "...", "v1.0")) {
            assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.GET, in("index", name, "id", "x.y")))
                    .hasMessageContaining("cannot connect");
        }
    }

    @Test
    void aMisspeltInputIsRejectedButAReferencedPlaceholderIsNot() {
        assertThatThrownBy(() -> operations.execute(
                        ElasticsearchOperation.INDEX, in("id", "1", "document", Map.of(), "createonly", true)))
                .hasMessageContaining("Input 'createonly' is not an input of this connector")
                .hasMessageContaining("misspelt");
        assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.SEARCH, in("refrsh", "true")))
                .hasMessageContaining("Input 'refrsh'");

        // 'customer' is named by the query, so it is a placeholder value: the call goes on to the closed port
        assertThatThrownBy(() -> operations.execute(
                        ElasticsearchOperation.SEARCH,
                        in("query", "{\"term\": {\"c\": {\"$param\": \"customer\"}}}", "customer", "C-1")))
                .hasMessageContaining("cannot connect");
        // an entry of the parameters map needs no reference
        assertThatThrownBy(
                        () -> operations.execute(ElasticsearchOperation.SEARCH, in("parameters", Map.of("unused", 1))))
                .hasMessageContaining("cannot connect");
    }

    @Test
    void sizeZeroIsRejectedForASingleDocument() {
        assertThatThrownBy(() -> operations.execute(
                        ElasticsearchOperation.SEARCH, in("resultFormat", "SINGLE_DOCUMENT", "size", 0)))
                .hasMessageContaining("'size' must be at least 1");
    }

    @Test
    void malformedJsonInputsFailBeforeAnythingIsSent() {
        assertThatThrownBy(
                        () -> operations.execute(ElasticsearchOperation.DELETE, in("query", "{\"term\": {\"a\": 1}}}")))
                .hasMessageContaining("'query' is not valid JSON");
        assertThatThrownBy(() ->
                        operations.execute(ElasticsearchOperation.DELETE, in("query", "{\"bool\": {}, \"bool\": {}}")))
                .hasMessageContaining("Duplicate field");
    }

    @Test
    void anIdWithACommaIsNotAListAndIsNotRejected() {
        for (String id : List.of("a,b", "a,..", ".,b")) {
            assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.GET, in("id", id)))
                    .hasMessageContaining("cannot connect");
        }
    }
}
