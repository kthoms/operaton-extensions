/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builders shared by the tests. */
final class Support {

    private Support() {}

    /** Embedding model {@code fake} (OpenAI-compatible) at the server. */
    static EmbeddingModelConfig model(FakeEmbeddingsServer server) {
        EmbeddingModelConfig config = new EmbeddingModelConfig();
        config.setProvider("openai");
        config.setBaseUrl(server.baseUrl());
        config.setModel("fake-embed");
        config.setApiKey("sk-test");
        config.setMaxRetries(0);
        return config;
    }

    static StoreConfig inMemory(String embeddingModel) {
        StoreConfig config = new StoreConfig();
        config.setType("in-memory");
        config.setEmbeddingModel(embeddingModel);
        return config;
    }

    static VectorStoreService.Limits limits() {
        return new VectorStoreService.Limits(
                VectorStorePlugin.DEFAULT_MAX_DOCUMENT_BYTES,
                VectorStorePlugin.DEFAULT_MAX_CHUNKS_PER_DOCUMENT,
                VectorStorePlugin.DEFAULT_MAX_QUERY_LENGTH,
                VectorStorePlugin.DEFAULT_MAX_SEARCH_RESULTS,
                VectorStorePlugin.DEFAULT_CHUNK_SIZE,
                VectorStorePlugin.DEFAULT_CHUNK_OVERLAP);
    }

    /** A service with one store named {@code default} and the model {@code fake}. */
    static VectorStoreService service(
            FakeEmbeddingsServer server, StoreConfig store, VectorStoreService.Limits limits) {
        return new VectorStoreService(Map.of("fake", model(server)), Map.of("default", store), "default", limits);
    }

    static VectorStoreService.IngestRequest ingest(String documentId, String text) {
        return new VectorStoreService.IngestRequest(null, documentId, text, null, null, null, null, null, null);
    }

    static VectorStoreService.IngestRequest ingest(String documentId, String text, Map<String, Object> metadata) {
        return new VectorStoreService.IngestRequest(null, documentId, text, null, null, null, null, metadata, null);
    }

    static VectorStoreService.IngestRequest ingest(String documentId, String text, int chunkSize, int overlap) {
        return new VectorStoreService.IngestRequest(null, documentId, text, null, null, chunkSize, overlap, null, null);
    }

    static VectorStoreService.SearchRequest search(String query) {
        return new VectorStoreService.SearchRequest(null, query, null, null, null);
    }

    static VectorStoreService.SearchRequest search(String query, int maxResults) {
        return new VectorStoreService.SearchRequest(null, query, maxResults, null, null);
    }

    static VectorStoreService.SearchRequest search(String query, Map<String, Object> filter) {
        return new VectorStoreService.SearchRequest(null, query, null, null, filter);
    }

    static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    static Path resource(String name) {
        try {
            return Path.of(Support.class.getResource("/" + name).toURI());
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
