/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static io.github.kthoms.operaton.connector.couchdb.CouchDbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Review round 2: demonstrations of reported defects against a stub server that records the raw requests. Tests that
 * assert the behaviour a fix should have are expected to fail until the production code is fixed.
 */
class CouchDbRound2Test {

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private CouchDbOperations stub(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath()
                            + (exchange.getRequestURI().getRawQuery() == null
                                    ? ""
                                    : "?" + exchange.getRequestURI().getRawQuery())
                            + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl("http://127.0.0.1:" + server.getAddress().getPort());
        p.setDefaultDatabase("inspections");
        return new CouchDbOperations(new CouchDbClientRegistry(Map.of("default", p)));
    }

    // connector RC-1: 202 Accepted (write quorum not met) is not a confirmed write

    @Test
    void aPutAnsweredWith202IsNotReportedAsConfirmed() throws Exception {
        CouchDbOperations ops = stub(202, "{\"ok\":true,\"id\":\"x\",\"rev\":\"1-abc\"}");
        assertThatThrownBy(() -> ops.execute(CouchDbOperation.PUT, in("id", "x", "document", "{\"v\": 1}")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(202));
    }

    @Test
    void aDeleteAnsweredWith202IsNotReportedAsConfirmed() throws Exception {
        CouchDbOperations ops = stub(202, "{\"ok\":true,\"id\":\"x\",\"rev\":\"2-abc\"}");
        assertThatThrownBy(() -> ops.execute(CouchDbOperation.DELETE, in("id", "x", "rev", "1-abc")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(202));
    }

    @Test
    void aBulkAnsweredWith202IsNotReportedAsConfirmed() throws Exception {
        CouchDbOperations ops = stub(202, "[{\"ok\":true,\"id\":\"x\",\"rev\":\"1-abc\"}]");
        assertThatThrownBy(() -> ops.execute(CouchDbOperation.BULK, in("documents", "[{\"_id\": \"x\"}]")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(202));
    }

    // connector RC-2: a null key input must not turn a filtered read into an unfiltered one

    @Test
    void aNullViewKeyInputFailsInsteadOfReadingEveryRow() throws Exception {
        for (String input : List.of("key", "keys", "startKey", "endKey")) {
            requests.clear();
            CouchDbOperations ops = stub(200, "{\"total_rows\":1,\"offset\":0,\"rows\":[]}");
            Map<String, Object> inputs = in("designDoc", "d", "view", "v");
            inputs.put(input, null);
            assertThatThrownBy(() -> ops.execute(CouchDbOperation.VIEW, inputs))
                    .as("null %s", input)
                    .isInstanceOf(CouchDbConnectorException.class);
            assertThat(requests).as("no request for null %s", input).isEmpty();
            server.stop(0);
        }
    }

    // security RC-1: ids with '.', '..' or '_'-led segments after '/'

    private static final List<String> TRAVERSAL_IDS =
            List.of("a/..", "../x", "a/./b", "a/../../_users/u", "x/_design/y");

    @Test
    void idsWithDotSegmentsOrUnderscoreSegmentsAreRefused() throws Exception {
        CouchDbOperations ops = stub(200, "{\"_rev\":\"1-abc\"}");
        for (String id : TRAVERSAL_IDS) {
            assertThatThrownBy(() -> ops.execute(CouchDbOperation.GET, in("id", id)))
                    .as("id %s", id)
                    .isInstanceOf(CouchDbConnectorException.class);
        }
    }

    /** Evidence for the reading of the finding: what actually goes on the wire for those ids. */
    @Test
    void theseIdsGoOnTheWireAsOneEncodedPathSegment() throws Exception {
        CouchDbOperations ops = stub(200, "{\"_rev\":\"1-abc\"}");
        for (String id : TRAVERSAL_IDS) {
            try {
                ops.execute(CouchDbOperation.GET, in("id", id));
            } catch (CouchDbConnectorException refused) {
                // a fix may refuse them; then nothing was sent for that id
            }
        }
        for (String request : requests) {
            String path = request.split(" ")[1];
            assertThat(path).as(request).matches("/inspections/[^/]+");
        }
    }

    // second pass: a blank key, database names and control characters

    @Test
    void aBlankViewKeyFailsInsteadOfBeingSentAsNothing() throws Exception {
        for (String input : List.of("key", "startKey", "endKey")) {
            requests.clear();
            CouchDbOperations ops = stub(200, "{\"total_rows\":1,\"offset\":0,\"rows\":[]}");
            assertThatThrownBy(() -> ops.execute(CouchDbOperation.VIEW, in("designDoc", "d", "view", "v", input, " ")))
                    .as("blank %s", input)
                    .isInstanceOf(CouchDbConnectorException.class);
            assertThat(requests).as("no request for blank %s", input).isEmpty();
            server.stop(0);
        }
    }

    @Test
    void aDatabaseNameWithAnUnderscoreSegmentAndControlCharactersAreRefused() throws Exception {
        CouchDbOperations ops = stub(200, "{\"_rev\":\"1-abc\"}");
        assertThatThrownBy(() -> ops.execute(CouchDbOperation.GET, in("database", "x/_design/y", "id", "a")))
                .isInstanceOf(CouchDbConnectorException.class);
        assertThatThrownBy(() -> ops.execute(CouchDbOperation.VIEW, in("designDoc", "d\ne", "view", "v")))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("control characters");
        assertThatThrownBy(() -> ops.execute(CouchDbOperation.GET, in("id", "a\u0007b")))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("control characters");
        assertThat(requests).isEmpty();
    }
}
