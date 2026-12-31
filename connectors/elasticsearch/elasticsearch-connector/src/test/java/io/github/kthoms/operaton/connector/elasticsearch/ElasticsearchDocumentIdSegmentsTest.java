/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Class-level table test: a document id or an index name with a {@code .} or {@code ..} part between {@code /} could
 * change the request path behind a proxy that decodes {@code %2F}. Every operation that puts one into a path refuses
 * it before any request reaches the server, and the message does not echo it. Every other id stays legal and is sent
 * as one percent-encoded path segment; a bulk {@code idField} value goes into the request body and keeps only the
 * length limit.
 */
class ElasticsearchDocumentIdSegmentsTest {

    private static final String MARKER = "SECRETx9f3";

    private static final List<String> REFUSED = List.of(
            "..",
            ".",
            "../x",
            "x/..",
            "x/./y",
            "a/../b",
            "/..",
            "a/.",
            "./x",
            "x/../../other/_doc/1",
            MARKER + "/..",
            MARKER + "/./y",
            "../" + MARKER);

    private static final List<String> LEGAL = List.of(
            "1",
            "_abc",
            "a,b",
            "a.b",
            "...",
            "..a",
            "a..",
            "a/b",
            "a//b",
            "a/",
            "/",
            "a/_x",
            "tenant/_default",
            "_x/y",
            "a/_",
            "a_b/c_d",
            "a/..b",
            "site/7 north?x=1",
            "order-17\n",
            "a\tb",
            "a\u0085b",
            "caf\u00e9",
            "\uD83D\uDE00",
            "k".repeat(512));

    private static final List<String> REFUSED_INDEXES = List.of("a/..", "../x", "x/./y", "ok,a/..", "..", ".");

    private static final List<String> LEGAL_INDEXES = List.of("a_b", "logs-2026.12", "<logs-{now/d}>");

    private static final List<ElasticsearchOperation> ID_OPERATIONS = List.of(
            ElasticsearchOperation.INDEX,
            ElasticsearchOperation.GET,
            ElasticsearchOperation.UPDATE,
            ElasticsearchOperation.DELETE);

    private final AtomicInteger requests = new AtomicInteger();
    private final List<String> rawPaths = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private ElasticsearchOperations operations;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            rawPaths.add(exchange.getRequestURI().getRawPath());
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setUris(List.of("http://127.0.0.1:" + server.getAddress().getPort()));
        p.setDefaultIndex("orders");
        operations = new ElasticsearchOperations(new ElasticsearchClientRegistry(Map.of("default", p)));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static Map<String, Object> inputs(ElasticsearchOperation op, String id) {
        Map<String, Object> in = new HashMap<>();
        in.put("id", id);
        if (op == ElasticsearchOperation.INDEX || op == ElasticsearchOperation.UPDATE) {
            in.put("document", Map.of("a", 1));
        }
        return in;
    }

    private static Map<String, Object> bulk(String id) {
        return Map.of("idField", "k", "documents", List.of(Map.of("k", id)));
    }

    @Test
    void everyOperationOfTheTableIsAnIdOperation() {
        // a fresh operation that takes an id must be added to ID_OPERATIONS or named here as taking none
        List<ElasticsearchOperation> withoutId = List.of(ElasticsearchOperation.SEARCH, ElasticsearchOperation.BULK);
        for (ElasticsearchOperation op : ElasticsearchOperation.values()) {
            if (!ID_OPERATIONS.contains(op) && !withoutId.contains(op)) {
                throw new AssertionError(op + " is neither in ID_OPERATIONS nor listed as taking no path id");
            }
        }
    }

    @Test
    void everyRefusedIdFailsLoudlyInEveryOperationWithoutARequest() {
        for (ElasticsearchOperation op : ID_OPERATIONS) {
            for (String id : REFUSED) {
                assertThatThrownBy(() -> operations.execute(op, inputs(op, id)))
                        .as(op + " with id " + id)
                        .isInstanceOf(ElasticsearchConnectorException.class)
                        .satisfies(e -> assertThat(e.getMessage())
                                .contains("An id must not")
                                .doesNotContain(MARKER));
            }
        }
        Map<String, Object> allowMissing = inputs(ElasticsearchOperation.GET, "x/..");
        allowMissing.put("allowMissing", true);
        assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.GET, allowMissing))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("An id must not");
        assertThat(requests).as("requests that reached the server").hasValue(0);
    }

    @Test
    void legalIdsStillReachTheServerInEveryOperation() {
        for (ElasticsearchOperation op : ID_OPERATIONS) {
            for (String id : LEGAL) {
                requests.set(0);
                assertThatThrownBy(() -> operations.execute(op, inputs(op, id)))
                        .as(op + " with legal id " + id)
                        .isInstanceOf(ElasticsearchConnectorException.class)
                        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("An id must not"));
                assertThat(requests.get())
                        .as(op + " requests for legal id " + id)
                        .isPositive();
            }
        }
    }

    @Test
    void aLegalIdIsSentAsOneEncodedPathSegment() {
        Map<String, String> expected = Map.of(
                "a/b", "/orders/_doc/a%2Fb",
                "tenant/_default", "/orders/_doc/tenant%2F_default",
                "order-17\n", "/orders/_doc/order-17%0A");
        expected.forEach((id, path) -> {
            rawPaths.clear();
            assertThatThrownBy(() ->
                            operations.execute(ElasticsearchOperation.GET, inputs(ElasticsearchOperation.GET, id)))
                    .isInstanceOf(ElasticsearchConnectorException.class);
            assertThat(rawPaths).as("raw path for id " + id).contains(path);
        });
    }

    @Test
    void aBulkIdFieldValueIsBodyOnlyAndKeepsOnlyTheLengthLimit() {
        for (String id : List.of("a/_x", "x/..", "a\nb", "a/./b")) {
            requests.set(0);
            assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.BULK, bulk(id)))
                    .as("bulk id " + id)
                    .isInstanceOf(ElasticsearchConnectorException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("An id must not"));
            assertThat(requests.get()).as("requests for bulk id " + id).isPositive();
        }
        requests.set(0);
        assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.BULK, bulk("k".repeat(513))))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("'documents'[0]: An id must not be longer than 512 bytes");
        assertThat(requests).hasValue(0);
    }

    @Test
    void anIndexNameWithADotPartBetweenSlashesIsRefusedWithoutARequest() {
        for (String index : REFUSED_INDEXES) {
            for (ElasticsearchOperation op : ID_OPERATIONS) {
                Map<String, Object> in = inputs(op, "1");
                in.put("index", index);
                assertThatThrownBy(() -> operations.execute(op, in))
                        .as(op + " with index " + index)
                        .isInstanceOf(ElasticsearchConnectorException.class)
                        .hasMessageContaining("'.' or '..'");
            }
            Map<String, Object> search = new HashMap<>();
            search.put("index", index);
            assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.SEARCH, search))
                    .as("search with index " + index)
                    .isInstanceOf(ElasticsearchConnectorException.class)
                    .hasMessageContaining("'.' or '..'");
        }
        assertThat(requests).as("requests that reached the server").hasValue(0);
        for (String index : LEGAL_INDEXES) {
            requests.set(0);
            Map<String, Object> in = inputs(ElasticsearchOperation.GET, "1");
            in.put("index", index);
            assertThatThrownBy(() -> operations.execute(ElasticsearchOperation.GET, in))
                    .as("legal index " + index)
                    .isInstanceOf(ElasticsearchConnectorException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("'.' or '..'"));
            assertThat(requests.get()).as("requests for legal index " + index).isPositive();
        }
    }
}
