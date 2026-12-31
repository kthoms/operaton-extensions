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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Class-level table test: a document id that could change the request path behind a proxy that decodes {@code %2F}
 * is refused by every operation that puts an id into a path, before any request reaches the server, and the message
 * does not echo the id. Legal ids still reach the server.
 */
class ElasticsearchDocumentIdSegmentsTest {

    private static final List<String> REFUSED = List.of(
            "..",
            ".",
            "../_bulk",
            "x/../../other/_doc/1",
            "x/./y",
            "x/..",
            "./x",
            "a/_bulk",
            "x/y/_search",
            "a\nb",
            "a\rb",
            "a\tb",
            "a\u0000b",
            "a\u007fb");

    private static final List<String> LEGAL =
            List.of("1", "_abc", "a,b", "a.b", "...", "..a", "a/b", "site/7 north?x=1", "caf\u00e9", "a_b/c_d");

    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private ElasticsearchOperations operations;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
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

    private static final List<ElasticsearchOperation> ID_OPERATIONS = List.of(
            ElasticsearchOperation.INDEX,
            ElasticsearchOperation.GET,
            ElasticsearchOperation.UPDATE,
            ElasticsearchOperation.DELETE);

    @Test
    void everyRefusedIdFailsLoudlyInEveryOperationWithoutARequest() {
        for (ElasticsearchOperation op : ID_OPERATIONS) {
            for (String id : REFUSED) {
                assertThatThrownBy(() -> operations.execute(op, inputs(op, id)))
                        .as(op + " with id " + id.replaceAll("\\p{Cntrl}", "?"))
                        .isInstanceOf(ElasticsearchConnectorException.class)
                        .satisfies(e -> assertThat(e.getMessage())
                                .contains("An id must not")
                                .matches(m -> id.length() <= 3 || !m.contains(id)));
            }
        }
        assertThat(requests).as("requests that reached the server").hasValue(0);
    }

    @Test
    void legalIdsStillReachTheServer() {
        for (String id : LEGAL) {
            requests.set(0);
            assertThatThrownBy(() ->
                            operations.execute(ElasticsearchOperation.GET, inputs(ElasticsearchOperation.GET, id)))
                    .as("legal id " + id)
                    .isInstanceOf(ElasticsearchConnectorException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("An id must not"));
            assertThat(requests.get()).as("requests for legal id " + id).isPositive();
        }
    }
}
