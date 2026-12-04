/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static io.github.kthoms.operaton.connector.vectorstore.Support.ingest;
import static io.github.kthoms.operaton.connector.vectorstore.Support.search;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

/** The contract against pgvector in a real PostgreSQL container, plus what only a database can show. */
class PgVectorServiceTest extends ServiceContractTest {

    @Override
    StoreConfig storeConfig() {
        return PgVectorServer.store("fake", FakeEmbeddingsServer.DIMENSIONS);
    }

    @Override
    boolean checksDimension() {
        return true;
    }

    @Test
    void chunksSurviveANewServiceAndLandInTheConfiguredTable() throws SQLException {
        StoreConfig config = storeConfig();
        Support.service(fake, config, Support.limits()).ingest(ingest("persisted", ServiceContractTest.REFUND));

        VectorStoreService other = Support.service(fake, config, Support.limits());

        assertThat(other.search(search("damaged goods refund")).matches())
                .extracting(SearchMatch::documentId)
                .containsExactly("persisted");
        try (Connection connection = PgVectorServer.connection();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("select count(*) from " + config.getTable())) {
            rows.next();
            assertThat(rows.getInt(1)).isEqualTo(1);
        }
    }

    @Test
    void createTableFalseFailsLoudlyWhenTheTableIsMissing() {
        StoreConfig config = storeConfig();
        config.setCreateTable(false);
        VectorStoreService strict = Support.service(fake, config, Support.limits());

        assertThatThrownBy(() -> strict.ingest(ingest("d", "some text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("writing 1 chunks failed")
                .hasRootCauseInstanceOf(SQLException.class);
        assertThatThrownBy(() -> strict.search(search("some text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("the store query failed");
    }

    @Test
    void anUnreachableDatabaseFailsTheCallNotTheStartAndTheNextCallTriesAgain() {
        StoreConfig config = storeConfig();
        int realPort = config.getPort();
        config.setPort(1);
        config.setTimeout(java.time.Duration.ofSeconds(2));
        VectorStoreService broken = Support.service(fake, config, Support.limits());

        assertThatThrownBy(() -> broken.ingest(ingest("d", "some text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("pgvector table");
        assertThatThrownBy(() -> broken.search(search("some text"))).isInstanceOf(VectorStoreException.class);
        assertThat(realPort).isNotEqualTo(1);
    }

    @Test
    void useIndexCreatesAnIndex() throws SQLException {
        StoreConfig config = storeConfig();
        config.setUseIndex(true);

        Support.service(fake, config, Support.limits()).ingest(ingest("d", "some text"));

        try (Connection connection = PgVectorServer.connection();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("select count(*) from pg_indexes where tablename = '"
                        + config.getTable() + "' and indexdef like '%ivfflat%'")) {
            rows.next();
            assertThat(rows.getInt(1)).isEqualTo(1);
        }
    }

    @Test
    void aNumericFilterOverAKeyThatAlsoHoldsTextComparesAsText() {
        service.ingest(ingest("a", "alpha text", Support.map("rev", 3)));
        service.ingest(ingest("b", "beta text", Support.map("rev", "draft")));

        assertThat(service.search(search("text", Support.map("rev", 3))).matches())
                .extracting(SearchMatch::documentId)
                .containsExactly("a");
        assertThat(service.search(search("text", Support.map("rev", "draft"))).matches())
                .extracting(SearchMatch::documentId)
                .containsExactly("b");
    }

    private static int rows(String table) throws SQLException {
        try (Connection connection = PgVectorServer.connection();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("select count(*) from " + table)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    @Test
    void servicesThatShareATableAndIngestTheSameDocumentsConcurrentlyLeaveOneCopy() throws Exception {
        StoreConfig config = storeConfig();
        VectorStoreService a = Support.service(fake, config, Support.limits());
        VectorStoreService b = Support.service(fake, new StoreConfig(config), Support.limits());
        int documents = 16;
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            text.append("Sentence number ")
                    .append(i)
                    .append(" talks about topic")
                    .append(i)
                    .append(". ");
        }
        int chunksPerDocument =
                a.ingest(ingest("probe", text.toString(), 120, 30)).chunkCount();
        a.delete(null, "probe");
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (VectorStoreService service : java.util.List.of(a, b)) {
                for (int d = 0; d < documents; d++) {
                    String id = "doc-" + d;
                    futures.add(pool.submit(() -> service.ingest(ingest(id, text.toString(), 120, 30))));
                    // a retry of the same job with replace=false
                    futures.add(pool.submit(() -> service.ingest(new VectorStoreService.IngestRequest(
                            null, id, text.toString(), null, null, 120, 30, null, false))));
                }
            }
            for (java.util.concurrent.Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(rows(config.getTable())).isEqualTo(documents * chunksPerDocument);
    }

    @Test
    void servicesThatOpenAFreshDatabaseConcurrentlyAllCreateTheTableOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            StoreConfig config = storeConfig();
            int services = 6;
            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(services);
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(services);
            try {
                java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
                for (int i = 0; i < services; i++) {
                    int n = i;
                    VectorStoreService opened = Support.service(fake, new StoreConfig(config), Support.limits());
                    futures.add(pool.submit(() -> {
                        barrier.await();
                        return opened.ingest(ingest("d" + n, "text of document " + n));
                    }));
                }
                for (java.util.concurrent.Future<?> future : futures) {
                    future.get();
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(rows(config.getTable())).isEqualTo(services);
        }
    }
}
