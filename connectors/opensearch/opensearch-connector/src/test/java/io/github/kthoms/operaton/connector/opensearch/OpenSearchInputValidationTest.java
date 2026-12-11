/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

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
class OpenSearchInputValidationTest {

    private final OpenSearchOperations operations;

    OpenSearchInputValidationTest() {
        OpenSearchConnectionProperties p = new OpenSearchConnectionProperties();
        p.setUris(List.of("http://127.0.0.1:1"));
        p.setDefaultIndex("orders");
        operations = new OpenSearchOperations(new OpenSearchClientRegistry(Map.of("default", p)));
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
            for (OpenSearchOperation op : List.of(
                    OpenSearchOperation.INDEX,
                    OpenSearchOperation.GET,
                    OpenSearchOperation.UPDATE,
                    OpenSearchOperation.DELETE)) {
                Map<String, Object> inputs = in("id", dot);
                if (op == OpenSearchOperation.INDEX || op == OpenSearchOperation.UPDATE) {
                    inputs.put("document", Map.of("a", 1));
                }
                if (op == OpenSearchOperation.INDEX && dot.contains(",")) {
                    continue; // an id may contain a comma; only whole segments '.' and '..' are special
                }
                if (dot.contains(",")) {
                    continue;
                }
                assertRejected(op, inputs, "id " + dot);
            }
            // as the index
            assertRejected(OpenSearchOperation.INDEX, in("index", dot, "document", Map.of()), "index " + dot);
            assertRejected(OpenSearchOperation.GET, in("index", dot, "id", "1"), "index " + dot);
            assertRejected(
                    OpenSearchOperation.UPDATE, in("index", dot, "id", "1", "document", Map.of()), "index " + dot);
            assertRejected(OpenSearchOperation.DELETE, in("index", dot, "id", "1"), "index " + dot);
            assertRejected(
                    OpenSearchOperation.DELETE,
                    in("index", dot, "query", Map.of("match_all", Map.of())),
                    "delete by query index " + dot);
            assertRejected(OpenSearchOperation.SEARCH, in("index", dot), "search index " + dot);
            assertRejected(
                    OpenSearchOperation.BULK,
                    in("index", dot, "documents", List.of(Map.of("a", 1))),
                    "bulk index " + dot);
        }
    }

    private void assertRejected(OpenSearchOperation op, Map<String, Object> inputs, String what) {
        // an index with a comma is rejected for single-index operations for that reason first; both are rejections
        assertThatThrownBy(() -> operations.execute(op, inputs))
                .as(op + " with " + what)
                .isInstanceOf(OpenSearchConnectorException.class)
                .satisfies(e -> assertThat(e.getMessage())
                        .as(op + " with " + what)
                        .doesNotContain("cannot connect")
                        .containsAnyOf("'.' or '..'", "must name one index"));
    }

    @Test
    void namesThatMerelyContainDotsAreFine() {
        // not rejected by validation: the call proceeds to the (closed) port
        for (String name : List.of(".kibana", "a.b", "...", "v1.0")) {
            assertThatThrownBy(() -> operations.execute(OpenSearchOperation.GET, in("index", name, "id", "x.y")))
                    .hasMessageContaining("cannot connect");
        }
    }

    @Test
    void aMisspeltInputIsRejectedButAReferencedPlaceholderIsNot() {
        assertThatThrownBy(() -> operations.execute(
                        OpenSearchOperation.INDEX, in("id", "1", "document", Map.of(), "createonly", true)))
                .hasMessageContaining("Input 'createonly' is not an input of this connector")
                .hasMessageContaining("misspelt");
        assertThatThrownBy(() -> operations.execute(OpenSearchOperation.SEARCH, in("refrsh", "true")))
                .hasMessageContaining("Input 'refrsh'");

        // 'customer' is named by the query, so it is a placeholder value: the call goes on to the closed port
        assertThatThrownBy(() -> operations.execute(
                        OpenSearchOperation.SEARCH,
                        in("query", "{\"term\": {\"c\": {\"$param\": \"customer\"}}}", "customer", "C-1")))
                .hasMessageContaining("cannot connect");
        // an entry of the parameters map needs no reference
        assertThatThrownBy(() -> operations.execute(OpenSearchOperation.SEARCH, in("parameters", Map.of("unused", 1))))
                .hasMessageContaining("cannot connect");
    }

    @Test
    void sizeZeroIsRejectedForASingleDocument() {
        assertThatThrownBy(() -> operations.execute(
                        OpenSearchOperation.SEARCH, in("resultFormat", "SINGLE_DOCUMENT", "size", 0)))
                .hasMessageContaining("'size' must be at least 1");
    }

    @Test
    void malformedJsonInputsFailBeforeAnythingIsSent() {
        assertThatThrownBy(() -> operations.execute(OpenSearchOperation.DELETE, in("query", "{\"term\": {\"a\": 1}}}")))
                .hasMessageContaining("'query' is not valid JSON");
        assertThatThrownBy(() ->
                        operations.execute(OpenSearchOperation.DELETE, in("query", "{\"bool\": {}, \"bool\": {}}")))
                .hasMessageContaining("Duplicate field");
    }

    @Test
    void anIdWithACommaIsNotAListAndIsNotRejected() {
        for (String id : List.of("a,b", "a,..", ".,b")) {
            assertThatThrownBy(() -> operations.execute(OpenSearchOperation.GET, in("id", id)))
                    .hasMessageContaining("cannot connect");
        }
    }

    /**
     * The 512-byte id bound counts UTF-8 bytes and applies to every operation that takes an id; an id of exactly 512
     * bytes passes the bound and reaches the (closed) connection.
     */
    @Test
    void anIdLongerThan512BytesIsRejectedInEveryOperationAndExactly512IsNot() {
        // 171 euro signs are 513 bytes in UTF-8 although only 171 characters; 256 x U+00E9 are exactly 512 bytes
        for (String tooLong : List.of("x".repeat(513), "\u20ac".repeat(171))) {
            for (OpenSearchOperation op : List.of(
                    OpenSearchOperation.INDEX,
                    OpenSearchOperation.GET,
                    OpenSearchOperation.UPDATE,
                    OpenSearchOperation.DELETE)) {
                assertThatThrownBy(() -> operations.execute(op, idInputs(op, tooLong)))
                        .as(op + " with " + tooLong.length() + " characters")
                        .isInstanceOf(OpenSearchConnectorException.class)
                        .hasMessageContaining("An id must not be longer than 512 bytes (UTF-8), but has 513 bytes");
            }
            assertThatThrownBy(() -> operations.execute(
                            OpenSearchOperation.BULK,
                            in("idField", "k", "documents", List.of(Map.of("k", "fine"), Map.of("k", tooLong)))))
                    .isInstanceOf(OpenSearchConnectorException.class)
                    .hasMessageContaining("'documents'[1]: An id must not be longer than 512 bytes");
        }
        for (String exactly512 : List.of("x".repeat(512), "\u00e9".repeat(256))) {
            for (OpenSearchOperation op : List.of(
                    OpenSearchOperation.INDEX,
                    OpenSearchOperation.GET,
                    OpenSearchOperation.UPDATE,
                    OpenSearchOperation.DELETE)) {
                assertThatThrownBy(() -> operations.execute(op, idInputs(op, exactly512)))
                        .as(op + " with " + exactly512.length() + " characters")
                        .hasMessageContaining("cannot connect");
            }
            assertThatThrownBy(() -> operations.execute(
                            OpenSearchOperation.BULK,
                            in("idField", "k", "documents", List.of(Map.of("k", exactly512)))))
                    .hasMessageContaining("cannot connect");
        }
    }

    private Map<String, Object> idInputs(OpenSearchOperation op, String id) {
        Map<String, Object> inputs = in("id", id);
        if (op == OpenSearchOperation.INDEX || op == OpenSearchOperation.UPDATE) {
            inputs.put("document", Map.of("a", 1));
        }
        return inputs;
    }
}
