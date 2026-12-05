/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.internal;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import dev.langchain4j.store.embedding.pgvector.DefaultMetadataStorageConfig;
import dev.langchain4j.store.embedding.pgvector.MetadataStorageMode;
import dev.langchain4j.store.embedding.pgvector.PgVectorEmbeddingStore;
import io.github.kthoms.operaton.connector.vectorstore.StoreConfig;
import io.github.kthoms.operaton.connector.vectorstore.VectorStoreException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * One configured store with its embedding model. The LangChain4j store is built on first use (a
 * pgvector store connects and creates its table when it is built), so an unreachable database does not
 * keep the engine from starting; a failed build is not remembered, the next call tries again.
 *
 * <p>Thread-safe. Writes that must not interleave (replacing a document) hold {@link #writeLock()}.
 */
public final class StoreHandle {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(StoreHandle.class);

    private final String name;
    private final StoreConfig config;
    private final String modelName;
    private final EmbeddingModel model;
    private final ReentrantLock writeLock = new ReentrantLock();
    private volatile EmbeddingStore<TextSegment> store;

    public StoreHandle(String name, StoreConfig config, String modelName, EmbeddingModel model) {
        this.name = name;
        this.config = config;
        this.modelName = modelName;
        this.model = model;
    }

    public String name() {
        return name;
    }

    /** Name of the embedding model configured for this store. */
    public String modelName() {
        return modelName;
    }

    public EmbeddingModel model() {
        return model;
    }

    /** The vector size the store requires, or {@code null} if it takes any. */
    public Integer dimension() {
        return config.typeOf() == StoreConfig.Type.PGVECTOR ? config.getDimension() : null;
    }

    public ReentrantLock writeLock() {
        return writeLock;
    }

    /**
     * The id of a chunk: a name-based UUID of the place the chunks live (the table of a pgvector store, so
     * engines that share a table agree on ids whatever they call the store; the store name for an in-memory
     * store), the document id and the chunk index. The same chunk always gets the same id, so writing it again
     * overwrites it instead of adding a copy.
     */
    public String chunkId(String documentId, int chunkIndex) {
        String place = config.typeOf() == StoreConfig.Type.PGVECTOR
                ? "pgvector/" + config.getDatabase() + "/" + config.getTable()
                : "in-memory/" + name;
        return UUID.nameUUIDFromBytes((place + '\0' + documentId + '\0' + chunkIndex).getBytes(StandardCharsets.UTF_8))
                .toString();
    }

    /**
     * Writes the chunks under their ids, replacing chunks that already have them. pgvector does this in one
     * statement ({@code ON CONFLICT DO UPDATE}); the in-memory store only appends, so it drops the ids first
     * (the caller holds {@link #writeLock()}).
     */
    public void upsert(List<String> ids, List<Embedding> embeddings, List<TextSegment> segments) {
        EmbeddingStore<TextSegment> target = store();
        if (config.typeOf() == StoreConfig.Type.IN_MEMORY) {
            target.removeAll(ids);
        }
        target.addAll(ids, embeddings, segments);
    }

    /** The LangChain4j store, built on first use. */
    public EmbeddingStore<TextSegment> store() {
        EmbeddingStore<TextSegment> current = store;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (store == null) {
                store = build();
            }
            return store;
        }
    }

    private EmbeddingStore<TextSegment> build() {
        return switch (config.typeOf()) {
            case IN_MEMORY -> new InMemoryEmbeddingStore<>();
            case PGVECTOR -> {
                try {
                    yield buildPgVector();
                } catch (RuntimeException e) {
                    throw new VectorStoreException(
                            "Store '" + name + "': cannot open the pgvector table (host " + config.getHost()
                                    + ", database " + config.getDatabase() + "): "
                                    + e.getClass().getSimpleName(),
                            e);
                }
            }
        };
    }

    /**
     * Builds the pgvector store, which runs {@code CREATE EXTENSION/TABLE IF NOT EXISTS}. PostgreSQL does not
     * serialize two sessions that run these at once: the loser fails with a unique violation although the
     * object now exists. So one retry follows a failure; a second failure is a real one and is reported.
     */
    private EmbeddingStore<TextSegment> buildPgVector() {
        try {
            return newPgVector();
        } catch (RuntimeException first) {
            if (!lostCreateRace(first)) {
                throw first;
            }
            LOG.debug("Store '{}': lost a race creating the pgvector table or extension, retrying once", name);
            try {
                return newPgVector();
            } catch (RuntimeException second) {
                second.addSuppressed(first);
                throw second;
            }
        }
    }

    /** Whether the failure is PostgreSQL's unique violation or duplicate object from a concurrent create. */
    private static boolean lostCreateRace(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof java.sql.SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (state.equals("23505") || state.equals("42P07") || state.equals("42710")) {
                    return true;
                }
            }
        }
        return false;
    }

    private EmbeddingStore<TextSegment> newPgVector() {
        return PgVectorEmbeddingStore.datasourceBuilder()
                .datasource(dataSource())
                .table(config.getTable())
                .dimension(config.getDimension())
                .createTable(config.getCreateTable())
                .useIndex(config.getUseIndex())
                .indexListSize(config.getIndexListSize())
                .metadataStorageConfig(DefaultMetadataStorageConfig.builder()
                        .storageMode(MetadataStorageMode.COMBINED_JSONB)
                        .columnDefinitions(java.util.List.of("metadata JSONB NULL"))
                        .build())
                .build();
    }

    private PGSimpleDataSource dataSource() {
        PGSimpleDataSource source = new PGSimpleDataSource();
        int seconds = (int) Math.max(1, Math.min(3600, (config.getTimeout().toMillis() + 999) / 1000));
        source.setServerNames(new String[] {config.getHost()});
        source.setPortNumbers(new int[] {config.getPort()});
        source.setDatabaseName(config.getDatabase());
        source.setUser(config.getUser());
        source.setPassword(config.getPassword());
        source.setApplicationName("operaton-vector-store");
        source.setConnectTimeout(seconds);
        source.setSocketTimeout(seconds);
        try {
            if (config.getSslMode() != null) {
                source.setSslMode(config.getSslMode());
            }
            if (notBlank(config.getSslRootCert())) {
                source.setSslRootCert(config.getSslRootCert());
            }
            if (notBlank(config.getSslCert())) {
                source.setSslCert(config.getSslCert());
                source.setSslKey(config.getSslKey());
            }
            if (notBlank(config.getSslKeyPassword())) {
                source.setSslPassword(config.getSslKeyPassword());
            }
        } catch (RuntimeException e) {
            throw new VectorStoreException("Store '" + name + "': invalid ssl setting", e);
        }
        return source;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
