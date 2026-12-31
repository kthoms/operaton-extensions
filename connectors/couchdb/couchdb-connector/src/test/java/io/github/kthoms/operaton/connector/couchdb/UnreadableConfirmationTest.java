/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static io.github.kthoms.operaton.connector.couchdb.CouchDbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * ERR-9: a server that confirms a write (HTTP 2xx) with an answer the connector cannot read. A stub HTTP server of
 * CouchDB's protocol stands in for the server. The step must complete, the outputs it cannot fill are unset (null) and
 * a WARN says why: failing would make the job retry repeat a write that was already applied.
 */
class UnreadableConfirmationTest {

    private HttpServer server;
    private ListAppender<ILoggingEvent> logs;
    private Logger operationsLog;

    @BeforeEach
    void captureLog() {
        operationsLog = (Logger) LoggerFactory.getLogger(CouchDbOperations.class);
        operationsLog.setLevel(Level.WARN);
        logs = new ListAppender<>();
        logs.start();
        operationsLog.addAppender(logs);
    }

    @AfterEach
    void stop() {
        operationsLog.detachAppender(logs);
        if (server != null) {
            server.stop(0);
        }
    }

    private CouchDbOperations stub(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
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

    private List<String> warnings() {
        return logs.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void aPutConfirmedWithoutRevOrIdCompletesWithBothOutputsUnsetAndWarns() throws Exception {
        CouchDbOperations operations = stub(201, "{\"ok\":true}");

        Map<String, Object> out =
                operations.execute(CouchDbOperation.PUT, in("id", "insp-1", "document", "{\"status\": \"OPEN\"}"));

        assertThat(out).hasSize(2).containsEntry("id", null).containsEntry("rev", null);
        assertThat(warnings())
                .containsExactly(
                        "couchdb-put on database 'inspections': CouchDB confirmed the write but its answer has no"
                                + " usable 'id'; the output 'id' is left unset",
                        "couchdb-put of document 'insp-1' on database 'inspections': CouchDB confirmed the write but"
                                + " its answer has no valid 'rev'; the output 'rev' is left unset");
    }

    @Test
    void aPutConfirmedWithIdButWithoutRevKeepsTheIdAndLeavesRevUnset() throws Exception {
        CouchDbOperations operations = stub(201, "{\"ok\":true,\"id\":\"insp-1\"}");

        Map<String, Object> out =
                operations.execute(CouchDbOperation.PUT, in("id", "insp-1", "document", "{\"status\": \"OPEN\"}"));

        assertThat(out).hasSize(2).containsEntry("id", "insp-1").containsEntry("rev", null);
        assertThat(warnings())
                .containsExactly(
                        "couchdb-put of document 'insp-1' on database 'inspections': CouchDB confirmed the write but"
                                + " its answer has no valid 'rev'; the output 'rev' is left unset");
    }

    @Test
    void aDeleteConfirmedWithoutRevCompletesWithRevUnsetAndWarns() throws Exception {
        CouchDbOperations operations = stub(200, "{\"ok\":true,\"id\":\"insp-1\"}");

        Map<String, Object> out = operations.execute(
                CouchDbOperation.DELETE, in("id", "insp-1", "rev", "1-967a00dff5e02add41819138abb3284d"));

        assertThat(out)
                .hasSize(3)
                .containsEntry("deleted", true)
                .containsEntry("id", "insp-1")
                .containsEntry("rev", null);
        assertThat(warnings())
                .containsExactly(
                        "couchdb-delete of document 'insp-1' on database 'inspections': CouchDB confirmed the write"
                                + " but its answer has no valid 'rev'; the output 'rev' is left unset");
    }

    @Test
    void aBulkConfirmedWithANonArrayAnswerLeavesEveryOutputUnsetAndWarns() throws Exception {
        CouchDbOperations operations = stub(201, "{\"ok\":true}");

        Map<String, Object> out =
                operations.execute(CouchDbOperation.BULK, in("documents", "[{\"_id\": \"a\"}, {\"_id\": \"b\"}]"));

        assertThat(out)
                .containsOnlyKeys("written", "failed", "failures", "conflicts", "results")
                .containsEntry("written", null)
                .containsEntry("failed", null)
                .containsEntry("failures", null)
                .containsEntry("conflicts", null)
                .containsEntry("results", null);
        assertThat(warnings())
                .containsExactly("couchdb-bulk on database 'inspections': CouchDB accepted 2 document(s) with HTTP 201"
                        + " but answered with a OBJECT instead of one result per document; the outputs are left unset");
    }

    @Test
    void aBulkConfirmedWithTheWrongNumberOfResultsLeavesEveryOutputUnsetAndWarns() throws Exception {
        CouchDbOperations operations = stub(201, "[{\"ok\":true,\"id\":\"a\",\"rev\":\"1-abc\"}]");

        Map<String, Object> out =
                operations.execute(CouchDbOperation.BULK, in("documents", "[{\"_id\": \"a\"}, {\"_id\": \"b\"}]"));

        assertThat(out)
                .containsOnlyKeys("written", "failed", "failures", "conflicts", "results")
                .containsEntry("written", null)
                .containsEntry("failed", null)
                .containsEntry("failures", null)
                .containsEntry("conflicts", null)
                .containsEntry("results", null);
        assertThat(warnings())
                .containsExactly("couchdb-bulk on database 'inspections': CouchDB accepted 2 document(s) with HTTP 201"
                        + " but answered with 1 result(s) instead of one result per document; the outputs are left"
                        + " unset");
    }
}
