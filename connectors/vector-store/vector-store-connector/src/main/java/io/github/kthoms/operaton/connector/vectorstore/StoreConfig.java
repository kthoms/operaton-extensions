/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.time.Duration;
import java.util.Locale;
import java.util.Set;

/**
 * One named vector store and the embedding model that fills and queries it. A JavaBean, so it can be
 * configured from XML or Spring Boot properties
 * ({@code operaton.extensions.connector.vector-store.stores.<name>.*}).
 *
 * <p>Types: {@code in-memory} (lost when the engine stops; for development and tests) and
 * {@code pgvector} (PostgreSQL with the pgvector extension). The database password is only taken from
 * configuration and never logged ({@link #toString()} masks it).
 */
public class StoreConfig {

    /** The store types. */
    public enum Type {
        IN_MEMORY("in-memory"),
        PGVECTOR("pgvector");

        private final String id;

        Type(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        /** The type with this id (case-insensitive). */
        public static Type fromId(String id) {
            if (id != null) {
                for (Type type : values()) {
                    if (type.id.equals(id.trim().toLowerCase(Locale.ROOT))) {
                        return type;
                    }
                }
            }
            throw new VectorStoreException("type must be 'in-memory' or 'pgvector', was '" + id + "'");
        }
    }

    /** The values of PostgreSQL's {@code sslmode}. */
    static final Set<String> SSL_MODES = Set.of("disable", "allow", "prefer", "require", "verify-ca", "verify-full");

    /** Default table of the pgvector store. */
    public static final String DEFAULT_TABLE = "vector_store_embeddings";

    /** Default connect and socket timeout of the pgvector connection. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    /** Default number of lists of the pgvector IVFFlat index. */
    public static final int DEFAULT_INDEX_LIST_SIZE = 100;

    private String type = Type.IN_MEMORY.id();
    private String embeddingModel = "default";
    private String host;
    private Integer port = 5432;
    private String database;
    private String user;
    private String password;
    private String table = DEFAULT_TABLE;
    private Integer dimension;
    private Boolean createTable = Boolean.TRUE;
    private Boolean useIndex = Boolean.FALSE;
    private Integer indexListSize = DEFAULT_INDEX_LIST_SIZE;
    private Duration timeout = DEFAULT_TIMEOUT;
    private String sslMode;
    private String sslRootCert;
    private String sslCert;
    private String sslKey;
    private String sslKeyPassword;

    public StoreConfig() {}

    /** Copy constructor. */
    public StoreConfig(StoreConfig other) {
        this.type = other.type;
        this.embeddingModel = other.embeddingModel;
        this.host = other.host;
        this.port = other.port;
        this.database = other.database;
        this.user = other.user;
        this.password = other.password;
        this.table = other.table;
        this.dimension = other.dimension;
        this.createTable = other.createTable;
        this.useIndex = other.useIndex;
        this.indexListSize = other.indexListSize;
        this.timeout = other.timeout;
        this.sslMode = other.sslMode;
        this.sslRootCert = other.sslRootCert;
        this.sslCert = other.sslCert;
        this.sslKey = other.sslKey;
        this.sslKeyPassword = other.sslKeyPassword;
    }

    /**
     * Checks the values and fails with a message naming the store and the property. Makes no network call.
     *
     * @param name the name the store is configured under
     */
    public void validate(String name) {
        String prefix = "Store '" + name + "': ";
        Type parsed;
        try {
            parsed = Type.fromId(type);
        } catch (VectorStoreException e) {
            throw new VectorStoreException(prefix + e.getMessage(), e);
        }
        if (embeddingModel == null || embeddingModel.isBlank()) {
            throw new VectorStoreException(prefix + "embedding-model is required (the name of an embedding model)");
        }
        if (parsed == Type.IN_MEMORY) {
            return;
        }
        require(prefix, "host", host);
        require(prefix, "database", database);
        require(prefix, "user", user);
        if (port == null || port < 1 || port > 65535) {
            throw new VectorStoreException(prefix + "port must be between 1 and 65535, was " + port);
        }
        if (table == null || !table.matches("[A-Za-z_][A-Za-z0-9_]{0,62}")) {
            throw new VectorStoreException(prefix
                    + "table must be a plain SQL identifier (letters, digits, underscore; at most 63 characters)");
        }
        if (dimension == null || dimension < 1 || dimension > 16000) {
            throw new VectorStoreException(
                    prefix + "dimension is required for pgvector and must be between 1 and 16000, was " + dimension);
        }
        if (createTable == null || useIndex == null) {
            throw new VectorStoreException(prefix + "create-table and use-index must be true or false");
        }
        if (indexListSize == null || indexListSize < 1) {
            throw new VectorStoreException(prefix + "index-list-size must be at least 1, was " + indexListSize);
        }
        if (useIndex && dimension > 2000) {
            throw new VectorStoreException(
                    prefix + "use-index needs a dimension of at most 2000 (the limit of the IVFFlat index)");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.toSeconds() > 3600) {
            throw new VectorStoreException(prefix + "timeout must be between 1 second and 1 hour, was " + timeout);
        }
        if (sslMode != null && !SSL_MODES.contains(sslMode)) {
            throw new VectorStoreException(prefix + "ssl-mode must be one of " + new java.util.TreeSet<>(SSL_MODES));
        }
        if (notBlank(sslKey) != notBlank(sslCert)) {
            throw new VectorStoreException(prefix + "ssl-cert and ssl-key must be set together (client certificate)");
        }
    }

    private static void require(String prefix, String property, String value) {
        if (value == null || value.isBlank()) {
            throw new VectorStoreException(prefix + property + " is required for pgvector");
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** The type, parsed. */
    public Type typeOf() {
        return Type.fromId(type);
    }

    public String getType() {
        return type;
    }

    /** {@code in-memory} (default) or {@code pgvector}. */
    public void setType(String type) {
        this.type = type;
    }

    public String getEmbeddingModel() {
        return embeddingModel;
    }

    /** Name of the embedding model that fills and queries this store. Default {@code default}. */
    public void setEmbeddingModel(String embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    public String getHost() {
        return host;
    }

    /** pgvector: database host. Required. */
    public void setHost(String host) {
        this.host = host;
    }

    public Integer getPort() {
        return port;
    }

    /** pgvector: database port. Default 5432. */
    public void setPort(Integer port) {
        this.port = port;
    }

    public String getDatabase() {
        return database;
    }

    /** pgvector: database name. Required. */
    public void setDatabase(String database) {
        this.database = database;
    }

    public String getUser() {
        return user;
    }

    /** pgvector: database user. Required. */
    public void setUser(String user) {
        this.user = user;
    }

    public String getPassword() {
        return password;
    }

    /** pgvector: database password. Never logged. */
    public void setPassword(String password) {
        this.password = password;
    }

    public String getTable() {
        return table;
    }

    /** pgvector: table that holds the chunks, a plain SQL identifier. Default {@value #DEFAULT_TABLE}. */
    public void setTable(String table) {
        this.table = table;
    }

    public Integer getDimension() {
        return dimension;
    }

    /** pgvector: size of the vectors; must equal the embedding model's. Required. */
    public void setDimension(Integer dimension) {
        this.dimension = dimension;
    }

    public Boolean getCreateTable() {
        return createTable;
    }

    /** pgvector: create the extension and the table on first use if missing. Default true. */
    public void setCreateTable(Boolean createTable) {
        this.createTable = createTable;
    }

    public Boolean getUseIndex() {
        return useIndex;
    }

    /** pgvector: create an IVFFlat index (dimension at most 2000). Default false (exact search). */
    public void setUseIndex(Boolean useIndex) {
        this.useIndex = useIndex;
    }

    public Integer getIndexListSize() {
        return indexListSize;
    }

    /** pgvector: lists of the IVFFlat index. Default {@value #DEFAULT_INDEX_LIST_SIZE}. */
    public void setIndexListSize(Integer indexListSize) {
        this.indexListSize = indexListSize;
    }

    public Duration getTimeout() {
        return timeout;
    }

    /** pgvector: connect and socket timeout in whole seconds. Default 30 seconds. */
    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }

    /** {@link #setTimeout(Duration)} in seconds, for XML configuration. */
    public void setTimeoutSeconds(long seconds) {
        this.timeout = Duration.ofSeconds(seconds);
    }

    public String getSslMode() {
        return sslMode;
    }

    /** pgvector: PostgreSQL {@code sslmode} (disable, allow, prefer, require, verify-ca, verify-full); the driver's default when unset. */
    public void setSslMode(String sslMode) {
        this.sslMode = sslMode;
    }

    public String getSslRootCert() {
        return sslRootCert;
    }

    /** pgvector: path of a PEM file with the CA certificate(s) that sign the server certificate. */
    public void setSslRootCert(String sslRootCert) {
        this.sslRootCert = sslRootCert;
    }

    public String getSslCert() {
        return sslCert;
    }

    /** pgvector: path of the client certificate (PEM) for mutual TLS; needs {@code ssl-key}. */
    public void setSslCert(String sslCert) {
        this.sslCert = sslCert;
    }

    public String getSslKey() {
        return sslKey;
    }

    /** pgvector: path of the client key, PKCS-8 (DER or PEM) as the PostgreSQL JDBC driver reads it. */
    public void setSslKey(String sslKey) {
        this.sslKey = sslKey;
    }

    public String getSslKeyPassword() {
        return sslKeyPassword;
    }

    /** pgvector: password of the client key, if encrypted. Never logged. */
    public void setSslKeyPassword(String sslKeyPassword) {
        this.sslKeyPassword = sslKeyPassword;
    }

    @Override
    public String toString() {
        return "StoreConfig[type=" + type + ", embeddingModel=" + embeddingModel + ", host=" + host + ", port=" + port
                + ", database=" + database + ", user=" + user + ", password="
                + (password == null || password.isEmpty() ? "<none>" : "****") + ", table=" + table + ", dimension="
                + dimension + ", createTable=" + createTable + ", useIndex=" + useIndex + ", indexListSize="
                + indexListSize + ", timeout=" + timeout + ", sslMode=" + sslMode + ", sslRootCert=" + sslRootCert
                + ", sslCert=" + sslCert
                + ", sslKey=" + sslKey + ", sslKeyPassword="
                + (sslKeyPassword == null || sslKeyPassword.isEmpty() ? "<none>" : "****") + "]";
    }
}
