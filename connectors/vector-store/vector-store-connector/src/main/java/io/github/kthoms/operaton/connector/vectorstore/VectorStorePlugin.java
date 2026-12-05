/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * Process engine plugin that holds the configured embedding models and vector stores of the Vector
 * Store connector. The connectors ({@code vector-store-ingest}, {@code vector-store-search},
 * {@code vector-store-delete}) and the delegates find it through the engine they run in, so several
 * engines in one JVM can use different stores.
 *
 * <p>Configure it with its setters ({@code operaton.cfg.xml}, {@code bpm-platform.xml}) or through the
 * Spring Boot starter. The configuration is validated when the engine starts (without any network
 * call); an invalid value stops the engine from starting. A store is opened on its first use. The
 * connectors additionally need the Connect plugin ({@code operaton-engine-plugin-connect}).
 */
public class VectorStorePlugin extends AbstractProcessEnginePlugin {

    /** Name of the store used when a call names none, unless {@link #setDefaultStore} says otherwise. */
    public static final String DEFAULT_STORE_NAME = "default";

    /** Default limit of a document: characters of a text, bytes of a file (5 MiB). */
    public static final int DEFAULT_MAX_DOCUMENT_BYTES = 5 * 1024 * 1024;

    /** Default limit of chunks per document. */
    public static final int DEFAULT_MAX_CHUNKS_PER_DOCUMENT = 2000;

    /** Default limit of a search query, in characters. */
    public static final int DEFAULT_MAX_QUERY_LENGTH = 8192;

    /** Default limit of matches per search. */
    public static final int DEFAULT_MAX_SEARCH_RESULTS = 100;

    /** Default chunk size in characters. */
    public static final int DEFAULT_CHUNK_SIZE = 1000;

    /** Default chunk overlap in characters. */
    public static final int DEFAULT_CHUNK_OVERLAP = 100;

    private Map<String, EmbeddingModelConfig> embeddingModels = new LinkedHashMap<>();
    private Map<String, StoreConfig> stores = new LinkedHashMap<>();
    private String defaultStore = DEFAULT_STORE_NAME;
    private int maxDocumentBytes = DEFAULT_MAX_DOCUMENT_BYTES;
    private int maxChunksPerDocument = DEFAULT_MAX_CHUNKS_PER_DOCUMENT;
    private int maxQueryLength = DEFAULT_MAX_QUERY_LENGTH;
    private int maxSearchResults = DEFAULT_MAX_SEARCH_RESULTS;
    private int defaultChunkSize = DEFAULT_CHUNK_SIZE;
    private int defaultChunkOverlap = DEFAULT_CHUNK_OVERLAP;

    private volatile VectorStoreService service;

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        Map<String, EmbeddingModelConfig> models = new LinkedHashMap<>();
        embeddingModels.forEach(
                (name, config) -> models.put(name, config == null ? null : new EmbeddingModelConfig(config)));
        Map<String, StoreConfig> copies = new LinkedHashMap<>();
        stores.forEach((name, config) -> copies.put(name, config == null ? null : new StoreConfig(config)));
        service = new VectorStoreService(
                models,
                copies,
                defaultStore,
                new VectorStoreService.Limits(
                        maxDocumentBytes,
                        maxChunksPerDocument,
                        maxQueryLength,
                        maxSearchResults,
                        defaultChunkSize,
                        defaultChunkOverlap));
    }

    /**
     * The service built when the engine started.
     *
     * @throws VectorStoreException if the engine has not been initialized with this plugin yet
     */
    public VectorStoreService getService() {
        VectorStoreService current = service;
        if (current == null) {
            throw new VectorStoreException("The Vector Store plugin has not been initialized by a process engine yet");
        }
        return current;
    }

    /**
     * Finds the plugin among an engine's plugins (also inside a {@link CompositeProcessEnginePlugin}, as
     * Spring Boot registers them) and returns its service.
     *
     * @throws VectorStoreException if the engine has no {@link VectorStorePlugin}
     */
    public static VectorStoreService serviceOf(ProcessEngineConfigurationImpl configuration) {
        if (configuration == null) {
            throw new VectorStoreException("No process engine configuration is active; the Vector Store connector"
                    + " runs only inside a process engine with the VectorStorePlugin");
        }
        VectorStorePlugin plugin = find(configuration.getProcessEnginePlugins());
        if (plugin == null) {
            throw new VectorStoreException("The process engine '" + configuration.getProcessEngineName()
                    + "' has no VectorStorePlugin; register io.github.kthoms.operaton.connector.vectorstore"
                    + ".VectorStorePlugin (or add the Spring Boot starter) and configure at least one store");
        }
        return plugin.getService();
    }

    private static VectorStorePlugin find(List<ProcessEnginePlugin> plugins) {
        if (plugins == null) {
            return null;
        }
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof VectorStorePlugin vectorStorePlugin) {
                return vectorStorePlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                VectorStorePlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    public Map<String, EmbeddingModelConfig> getEmbeddingModels() {
        return embeddingModels;
    }

    /** The named embedding models. */
    public void setEmbeddingModels(Map<String, EmbeddingModelConfig> embeddingModels) {
        this.embeddingModels = embeddingModels == null ? new LinkedHashMap<>() : new LinkedHashMap<>(embeddingModels);
    }

    /** Adds or replaces one named embedding model. */
    public VectorStorePlugin addEmbeddingModel(String name, EmbeddingModelConfig config) {
        embeddingModels.put(name, config);
        return this;
    }

    public Map<String, StoreConfig> getStores() {
        return stores;
    }

    /** The named stores. At least one is required. */
    public void setStores(Map<String, StoreConfig> stores) {
        this.stores = stores == null ? new LinkedHashMap<>() : new LinkedHashMap<>(stores);
    }

    /** Adds or replaces one named store. */
    public VectorStorePlugin addStore(String name, StoreConfig config) {
        stores.put(name, config);
        return this;
    }

    public String getDefaultStore() {
        return defaultStore;
    }

    /** The store a call without {@code store} uses. Default {@value #DEFAULT_STORE_NAME}. */
    public void setDefaultStore(String defaultStore) {
        this.defaultStore = defaultStore;
    }

    public int getMaxDocumentBytes() {
        return maxDocumentBytes;
    }

    /** Most characters of a text, or bytes of a file, per document; larger input fails. Default 5 MiB. */
    public void setMaxDocumentBytes(int maxDocumentBytes) {
        this.maxDocumentBytes = maxDocumentBytes;
    }

    public int getMaxChunksPerDocument() {
        return maxChunksPerDocument;
    }

    /** Most chunks a document may be split into, 1 to 100000; more fails. Default 2000. */
    public void setMaxChunksPerDocument(int maxChunksPerDocument) {
        this.maxChunksPerDocument = maxChunksPerDocument;
    }

    public int getMaxQueryLength() {
        return maxQueryLength;
    }

    /** Most characters of a search query, 1 to 100000; longer fails. Default 8192. */
    public void setMaxQueryLength(int maxQueryLength) {
        this.maxQueryLength = maxQueryLength;
    }

    public int getMaxSearchResults() {
        return maxSearchResults;
    }

    /** Most matches a search may ask for, 1 to 1000. Default 100. */
    public void setMaxSearchResults(int maxSearchResults) {
        this.maxSearchResults = maxSearchResults;
    }

    public int getDefaultChunkSize() {
        return defaultChunkSize;
    }

    /** Chunk size in characters of an ingest that names none, 50 to 20000. Default 1000. */
    public void setDefaultChunkSize(int defaultChunkSize) {
        this.defaultChunkSize = defaultChunkSize;
    }

    public int getDefaultChunkOverlap() {
        return defaultChunkOverlap;
    }

    /** Chunk overlap in characters of an ingest that names none; smaller than the chunk size. Default 100. */
    public void setDefaultChunkOverlap(int defaultChunkOverlap) {
        this.defaultChunkOverlap = defaultChunkOverlap;
    }
}
