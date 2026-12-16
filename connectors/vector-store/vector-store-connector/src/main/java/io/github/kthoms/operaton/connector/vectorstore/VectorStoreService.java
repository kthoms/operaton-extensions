/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.filter.Filter;
import io.github.kthoms.operaton.connector.vectorstore.internal.Content;
import io.github.kthoms.operaton.connector.vectorstore.internal.EmbeddingModels;
import io.github.kthoms.operaton.connector.vectorstore.internal.Meta;
import io.github.kthoms.operaton.connector.vectorstore.internal.StoreHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ingests documents into, searches and deletes from the configured vector stores. Built once per
 * engine by {@link VectorStorePlugin} from validated configuration; immutable afterwards and safe for
 * concurrent use by the job executor (the LangChain4j models are thread-safe, a document is replaced
 * under a per-store lock).
 *
 * <p>Failures are {@link VectorStoreException}s whose messages name the operation, the store, the model
 * and the parameter, never document text, queries or metadata values.
 */
public final class VectorStoreService {

    private static final Logger LOG = LoggerFactory.getLogger(VectorStoreService.class);

    /** Longest document id. */
    public static final int MAX_DOCUMENT_ID = 255;

    /** Smallest chunk size accepted, in characters (a smaller one only multiplies the chunks of a text). */
    public static final int MIN_CHUNK_SIZE = 50;

    /** Largest chunk size accepted, in characters. */
    public static final int MAX_CHUNK_SIZE = 20_000;

    /** Number of matches of a search that names no {@code maxResults}. */
    public static final int DEFAULT_MAX_RESULTS = 5;

    /**
     * The limits of the service.
     *
     * @param maxDocumentBytes most characters of a text, or bytes of a file, per document
     * @param maxChunksPerDocument most chunks a document may be split into
     * @param maxQueryLength most characters of a search query
     * @param maxSearchResults most matches a search may ask for
     * @param defaultChunkSize chunk size in characters when a call names none
     * @param defaultChunkOverlap chunk overlap in characters when a call names none
     */
    public record Limits(
            int maxDocumentBytes,
            int maxChunksPerDocument,
            int maxQueryLength,
            int maxSearchResults,
            int defaultChunkSize,
            int defaultChunkOverlap) {

        /** Checks the values and fails naming the property. */
        public void validate() {
            range("max-document-bytes", maxDocumentBytes, 1, 100 * 1024 * 1024);
            range("max-chunks-per-document", maxChunksPerDocument, 1, 100_000);
            range("max-query-length", maxQueryLength, 1, 100_000);
            range("max-search-results", maxSearchResults, 1, 1000);
            range("default-chunk-size", defaultChunkSize, MIN_CHUNK_SIZE, MAX_CHUNK_SIZE);
            range("default-chunk-overlap", defaultChunkOverlap, 0, MAX_CHUNK_SIZE);
            if (defaultChunkOverlap >= defaultChunkSize) {
                throw new VectorStoreException("default-chunk-overlap (" + defaultChunkOverlap
                        + ") must be smaller than default-chunk-size (" + defaultChunkSize + ")");
            }
        }

        private static void range(String property, int value, int min, int max) {
            if (value < min || value > max) {
                throw new VectorStoreException(property + " must be between " + min + " and " + max + ", was " + value);
            }
        }
    }

    /** What to ingest, as the operation passes it on. Texts and files are checked by the service. */
    public record IngestRequest(
            String store,
            String documentId,
            Object text,
            Object file,
            String charset,
            Integer chunkSize,
            Integer chunkOverlap,
            Object metadata,
            Boolean replace) {}

    /** What to search for, as the operation passes it on. */
    public record SearchRequest(String store, String query, Integer maxResults, Double minScore, Object filter) {}

    private final Map<String, StoreHandle> stores;
    private final String defaultStore;
    private final Limits limits;

    /**
     * Validates the configuration (no network call) and builds the embedding models.
     *
     * @throws VectorStoreException on invalid configuration
     */
    public VectorStoreService(
            Map<String, EmbeddingModelConfig> embeddingModels,
            Map<String, StoreConfig> storeConfigs,
            String defaultStore,
            Limits limits) {
        limits.validate();
        this.limits = limits;
        this.defaultStore = defaultStore;
        Map<String, EmbeddingModel> models = new LinkedHashMap<>();
        embeddingModels.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new VectorStoreException("An embedding model needs a name");
            }
            if (config == null) {
                throw new VectorStoreException("Embedding model '" + name + "' has no configuration");
            }
            // snapshot first: a later change of the caller's bean must not bypass validation
            EmbeddingModelConfig snapshot = new EmbeddingModelConfig(config);
            snapshot.validate(name);
            models.put(name, EmbeddingModels.create(name, snapshot));
        });
        Map<String, StoreHandle> handles = new LinkedHashMap<>();
        storeConfigs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new VectorStoreException("A store needs a name");
            }
            if (config == null) {
                throw new VectorStoreException("Store '" + name + "' has no configuration");
            }
            StoreConfig snapshot = new StoreConfig(config);
            snapshot.validate(name);
            EmbeddingModel model = models.get(snapshot.getEmbeddingModel());
            if (model == null) {
                throw new VectorStoreException("Store '" + name + "': embedding-model '" + snapshot.getEmbeddingModel()
                        + "' is not configured; configured: " + models.keySet());
            }
            handles.put(name, new StoreHandle(name, snapshot, snapshot.getEmbeddingModel(), model));
        });
        if (handles.isEmpty()) {
            throw new VectorStoreException("No vector store is configured; configure at least one store");
        }
        this.stores = Map.copyOf(handles);
    }

    /** The names of the configured stores. */
    public java.util.Set<String> storeNames() {
        return stores.keySet();
    }

    public Limits limits() {
        return limits;
    }

    /**
     * Splits the document into chunks, embeds them and writes them with their metadata. A chunk's id is
     * derived from the store's table (or name), the {@code documentId} and the chunk index, so ingesting the
     * same document again overwrites its chunks instead of adding copies: a retried job, or the same job on
     * several engines that share a table, leaves exactly one set of chunks. Unless {@code replace} is
     * {@code false}, chunks of an earlier, longer version of the document (index at or beyond the new chunk
     * count) are removed after the write, so there is no moment without the document. With {@code replace}
     * {@code false} those are kept.
     */
    public IngestResult ingest(IngestRequest request) {
        StoreHandle handle = handle(request.store());
        String documentId = documentId(request.documentId());
        String where = "Ingest into store '" + handle.name() + "': ";
        String text = Content.read(request.text(), request.file(), request.charset(), limits.maxDocumentBytes());
        int size = request.chunkSize() == null ? limits.defaultChunkSize() : request.chunkSize();
        int overlap = request.chunkOverlap() == null ? limits.defaultChunkOverlap() : request.chunkOverlap();
        if (size < MIN_CHUNK_SIZE || size > MAX_CHUNK_SIZE) {
            throw new VectorStoreException(
                    where + "chunkSize must be between " + MIN_CHUNK_SIZE + " and " + MAX_CHUNK_SIZE + ", was " + size);
        }
        if (overlap < 0 || overlap >= size) {
            throw new VectorStoreException(where + "chunkOverlap must be at least 0 and smaller than chunkSize (" + size
                    + "), was " + overlap);
        }
        Map<String, Object> userMetadata = Meta.metadata(request.metadata());
        // reject before splitting: the splitter allocates every chunk, so the limit must hold before it runs
        long estimate = (text.length() + (size - overlap) - 1L) / (size - overlap);
        if (estimate > limits.maxChunksPerDocument()) {
            throw new VectorStoreException(
                    where + "the document of " + text.length() + " characters would be split into"
                            + " about " + estimate + " chunks of " + size + " characters (overlap " + overlap
                            + "), more than the limit of " + limits.maxChunksPerDocument()
                            + " (max-chunks-per-document); use a larger chunkSize or split the document");
        }

        List<TextSegment> split = DocumentSplitters.recursive(size, overlap).split(Document.from(text));
        if (split.isEmpty()) {
            throw new VectorStoreException(where + "the document produced no chunks");
        }
        if (split.size() > limits.maxChunksPerDocument()) {
            throw new VectorStoreException(where + "the document would be split into " + split.size()
                    + " chunks, more than the limit of " + limits.maxChunksPerDocument()
                    + " (max-chunks-per-document); use a larger chunkSize or split the document");
        }
        List<TextSegment> segments = new ArrayList<>(split.size());
        List<String> ids = new ArrayList<>(split.size());
        for (int i = 0; i < split.size(); i++) {
            Metadata metadata = Metadata.from(userMetadata);
            metadata.put(Meta.DOCUMENT_ID, documentId);
            metadata.put(Meta.CHUNK_INDEX, i);
            metadata.put(Meta.CHUNK_COUNT, split.size());
            segments.add(TextSegment.from(split.get(i).text(), metadata));
            ids.add(handle.chunkId(documentId, i));
        }

        List<Embedding> embeddings = embedAll(handle, segments, where);
        checkDimensions(handle, embeddings, where);

        boolean replace = request.replace() == null || request.replace();
        ReentrantLock lock = handle.writeLock();
        lock.lock();
        try {
            handle.upsert(ids, embeddings, segments);
            if (replace) {
                handle.store().removeAll(Meta.chunksFrom(documentId, segments.size()));
            }
        } catch (VectorStoreException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new VectorStoreException(
                    where + "writing " + segments.size() + " chunks failed: "
                            + e.getClass().getSimpleName(),
                    e);
        } finally {
            lock.unlock();
        }
        LOG.debug(
                "Ingested {} chunks into store '{}' with model '{}'",
                segments.size(),
                handle.name(),
                handle.modelName());
        return new IngestResult(documentId, segments.size(), handle.modelName());
    }

    /** Embeds the query and returns the closest chunks that pass the filter and the minimum score. */
    public SearchResult search(SearchRequest request) {
        StoreHandle handle = handle(request.store());
        String where = "Search in store '" + handle.name() + "': ";
        String query = request.query();
        if (query == null || query.isBlank()) {
            throw new VectorStoreException(where + "the input 'query' is required");
        }
        if (query.length() > limits.maxQueryLength()) {
            throw new VectorStoreException(where + "the input 'query' has " + query.length()
                    + " characters, more than the limit of " + limits.maxQueryLength() + " (max-query-length)");
        }
        int maxResults = request.maxResults() == null ? DEFAULT_MAX_RESULTS : request.maxResults();
        if (maxResults < 1 || maxResults > limits.maxSearchResults()) {
            throw new VectorStoreException(where + "maxResults must be between 1 and " + limits.maxSearchResults()
                    + " (max-search-results), was " + maxResults);
        }
        double minScore = request.minScore() == null ? 0.0 : request.minScore();
        if (Double.isNaN(minScore) || minScore < 0.0 || minScore > 1.0) {
            throw new VectorStoreException(where + "minScore must be a number between 0 and 1, was " + minScore);
        }
        Filter filter = Meta.filter(request.filter());

        Embedding queryEmbedding;
        try {
            queryEmbedding = handle.model().embed(query).content();
        } catch (RuntimeException e) {
            throw new VectorStoreException(
                    where + "embedding the query with model '" + handle.modelName() + "' failed: "
                            + e.getClass().getSimpleName(),
                    e);
        }
        checkDimensions(handle, List.of(queryEmbedding), where);

        EmbeddingSearchResult<TextSegment> found;
        try {
            found = handle.store()
                    .search(EmbeddingSearchRequest.builder()
                            .queryEmbedding(queryEmbedding)
                            .maxResults(maxResults)
                            .minScore(minScore)
                            .filter(filter)
                            .build());
        } catch (VectorStoreException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new VectorStoreException(
                    where + "the store query failed: " + e.getClass().getSimpleName(), e);
        }
        List<SearchMatch> matches = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> match : found.matches()) {
            matches.add(toMatch(match));
        }
        return new SearchResult(matches, handle.modelName());
    }

    /** Removes every chunk of the document. Succeeds if there is none. */
    public DeleteResult delete(String store, String documentIdInput) {
        StoreHandle handle = handle(store);
        String documentId = documentId(documentIdInput);
        ReentrantLock lock = handle.writeLock();
        lock.lock();
        try {
            handle.store().removeAll(Meta.documentId(documentId));
        } catch (VectorStoreException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new VectorStoreException(
                    "Delete from store '" + handle.name() + "' failed: "
                            + e.getClass().getSimpleName(),
                    e);
        } finally {
            lock.unlock();
        }
        return new DeleteResult(documentId);
    }

    private StoreHandle handle(String name) {
        boolean named = name != null && !name.isBlank();
        StoreHandle handle = stores.get(named ? name : defaultStore);
        if (handle == null) {
            // the input is process data: the message lists the configured names instead of echoing it
            throw new VectorStoreException((named
                            ? "Unknown store"
                            : "The call names no store and the default store '" + defaultStore + "' is not configured")
                    + "; configured stores: " + new java.util.TreeSet<>(stores.keySet()));
        }
        return handle;
    }

    private static String documentId(String id) {
        if (id == null || id.isBlank()) {
            throw new VectorStoreException("The input 'documentId' is required");
        }
        if (id.length() > MAX_DOCUMENT_ID) {
            throw new VectorStoreException("The input 'documentId' has " + id.length()
                    + " characters, more than the limit of " + MAX_DOCUMENT_ID);
        }
        return id;
    }

    private static List<Embedding> embedAll(StoreHandle handle, List<TextSegment> segments, String where) {
        List<Embedding> embeddings;
        try {
            embeddings = handle.model().embedAll(segments).content();
        } catch (RuntimeException e) {
            throw new VectorStoreException(
                    where + "embedding " + segments.size() + " chunks with model '" + handle.modelName() + "' failed: "
                            + e.getClass().getSimpleName(),
                    e);
        }
        if (embeddings == null || embeddings.size() != segments.size()) {
            throw new VectorStoreException(where + "model '" + handle.modelName() + "' returned "
                    + (embeddings == null ? "no" : String.valueOf(embeddings.size())) + " vectors for "
                    + segments.size() + " chunks");
        }
        return embeddings;
    }

    private static void checkDimensions(StoreHandle handle, List<Embedding> embeddings, String where) {
        Integer expected = handle.dimension();
        for (Embedding embedding : embeddings) {
            if (expected != null && embedding.dimension() != expected) {
                throw new VectorStoreException(where + "model '" + handle.modelName() + "' returns vectors of "
                        + embedding.dimension() + " dimensions, but the store is configured for " + expected
                        + " (set dimension to the model's vector size)");
            }
        }
    }

    private static SearchMatch toMatch(EmbeddingMatch<TextSegment> match) {
        TextSegment segment = match.embedded();
        if (segment == null) {
            throw new VectorStoreException("The store returned a match without text (id " + match.embeddingId()
                    + "): it was not written by this connector");
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        // pgvector returns every metadata value as a string; the in-memory store keeps the types. Both are
        // reported as strings so a process behaves the same with either store.
        segment.metadata().toMap().forEach((key, value) -> metadata.put(key, String.valueOf(value)));
        String documentId = metadata.remove(Meta.DOCUMENT_ID);
        String chunkIndex = metadata.remove(Meta.CHUNK_INDEX);
        String chunkCount = metadata.remove(Meta.CHUNK_COUNT);
        if (documentId == null || chunkIndex == null || chunkCount == null) {
            throw new VectorStoreException("The store returned a match without document metadata (id "
                    + match.embeddingId() + "): it was not written by this connector");
        }
        int index;
        try {
            index = Integer.parseInt(chunkIndex);
        } catch (NumberFormatException e) {
            throw new VectorStoreException(
                    "The store returned a match with an invalid chunk index (id " + match.embeddingId()
                            + "): it was not written by this connector",
                    e);
        }
        return new SearchMatch(match.embeddingId(), segment.text(), match.score(), documentId, index, metadata);
    }
}
