/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static io.github.kthoms.operaton.connector.vectorstore.Support.ingest;
import static io.github.kthoms.operaton.connector.vectorstore.Support.search;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The service validates and keeps snapshots of the caller's store and embedding model configs. */
class ConfigSnapshotTest {

    static FakeEmbeddingsServer fake;

    @BeforeAll
    static void startServer() {
        fake = new FakeEmbeddingsServer();
    }

    @AfterAll
    static void stopServer() {
        fake.close();
    }

    @Test
    void changingTheCallersConfigsAfterConstructionDoesNotChangeWhatTheServiceUses() {
        EmbeddingModelConfig model = Support.model(fake);
        StoreConfig store = Support.inMemory("fake");
        VectorStoreService service =
                new VectorStoreService(Map.of("fake", model), Map.of("default", store), "default", Support.limits());

        store.setEmbeddingModel("evil");
        store.setType("pgvector");
        model.setBaseUrl("http://evil.test");

        service.ingest(ingest("doc", "Refunds are paid within 14 days."));
        SearchResult result = service.search(search("refund"));

        assertThat(result.embeddingModel()).isEqualTo("fake");
        assertThat(result.matches()).extracting(SearchMatch::documentId).containsExactly("doc");
    }

    /** The validated object is the snapshot: a caller's subclass that changes itself while validating is never run. */
    @Test
    void validatesTheSnapshotNotTheCallersObject() {
        StoreConfig flipping = new StoreConfig() {
            @Override
            public void validate(String name) {
                super.validate(name);
                setEmbeddingModel("evil");
            }
        };
        flipping.setType("in-memory");
        flipping.setEmbeddingModel("fake");

        VectorStoreService service = new VectorStoreService(
                Map.of("fake", Support.model(fake)), Map.of("default", flipping), "default", Support.limits());

        service.ingest(ingest("doc", "Refunds are paid within 14 days."));
        assertThat(service.search(search("refund")).embeddingModel()).isEqualTo("fake");
    }
}
