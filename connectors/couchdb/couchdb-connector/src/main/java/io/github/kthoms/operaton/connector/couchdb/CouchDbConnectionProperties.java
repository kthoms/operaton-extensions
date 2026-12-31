/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import io.github.kthoms.operaton.connector.couchdb.internal.LongText;
import java.time.Duration;

/**
 * Settings of one named CouchDB connection. Plain bean, so that it binds from Spring Boot properties and from Java
 * code alike; validated when the {@link CouchDbClientRegistry} is built. Authentication: basic ({@code username} and
 * {@code password}); without them requests are sent unauthenticated. {@link #toString()} never shows the password.
 */
public class CouchDbConnectionProperties {

    /** Default of {@code max-response-bytes}: 16 MiB. */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 16L * 1024 * 1024;

    /** Largest valid {@code max-response-bytes}: Integer.MAX_VALUE - 9, as the read asks for one byte more than the cap. */
    public static final long MAX_RESPONSE_BYTES_LIMIT = 2_147_483_638L;

    /** Largest valid {@code max-limit}. */
    public static final int MAX_LIMIT_BOUND = 100_000;

    /** Default {@code string-variable-limit}: the width of the engine's text column on Oracle (2000). */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** Largest {@code string-variable-limit}: the width of the text column on the other supported databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = LongText.MAX_STRING_VARIABLE_LIMIT;

    private String url;
    private String username;
    private String password;
    private String defaultDatabase;
    private int defaultLimit = 25;
    private int maxLimit = 10_000;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private long maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean insecureSkipVerify;
    private boolean allowInsecureHttp;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private String keyStore;
    private String keyStorePassword;
    private String keyStoreType = "PKCS12";

    public String getUrl() {
        return url;
    }

    /** The base URL of the CouchDB server or cluster, e.g. {@code https://couch.example.org:6984}. */
    public void setUrl(String url) {
        this.url = url;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getDefaultDatabase() {
        return defaultDatabase;
    }

    /** The database used when a call gives none. */
    public void setDefaultDatabase(String defaultDatabase) {
        this.defaultDatabase = defaultDatabase;
    }

    public int getDefaultLimit() {
        return defaultLimit;
    }

    /** How many documents or rows {@code couchdb-find} and {@code couchdb-view} return when they are not told. */
    public void setDefaultLimit(int defaultLimit) {
        this.defaultLimit = defaultLimit;
    }

    public int getMaxLimit() {
        return maxLimit;
    }

    /** The largest {@code limit} one call may ask for; asking for more fails instead of loading it into the engine. */
    public void setMaxLimit(int maxLimit) {
        this.maxLimit = maxLimit;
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

    /** The deadline of one request, including reading the whole answer. */
    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    /** The largest answer of one request in bytes (1 to 2147483638, default 16 MiB); a larger answer fails the call. */
    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The longest text output a call may hand the engine as a string variable (1 to 4000, default 2000, the width of
     * the engine's text column on Oracle). A longer {@code id} is refused before a write, a longer text of a read
     * fails the call, and CouchDB's {@code warning} is shortened to it.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * Allows an {@code http://} URL for a host that is not a loopback address (SEC-3). Off by default: with it off,
     * credentials and documents never travel in clear text to another host. Setting it logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public boolean isInsecureSkipVerify() {
        return insecureSkipVerify;
    }

    /** Disables certificate and host name verification. For local experiments only; logs a warning at startup. */
    public void setInsecureSkipVerify(boolean insecureSkipVerify) {
        this.insecureSkipVerify = insecureSkipVerify;
    }

    public String getTrustStore() {
        return trustStore;
    }

    /** Path of a trust store with the CA certificate of the server; the JVM's default trust is used when unset. */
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
     * A snapshot of every setting, taken by the {@link CouchDbClientRegistry} before it validates a connection: a later
     * setter on the caller's object, or a refresh of bound Spring properties, cannot change the URL, credentials or
     * TLS settings of a connection after it was validated.
     */
    CouchDbConnectionProperties copy() {
        CouchDbConnectionProperties copy = new CouchDbConnectionProperties();
        copy.url = url;
        copy.username = username;
        copy.password = password;
        copy.defaultDatabase = defaultDatabase;
        copy.defaultLimit = defaultLimit;
        copy.maxLimit = maxLimit;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxResponseBytes = maxResponseBytes;
        copy.stringVariableLimit = stringVariableLimit;
        copy.insecureSkipVerify = insecureSkipVerify;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.trustStore = trustStore;
        copy.trustStorePassword = trustStorePassword;
        copy.trustStoreType = trustStoreType;
        copy.keyStore = keyStore;
        copy.keyStorePassword = keyStorePassword;
        copy.keyStoreType = keyStoreType;
        return copy;
    }

    /** The settings without the passwords. */
    @Override
    public String toString() {
        return "CouchDbConnectionProperties[url=" + (url == null ? "null" : "<set>") + ", username=" + username
                + ", password=" + (password == null ? "null" : "****") + ", defaultDatabase=" + defaultDatabase + "]";
    }
}
