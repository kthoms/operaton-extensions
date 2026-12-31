/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static io.github.kthoms.operaton.connector.couchdb.CouchDbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Adversarial cases against a real CouchDB 3 that the main integration test does not cover: ids and database names
 * with characters that need percent-encoding, view paging with skip, and two writers racing on one revision.
 */
class CouchDbEdgeCasesIT {

    static CouchDbOperations operations;
    String db;

    @BeforeAll
    static void connect() {
        operations = new CouchDbOperations(new CouchDbClientRegistry(Map.of("default", CouchDbSupport.properties())));
    }

    @BeforeEach
    void database() {
        db = CouchDbSupport.newDatabase();
    }

    private Map<String, Object> run(CouchDbOperation operation, Map<String, Object> inputs) {
        if (!inputs.containsKey("database")) {
            inputs.put("database", db);
        }
        return operations.execute(operation, inputs);
    }

    @Test
    void unicodePercentPlusAndQuoteIdsRoundTripAsOneDocumentEach() {
        List<String> ids = List.of(
                "caf\u00e9-\u00fc\u00df",
                "\u65e5\u672c\u8a9e",
                "emoji-\uD83D\uDE80",
                "100%25",
                "a+b c",
                "q\"uote",
                "50%");
        for (String id : ids) {
            Map<String, Object> created = run(CouchDbOperation.PUT, in("id", id, "document", "{\"v\": 1}"));
            assertThat(created).containsEntry("id", id);
            Map<String, Object> read = run(CouchDbOperation.GET, in("id", id));
            assertThat(read).containsEntry("found", true).containsEntry("id", id);
            @SuppressWarnings("unchecked")
            Map<String, Object> document = (Map<String, Object>) read.get("result");
            assertThat(document).containsEntry("_id", id).containsEntry("v", 1);
        }
        JsonNode all = CouchDbSupport.request("GET", "/" + db + "/_all_docs", null);
        List<String> stored = new ArrayList<>();
        all.path("rows").forEach(row -> stored.add(row.path("id").asText()));
        assertThat(stored).containsExactlyInAnyOrderElementsOf(ids);
    }

    @Test
    void aDatabaseNameWithASlashIsOneEncodedSegment() {
        String name = "t" + db.substring(1) + "/sub";
        CouchDbSupport.request("PUT", "/" + name.replace("/", "%2F"), null);

        Map<String, Object> created =
                operations.execute(CouchDbOperation.PUT, in("database", name, "id", "d1", "document", "{\"v\": 1}"));

        assertThat(created).containsEntry("id", "d1");
        assertThat(operations.execute(CouchDbOperation.GET, in("database", name, "id", "d1")))
                .containsEntry("found", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void viewSkipAndLimitPageThroughTheRowsAndReportHasMore() {
        for (int n = 1; n <= 5; n++) {
            CouchDbSupport.store(db, "doc-" + n, "{\"n\": " + n + "}");
        }
        CouchDbSupport.store(
                db, "_design/d", "{\"views\": {\"by-n\": {\"map\": \"function (doc) { emit(doc.n, null); }\"}}}");

        Map<String, Object> middle =
                run(CouchDbOperation.VIEW, in("designDoc", "d", "view", "by-n", "skip", 1, "limit", 2));
        assertThat(((List<Map<String, Object>>) middle.get("result"))
                        .stream().map(r -> r.get("key")).toList())
                .containsExactly(2, 3);
        assertThat(middle)
                .containsEntry("count", 2L)
                .containsEntry("hasMore", true)
                .containsEntry("totalRows", 5L);
        assertThat(middle).containsEntry("offset", 1L);

        Map<String, Object> last =
                run(CouchDbOperation.VIEW, in("designDoc", "d", "view", "by-n", "skip", 3, "limit", 2));
        assertThat(((List<Map<String, Object>>) last.get("result"))
                        .stream().map(r -> r.get("key")).toList())
                .containsExactly(4, 5);
        assertThat(last).containsEntry("count", 2L).containsEntry("hasMore", false);

        Map<String, Object> beyond =
                run(CouchDbOperation.VIEW, in("designDoc", "d", "view", "by-n", "skip", 9, "limit", 2));
        assertThat((List<?>) beyond.get("result")).isEmpty();
        assertThat(beyond).containsEntry("count", 0L).containsEntry("hasMore", false);
    }

    @Test
    void twoWritersRacingOnOneRevisionAreExactlyOneWinnerAndOneConflict() throws Exception {
        String rev1 = (String) run(CouchDbOperation.PUT, in("id", "race", "document", "{\"v\": 0}"))
                .get("rev");
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> writers = new ArrayList<>();
            for (int w = 1; w <= 2; w++) {
                int value = w;
                Callable<Object> write = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        return run(
                                CouchDbOperation.PUT,
                                in("id", "race", "rev", rev1, "document", "{\"v\": " + value + "}"));
                    } catch (CouchDbConnectorException e) {
                        return e;
                    }
                };
                writers.add(pool.submit(write));
            }
            List<Map<String, Object>> winners = new ArrayList<>();
            List<CouchDbConnectorException> losers = new ArrayList<>();
            for (Future<Object> writer : writers) {
                Object outcome = get(writer);
                if (outcome instanceof CouchDbConnectorException e) {
                    losers.add(e);
                } else {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> out = (Map<String, Object>) outcome;
                    winners.add(out);
                }
            }
            assertThat(winners).hasSize(1);
            assertThat(losers).hasSize(1);
            assertThat(losers.get(0).getStatus()).isEqualTo(409);
            assertThat(losers.get(0).getMessage()).contains("has changed since revision " + rev1 + " was read");
            JsonNode current = CouchDbSupport.document(db, "race");
            assertThat(current.path("_rev").asText())
                    .isEqualTo(winners.get(0).get("rev"))
                    .startsWith("2-");
        } finally {
            pool.shutdownNow();
        }
    }

    private static Object get(Future<Object> future)
            throws InterruptedException, ExecutionException, java.util.concurrent.TimeoutException {
        return future.get(60, TimeUnit.SECONDS);
    }
}
