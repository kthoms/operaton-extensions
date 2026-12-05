/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.autoconfigure;

import io.github.kthoms.operaton.connector.vectorstore.EmbeddingModelConfig;
import io.github.kthoms.operaton.connector.vectorstore.StoreConfig;
import io.github.kthoms.operaton.connector.vectorstore.VectorStorePlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.vector-store.*}, mapped onto {@link VectorStorePlugin}. */
@ConfigurationProperties(prefix = VectorStoreProperties.PREFIX)
public class VectorStoreProperties {

    public static final String PREFIX = "operaton.extensions.connector.vector-store";

    /** Whether to register the VectorStorePlugin. */
    private boolean enabled = true;

    /** Name of the store used when a task names none. */
    private String defaultStore = VectorStorePlugin.DEFAULT_STORE_NAME;

    /** Most characters of a text, or bytes of a file, per document. */
    private int maxDocumentBytes = VectorStorePlugin.DEFAULT_MAX_DOCUMENT_BYTES;

    /** Most chunks a document may be split into (1 to 100000). */
    private int maxChunksPerDocument = VectorStorePlugin.DEFAULT_MAX_CHUNKS_PER_DOCUMENT;

    /** Most characters of a search query (1 to 100000). */
    private int maxQueryLength = VectorStorePlugin.DEFAULT_MAX_QUERY_LENGTH;

    /** Most matches a search may ask for (1 to 1000). */
    private int maxSearchResults = VectorStorePlugin.DEFAULT_MAX_SEARCH_RESULTS;

    /** Chunk size in characters of an ingest that names none (50 to 20000). */
    private int defaultChunkSize = VectorStorePlugin.DEFAULT_CHUNK_SIZE;

    /** Chunk overlap in characters of an ingest that names none; smaller than the chunk size. */
    private int defaultChunkOverlap = VectorStorePlugin.DEFAULT_CHUNK_OVERLAP;

    /** The named embedding models: embedding-models.<name>.provider, base-url, model, api-key, dimensions, ... */
    private Map<String, EmbeddingModelConfig> embeddingModels = new LinkedHashMap<>();

    /** The named stores: stores.<name>.type, embedding-model, host, port, database, user, password, table, ... */
    private Map<String, StoreConfig> stores = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultStore() {
        return defaultStore;
    }

    public void setDefaultStore(String defaultStore) {
        this.defaultStore = defaultStore;
    }

    public int getMaxDocumentBytes() {
        return maxDocumentBytes;
    }

    public void setMaxDocumentBytes(int maxDocumentBytes) {
        this.maxDocumentBytes = maxDocumentBytes;
    }

    public int getMaxChunksPerDocument() {
        return maxChunksPerDocument;
    }

    public void setMaxChunksPerDocument(int maxChunksPerDocument) {
        this.maxChunksPerDocument = maxChunksPerDocument;
    }

    public int getMaxQueryLength() {
        return maxQueryLength;
    }

    public void setMaxQueryLength(int maxQueryLength) {
        this.maxQueryLength = maxQueryLength;
    }

    public int getMaxSearchResults() {
        return maxSearchResults;
    }

    public void setMaxSearchResults(int maxSearchResults) {
        this.maxSearchResults = maxSearchResults;
    }

    public int getDefaultChunkSize() {
        return defaultChunkSize;
    }

    public void setDefaultChunkSize(int defaultChunkSize) {
        this.defaultChunkSize = defaultChunkSize;
    }

    public int getDefaultChunkOverlap() {
        return defaultChunkOverlap;
    }

    public void setDefaultChunkOverlap(int defaultChunkOverlap) {
        this.defaultChunkOverlap = defaultChunkOverlap;
    }

    public Map<String, EmbeddingModelConfig> getEmbeddingModels() {
        return embeddingModels;
    }

    public void setEmbeddingModels(Map<String, EmbeddingModelConfig> embeddingModels) {
        this.embeddingModels = embeddingModels;
    }

    public Map<String, StoreConfig> getStores() {
        return stores;
    }

    public void setStores(Map<String, StoreConfig> stores) {
        this.stores = stores;
    }
}
