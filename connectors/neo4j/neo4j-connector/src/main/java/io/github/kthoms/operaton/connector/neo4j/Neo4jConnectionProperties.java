/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import io.github.kthoms.operaton.connector.neo4j.internal.LongText;
import java.time.Duration;

/**
 * Settings of one named Neo4j connection. A connection is either built from {@code uri} (the registry creates a
 * {@code Driver}) or uses a ready {@code Driver} supplied outside this class. Passwords and tokens are never part of
 * {@link #toString()}.
 *
 * <p>Plain mutable bean for configuration binding; the registry copies what it needs while building the driver.
 */
public class Neo4jConnectionProperties {

    public static final int DEFAULT_MAX_ROWS = 1000;
    public static final int DEFAULT_MAX_ROWS_LIMIT = 10_000;
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    /** Added to {@code default-timeout} for the default of {@code call-timeout}. */
    public static final Duration CALL_TIMEOUT_MARGIN = Duration.ofSeconds(30);

    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    public static final Duration DEFAULT_ACQUISITION_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration DEFAULT_MAX_RETRY_TIME = Duration.ofSeconds(30);
    public static final int DEFAULT_MAX_DEPTH = 32;
    public static final int DEFAULT_MAX_VALUES = 100_000;
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private String uri;
    private String username;
    private String password;
    private String bearerToken;
    private String database;
    private Boolean tls;
    private String tlsCaFile;
    private boolean tlsAllowInvalidHostnames;
    private boolean allowPlaintext;
    private Integer maxPoolSize;
    private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    private Duration connectionAcquisitionTimeout = DEFAULT_ACQUISITION_TIMEOUT;
    private Duration maxConnectionLifetime;
    private Duration maxTransactionRetryTime = DEFAULT_MAX_RETRY_TIME;
    private String applicationName;
    private int defaultMaxRows = DEFAULT_MAX_ROWS;
    private int maxRowsLimit = DEFAULT_MAX_ROWS_LIMIT;
    private Duration defaultTimeout = DEFAULT_TIMEOUT;
    private Duration callTimeout;
    private int maxDepth = DEFAULT_MAX_DEPTH;
    private int maxValues = DEFAULT_MAX_VALUES;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private String beanName;

    /**
     * Server address: {@code bolt://}, {@code neo4j://} (routing), and the TLS variants {@code bolt+s://},
     * {@code neo4j+s://} (verified certificate), {@code bolt+ssc://}, {@code neo4j+ssc://} (self-signed accepted,
     * no verification). No credentials in the URI. Never logged.
     */
    public String getUri() {
        return uri;
    }

    public void setUri(String uri) {
        this.uri = uri;
    }

    /** User name for basic authentication; give it with {@link #getPassword()}. */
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

    /** Bearer token (SSO) instead of username and password. */
    public String getBearerToken() {
        return bearerToken;
    }

    public void setBearerToken(String bearerToken) {
        this.bearerToken = bearerToken;
    }

    /** Default database of the calls; unset: the user's home database. */
    public String getDatabase() {
        return database;
    }

    public void setDatabase(String database) {
        this.database = database;
    }

    /**
     * {@code true}/{@code false} force TLS on or off for a {@code bolt://} or {@code neo4j://} URI; unset: off
     * (on when {@link #getTlsCaFile()} is set). Not allowed with a {@code +s}/{@code +ssc} URI, whose scheme decides.
     */
    public Boolean getTls() {
        return tls;
    }

    public void setTls(Boolean tls) {
        this.tls = tls;
    }

    /** PEM file with the CA certificate(s) that sign the server certificate; default: the JVM trust store. */
    public String getTlsCaFile() {
        return tlsCaFile;
    }

    public void setTlsCaFile(String tlsCaFile) {
        this.tlsCaFile = tlsCaFile;
    }

    /** Skip the host name check of the server certificate. Weakens TLS; leave {@code false} in production. */
    public boolean isTlsAllowInvalidHostnames() {
        return tlsAllowInvalidHostnames;
    }

    public void setTlsAllowInvalidHostnames(boolean tlsAllowInvalidHostnames) {
        this.tlsAllowInvalidHostnames = tlsAllowInvalidHostnames;
    }

    /** Allow a connection without TLS to a host that is not loopback. Credentials then cross the network in clear. */
    public boolean isAllowPlaintext() {
        return allowPlaintext;
    }

    public void setAllowPlaintext(boolean allowPlaintext) {
        this.allowPlaintext = allowPlaintext;
    }

    public Integer getMaxPoolSize() {
        return maxPoolSize;
    }

    public void setMaxPoolSize(Integer maxPoolSize) {
        this.maxPoolSize = maxPoolSize;
    }

    /** Time to open a connection; default 10 s. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time a call waits for a free pooled connection; default 30 s. */
    public Duration getConnectionAcquisitionTimeout() {
        return connectionAcquisitionTimeout;
    }

    public void setConnectionAcquisitionTimeout(Duration connectionAcquisitionTimeout) {
        this.connectionAcquisitionTimeout = connectionAcquisitionTimeout;
    }

    /** Longest life of a pooled connection; unset: driver default. */
    public Duration getMaxConnectionLifetime() {
        return maxConnectionLifetime;
    }

    public void setMaxConnectionLifetime(Duration maxConnectionLifetime) {
        this.maxConnectionLifetime = maxConnectionLifetime;
    }

    /** How long the driver retries a write or read transaction after a transient error; default 30 s. */
    public Duration getMaxTransactionRetryTime() {
        return maxTransactionRetryTime;
    }

    public void setMaxTransactionRetryTime(Duration maxTransactionRetryTime) {
        this.maxTransactionRetryTime = maxTransactionRetryTime;
    }

    /** Reported to the server as part of the user agent. */
    public String getApplicationName() {
        return applicationName;
    }

    public void setApplicationName(String applicationName) {
        this.applicationName = applicationName;
    }

    /** Row limit of a call when it sets none: 1 to {@code max-rows-limit}. Default 1000. */
    public int getDefaultMaxRows() {
        return defaultMaxRows;
    }

    public void setDefaultMaxRows(int defaultMaxRows) {
        this.defaultMaxRows = defaultMaxRows;
    }

    /** Largest row limit a call may ask for ({@code maxRows}); at least 1. Default 10000. Rows are held in memory. */
    public int getMaxRowsLimit() {
        return maxRowsLimit;
    }

    public void setMaxRowsLimit(int maxRowsLimit) {
        this.maxRowsLimit = maxRowsLimit;
    }

    /** Transaction timeout, enforced by the server, when a call sets none; must be positive. Default 30s. */
    public Duration getDefaultTimeout() {
        return defaultTimeout;
    }

    public void setDefaultTimeout(Duration defaultTimeout) {
        this.defaultTimeout = defaultTimeout;
    }

    /**
     * Client-side deadline of a whole call (acquiring a connection, running the statement, reading the rows), at least
     * {@code default-timeout}; also the largest {@code timeout} a call may ask for. When the deadline passes the call
     * fails and its session is closed, even if the server or the network does not answer. {@code null} (the default):
     * {@code default-timeout} plus 30 seconds.
     */
    public Duration getCallTimeout() {
        return callTimeout;
    }

    public void setCallTimeout(Duration callTimeout) {
        this.callTimeout = callTimeout;
    }

    /** The deadline in effect: {@code call-timeout}, or {@code default-timeout} plus the margin. */
    Duration resolvedCallTimeout() {
        return callTimeout != null ? callTimeout : defaultTimeout.plus(CALL_TIMEOUT_MARGIN);
    }

    /** Deepest nesting of lists, maps, nodes and paths in a result; deeper fails the call. Default 32. */
    public int getMaxDepth() {
        return maxDepth;
    }

    public void setMaxDepth(int maxDepth) {
        this.maxDepth = maxDepth;
    }

    /** Most values (every scalar, list and map counts one) one call converts; more fails the call. Default 100000. */
    public int getMaxValues() {
        return maxValues;
    }

    public void setMaxValues(int maxValues) {
        this.maxValues = maxValues;
    }

    /**
     * Longest text stored as a String variable ({@code neo4j-value} output), 1 to 4000; a longer text is stored as a
     * JSON object value. Default 2000, the width of the variable column on Oracle.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /** Name of an existing {@code Driver} bean to use instead of building one (Spring Boot starter only). */
    public String getBeanName() {
        return beanName;
    }

    public void setBeanName(String beanName) {
        this.beanName = beanName;
    }

    /** A copy of every setting, so a later change of a bound bean can never bypass validation. */
    Neo4jConnectionProperties copy() {
        Neo4jConnectionProperties copy = new Neo4jConnectionProperties();
        copy.uri = uri;
        copy.username = username;
        copy.password = password;
        copy.bearerToken = bearerToken;
        copy.database = database;
        copy.tls = tls;
        copy.tlsCaFile = tlsCaFile;
        copy.tlsAllowInvalidHostnames = tlsAllowInvalidHostnames;
        copy.allowPlaintext = allowPlaintext;
        copy.maxPoolSize = maxPoolSize;
        copy.connectTimeout = connectTimeout;
        copy.connectionAcquisitionTimeout = connectionAcquisitionTimeout;
        copy.maxConnectionLifetime = maxConnectionLifetime;
        copy.maxTransactionRetryTime = maxTransactionRetryTime;
        copy.applicationName = applicationName;
        copy.defaultMaxRows = defaultMaxRows;
        copy.maxRowsLimit = maxRowsLimit;
        copy.defaultTimeout = defaultTimeout;
        copy.callTimeout = callTimeout;
        copy.maxDepth = maxDepth;
        copy.maxValues = maxValues;
        copy.stringVariableLimit = stringVariableLimit;
        copy.beanName = beanName;
        return copy;
    }

    @Override
    public String toString() {
        return "Neo4jConnectionProperties[database=" + database + ", tls=" + tls + ", beanName=" + beanName
                + ", uri=" + (uri == null ? "unset" : "<hidden>") + ", password="
                + (password == null ? "unset" : "<hidden>") + ", bearerToken="
                + (bearerToken == null ? "unset" : "<hidden>") + "]";
    }
}
