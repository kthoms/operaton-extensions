/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Class-level check: process data (document text, queries, ids, metadata, filters, parameter values) and a
 * provider's error body never reach an exception message of the connector, because incident messages are
 * stored in the engine database and shown in Cockpit. A marker is pushed through every site that builds a
 * message from input, against both store types; the exceptions are required to happen (a call that
 * unexpectedly succeeds fails the test) and to carry the marker nowhere in the connector's own messages.
 */
class MessageHygieneTest {

    static final String MARKER = "SECRET-MARKER-7c1d";

    static FakeEmbeddingsServer fake;

    @BeforeAll
    static void start() {
        fake = new FakeEmbeddingsServer();
    }

    @AfterAll
    static void stop() {
        fake.close();
    }

    private static Map<String, Object> inputs(Object... keysAndValues) {
        return Support.map(keysAndValues);
    }

    private static List<Callable<Object>> sites(VectorStoreService service) {
        VectorStoreOperation ingest = VectorStoreOperation.INGEST;
        VectorStoreOperation search = VectorStoreOperation.SEARCH;
        VectorStoreOperation delete = VectorStoreOperation.DELETE;
        List<Callable<Object>> sites = new ArrayList<>();
        // ingest: text, file, ids, sizes, metadata
        sites.add(() -> service.ingest(Support.ingest(MARKER.repeat(40), "text")));
        sites.add(() -> service.ingest(Support.ingest(" ", MARKER)));
        sites.add(() -> service.ingest(Support.ingest("d", MARKER, 0, 0)));
        sites.add(() -> service.ingest(Support.ingest("d", MARKER, 10, 10)));
        sites.add(() -> service.ingest(Support.ingest("d", MARKER.repeat(2_000_000))));
        sites.add(() -> service.ingest(new VectorStoreService.IngestRequest(
                null, "d", MARKER, MARKER.getBytes(StandardCharsets.UTF_8), null, null, null, null, null)));
        sites.add(() -> service.ingest(new VectorStoreService.IngestRequest(
                null, "d", null, (MARKER + "\0").getBytes(StandardCharsets.UTF_8), null, null, null, null, null)));
        sites.add(() -> service.ingest(new VectorStoreService.IngestRequest(
                null, "d", null, ("ÿþ" + MARKER).getBytes(StandardCharsets.ISO_8859_1), null, null, null, null, null)));
        sites.add(() -> service.ingest(new VectorStoreService.IngestRequest(
                null, "d", null, MARKER.getBytes(StandardCharsets.UTF_8), MARKER, null, null, null, null)));
        sites.add(() -> service.ingest(new VectorStoreService.IngestRequest(
                null,
                "d",
                null,
                new java.io.ByteArrayInputStream(new byte[6 * 1024 * 1024]),
                "UTF-8",
                null,
                null,
                null,
                null)));
        sites.add(() -> service.ingest(new VectorStoreService.IngestRequest(
                null, "d", Map.of(MARKER, MARKER), null, null, null, null, null, null)));
        sites.add(() -> service.ingest(
                new VectorStoreService.IngestRequest(MARKER, "d", "text", null, null, null, null, null, null)));
        sites.add(() -> service.ingest(Support.ingest("d", "text", Support.map(MARKER + " x", "v"))));
        sites.add(() -> service.ingest(Support.ingest("d", "text", Support.map("documentId", MARKER))));
        sites.add(() -> service.ingest(Support.ingest("d", "text", Support.map("k", MARKER.repeat(500)))));
        sites.add(() -> service.ingest(Support.ingest("d", "text", Support.map("k", List.of(MARKER)))));
        sites.add(() -> service.ingest(Support.ingest("d", "text", Support.map("k", new StringBuilder(MARKER)))));
        sites.add(() -> service.ingest(
                new VectorStoreService.IngestRequest(null, "d", "text", null, null, null, null, MARKER, null)));
        // search: query, filter, bounds
        sites.add(() -> service.search(Support.search(MARKER.repeat(2000))));
        sites.add(() -> service.search(Support.search(" ")));
        sites.add(() -> service.search(Support.search("x", Support.map(MARKER + " x", "v"))));
        sites.add(() -> service.search(Support.search("x", Support.map("k", List.of(MARKER, 1)))));
        sites.add(() -> service.search(Support.search("x", Support.map("k", MARKER.repeat(500)))));
        sites.add(() -> service.search(Support.search("x", Support.map("k", new StringBuilder(MARKER)))));
        sites.add(() -> service.search(new VectorStoreService.SearchRequest(null, "x", null, null, MARKER)));
        sites.add(() -> service.search(new VectorStoreService.SearchRequest(MARKER, "x", null, null, null)));
        // delete
        sites.add(() -> service.delete(MARKER, "d"));
        sites.add(() -> service.delete(null, MARKER.repeat(40)));
        // operation inputs: wrong types and unparsable values
        sites.add(
                () -> ingest.execute(inputs("documentId", "d", "text", "t", "chunkSize", MARKER), service, null, null));
        sites.add(() -> ingest.execute(inputs("documentId", "d", "text", "t", "replace", MARKER), service, null, null));
        sites.add(() -> ingest.execute(inputs("documentId", "d", "text", List.of(MARKER)), service, null, null));
        sites.add(() -> ingest.execute(inputs("documentId", 42, "text", "t"), service, null, null));
        sites.add(() -> ingest.execute(
                inputs("documentId", "d", "text", "t", "chunkSize", new StringBuilder(MARKER)), service, null, null));
        sites.add(() -> ingest.execute(
                inputs("documentId", "d", "text", "t", "replace", new StringBuilder(MARKER)), service, null, null));
        sites.add(() -> ingest.execute(
                inputs("documentId", "d", "text", "t", "chunkSize", 5_000_000_000L), service, null, null));
        sites.add(() -> search.execute(inputs("query", "x", "maxResults", MARKER), service, null, null));
        sites.add(() -> search.execute(inputs("query", "x", "minScore", MARKER), service, null, null));
        sites.add(
                () -> search.execute(inputs("query", "x", "minScore", new StringBuilder(MARKER)), service, null, null));
        sites.add(() -> search.execute(inputs("query", new StringBuilder(MARKER)), service, null, null));
        sites.add(() -> search.execute(inputs("query", "x", "resultVariable", "v"), service, null, null));
        sites.add(() -> delete.execute(inputs("documentId", "d", "apiKey", MARKER), service, null, null));
        return sites;
    }

    private static void assertNoMarker(VectorStoreService service, String label) {
        int index = 0;
        for (Callable<Object> site : sites(service)) {
            index++;
            Throwable thrown = null;
            try {
                site.call();
            } catch (Throwable e) {
                thrown = e;
            }
            assertThat(thrown).as(label + ": site " + index + " must fail").isNotNull();
            for (Throwable cause = thrown; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
                if (cause instanceof VectorStoreException) {
                    assertThat(cause.getMessage())
                            .as(label + ": site " + index + " message")
                            .doesNotContain(MARKER);
                }
            }
        }
    }

    @Test
    void noInputValueReachesAnExceptionMessageInMemory() {
        assertNoMarker(Support.service(fake, Support.inMemory("fake"), Support.limits()), "in-memory");
    }

    @Test
    void noInputValueReachesAnExceptionMessageWithPgvector() {
        assertNoMarker(
                Support.service(fake, PgVectorServer.store("fake", FakeEmbeddingsServer.DIMENSIONS), Support.limits()),
                "pgvector");
    }

    @Test
    void storeAndProviderFailuresDoNotEchoInputEither() {
        StoreConfig missingTable = PgVectorServer.store("fake", FakeEmbeddingsServer.DIMENSIONS);
        missingTable.setCreateTable(false);
        VectorStoreService noTable = Support.service(fake, missingTable, Support.limits());
        Map<String, Callable<Object>> failures = new LinkedHashMap<>();
        failures.put("write", () -> noTable.ingest(Support.ingest(MARKER, "text " + MARKER, Support.map("k", MARKER))));
        failures.put("read", () -> noTable.search(Support.search(MARKER, Support.map("k", MARKER))));
        failures.put("delete", () -> noTable.delete(null, MARKER));
        VectorStoreService memory = Support.service(fake, Support.inMemory("fake"), Support.limits());
        failures.put("embed", () -> {
            fake.failWith(400, "{\"error\":\"" + MARKER + "\"}");
            try {
                return memory.ingest(Support.ingest("d", MARKER));
            } finally {
                fake.reset();
            }
        });
        failures.put("embed-query", () -> {
            fake.failWith(400, "{\"error\":\"" + MARKER + "\"}");
            try {
                return memory.search(Support.search(MARKER));
            } finally {
                fake.reset();
            }
        });

        failures.forEach((label, call) -> {
            Throwable thrown = null;
            try {
                call.call();
            } catch (Throwable e) {
                thrown = e;
            }
            assertThat(thrown).as(label).isInstanceOf(VectorStoreException.class);
            assertThat(thrown.getMessage()).as(label).doesNotContain(MARKER);
        });
    }
}
