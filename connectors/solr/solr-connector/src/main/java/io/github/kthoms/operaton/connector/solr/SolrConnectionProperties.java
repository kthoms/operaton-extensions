/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Settings of one named Solr connection. Plain bean, so that it binds from Spring Boot properties and from Java code
 * alike; validated when the {@link SolrClientRegistry} is built. Authentication is HTTP basic ({@code username} and
 * {@code password}); without them requests are sent unauthenticated. Credentials are never logged and are left out of
 * {@link #toString()}.
 */
public class SolrConnectionProperties {

    /** Default of {@link #setMaxResponseBytes(long)}: 16 MiB. */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 16L * 1024 * 1024;

    /** Largest allowed {@link #setMaxResponseBytes(long)}: 512 MiB. */
    public static final long MAX_RESPONSE_BYTES_LIMIT = 512L * 1024 * 1024;

    private String baseUrl;
    private String collection;
    private Set<String> allowedCollections = new LinkedHashSet<>();
    private String username;
    private String password;
    private String idField = "id";
    private CommitPolicy commit = CommitPolicy.WITHIN;
    private Duration commitWithin = Duration.ofSeconds(1);
    private int defaultRows = 10;
    private int maxRows = 1000;
    private int maxBatchSize = 1000;
    private long maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private boolean allowInsecureHttp;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private String keyStore;
    private String keyStorePassword;
    private String keyStoreType = "PKCS12";

    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * The Solr base URL including the context path, without a collection: {@code https://solr.example.org:8983/solr}.
     * Required. No credentials in the URL.
     */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getCollection() {
        return collection;
    }

    /** The collection (or core) used when a call gives none. */
    public void setCollection(String collection) {
        this.collection = collection;
    }

    public Set<String> getAllowedCollections() {
        return allowedCollections;
    }

    /**
     * The collections a call may name; empty (the default) allows any collection of the server. A process chooses the
     * collection of a call by name, possibly from process data: list the collections here to limit what the
     * connection's credentials can reach through the process. The connection's own {@code collection} must be one of
     * them.
     */
    public void setAllowedCollections(Set<String> allowedCollections) {
        if (allowedCollections == null) {
            // a null would silently mean "any collection"; an empty set says it explicitly
            throw new SolrConnectorException(
                    "allowed-collections must not be null; leave it out, or give an empty list to allow every collection");
        }
        this.allowedCollections = allowedCollections;
    }

    public String getUsername() {
        return username;
    }

    /** User of HTTP basic authentication; requires {@code password}. */
    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getIdField() {
        return idField;
    }

    /** The unique key field of the collections ({@code uniqueKey} in the schema); used by atomic updates. */
    public void setIdField(String idField) {
        this.idField = idField;
    }

    public CommitPolicy getCommit() {
        return commit;
    }

    /** When writes become visible to search, unless a call says otherwise; see {@link CommitPolicy}. */
    public void setCommit(CommitPolicy commit) {
        this.commit = commit;
    }

    public Duration getCommitWithin() {
        return commitWithin;
    }

    /** The time within which Solr commits a write under {@link CommitPolicy#WITHIN}; 1 ms to 1 day. */
    public void setCommitWithin(Duration commitWithin) {
        this.commitWithin = commitWithin;
    }

    public int getDefaultRows() {
        return defaultRows;
    }

    /** How many documents {@code solr-query} returns when it is not told. */
    public void setDefaultRows(int defaultRows) {
        this.defaultRows = defaultRows;
    }

    public int getMaxRows() {
        return maxRows;
    }

    /** The most documents one query may ask for; asking for more fails instead of loading them into the engine. */
    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public int getMaxBatchSize() {
        return maxBatchSize;
    }

    /** The most documents one {@code solr-add}, or ids one {@code solr-delete}, may send. */
    public void setMaxBatchSize(int maxBatchSize) {
        this.maxBatchSize = maxBatchSize;
    }

    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    /** The largest answer read from Solr, in bytes; a larger answer fails the call. */
    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    /** The deadline of one call, from sending the request to the last byte of the answer. */
    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    /**
     * Allows an {@code http://} base URL for a host that is not a loopback address (SEC-3). Off by default: with it
     * off, credentials and documents never travel in clear text to another host. Setting it logs a warning at startup.
     */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public String getTrustStore() {
        return trustStore;
    }

    /** Path of a trust store with the CA certificate of Solr; the JVM's default trust is used when unset. */
    public void setTrustStore(String trustStore) {
        this.trustStore = trustStore;
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = trustStorePassword;
    }

    public String getTrustStoreType() {
        return trustStoreType;
    }

    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = trustStoreType;
    }

    public String getKeyStore() {
        return keyStore;
    }

    /** Path of a key store with the client certificate, for mutual TLS. */
    public void setKeyStore(String keyStore) {
        this.keyStore = keyStore;
    }

    public String getKeyStorePassword() {
        return keyStorePassword;
    }

    public void setKeyStorePassword(String keyStorePassword) {
        this.keyStorePassword = keyStorePassword;
    }

    public String getKeyStoreType() {
        return keyStoreType;
    }

    public void setKeyStoreType(String keyStoreType) {
        this.keyStoreType = keyStoreType;
    }

    /**
     * An independent copy of every setting, taken by {@link SolrClientRegistry} before it validates a connection: a
     * later setter on the caller's object, or a refresh of bound Spring properties, cannot change the endpoint,
     * credentials or TLS settings of a connection after it was validated.
     */
    SolrConnectionProperties copy() {
        SolrConnectionProperties copy = new SolrConnectionProperties();
        copy.baseUrl = baseUrl;
        copy.collection = collection;
        copy.allowedCollections = new LinkedHashSet<>(allowedCollections);
        copy.username = username;
        copy.password = password;
        copy.idField = idField;
        copy.commit = commit;
        copy.commitWithin = commitWithin;
        copy.defaultRows = defaultRows;
        copy.maxRows = maxRows;
        copy.maxBatchSize = maxBatchSize;
        copy.maxResponseBytes = maxResponseBytes;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.trustStore = trustStore;
        copy.trustStorePassword = trustStorePassword;
        copy.trustStoreType = trustStoreType;
        copy.keyStore = keyStore;
        copy.keyStorePassword = keyStorePassword;
        copy.keyStoreType = keyStoreType;
        return copy;
    }

    /** The settings without credentials and store passwords. */
    @Override
    public String toString() {
        return "SolrConnectionProperties[baseUrl=" + safeUrl(baseUrl) + ", collection=" + collection + ", username="
                + (username == null ? "none" : "(set)") + ", password=" + (password == null ? "none" : "(hidden)")
                + ", commit=" + commit + ", trustStore=" + trustStore + ", keyStore=" + keyStore + "]";
    }

    /**
     * The URL without user info, query and fragment (they can hold credentials); the scheme, host, port and path stay.
     * Text that is not a URL is hidden as a whole.
     */
    static String safeUrl(String url) {
        if (url == null) {
            return null;
        }
        try {
            URI uri = new URI(url.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return "(hidden)";
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort())
                    + (uri.getRawPath() == null ? "" : uri.getRawPath());
        } catch (URISyntaxException e) {
            return "(hidden)";
        }
    }
}
