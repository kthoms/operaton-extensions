/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings of one named Cassandra connection. Either {@code contactPoints} (the connector builds a session) or, outside
 * this class, an existing {@code CqlSession} supplies the session. The password is never part of {@link #toString()}.
 *
 * <p>Plain mutable bean for configuration binding; the registry copies what it needs while building the session.
 */
public class CassandraConnectionProperties {

    public static final int DEFAULT_MAX_ROWS = 1000;
    public static final int DEFAULT_MAX_ROWS_LIMIT = 10_000;
    public static final int DEFAULT_MAX_BATCH_STATEMENTS = 100;
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    public static final int DEFAULT_MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    private List<String> contactPoints = new ArrayList<>();
    private String localDatacenter;
    private String keyspace;
    private String username;
    private String password;
    private boolean tls;
    private String tlsCaFile;
    private boolean tlsAllowInvalidHostnames;
    private boolean allowInsecureTransport;
    private Duration connectTimeout;
    private String defaultConsistencyLevel;
    private int defaultMaxRows = DEFAULT_MAX_ROWS;
    private int maxRowsLimit = DEFAULT_MAX_ROWS_LIMIT;
    private Duration defaultTimeout = DEFAULT_TIMEOUT;
    private int maxBatchStatements = DEFAULT_MAX_BATCH_STATEMENTS;
    private int maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
    private String beanName;

    /** Contact points as {@code host} or {@code host:port} (port 9042 by default; IPv6 as {@code [::1]:9042}). */
    public List<String> getContactPoints() {
        return contactPoints;
    }

    public void setContactPoints(List<String> contactPoints) {
        this.contactPoints = contactPoints == null ? new ArrayList<>() : new ArrayList<>(contactPoints);
    }

    /** Name of the local data center; required when the connector builds the session. */
    public String getLocalDatacenter() {
        return localDatacenter;
    }

    public void setLocalDatacenter(String localDatacenter) {
        this.localDatacenter = localDatacenter;
    }

    /** Keyspace the session is bound to; unset: statements must qualify their tables ({@code keyspace.table}). */
    public String getKeyspace() {
        return keyspace;
    }

    public void setKeyspace(String keyspace) {
        this.keyspace = keyspace;
    }

    /** User name for password authentication. */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    /** Password for {@link #getUsername()}. Never logged. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    /** Use TLS for the connections to the nodes, with host name verification. Default {@code false}. */
    public boolean isTls() {
        return tls;
    }

    public void setTls(boolean tls) {
        this.tls = tls;
    }

    /** PEM file with the CA certificate(s) that sign the node certificates; default: the JVM trust store. */
    public String getTlsCaFile() {
        return tlsCaFile;
    }

    public void setTlsCaFile(String tlsCaFile) {
        this.tlsCaFile = tlsCaFile;
    }

    /** Skip the host name check of the node certificates. Weakens TLS; leave {@code false} in production. */
    public boolean isTlsAllowInvalidHostnames() {
        return tlsAllowInvalidHostnames;
    }

    public void setTlsAllowInvalidHostnames(boolean tlsAllowInvalidHostnames) {
        this.tlsAllowInvalidHostnames = tlsAllowInvalidHostnames;
    }

    /**
     * Allow a connection without TLS to a host other than {@code localhost}, {@code 127.0.0.0/8} or {@code ::1}.
     * Default {@code false}: such a configuration stops the startup. Credentials and data then cross the network in
     * clear text.
     */
    public boolean isAllowInsecureTransport() {
        return allowInsecureTransport;
    }

    public void setAllowInsecureTransport(boolean allowInsecureTransport) {
        this.allowInsecureTransport = allowInsecureTransport;
    }

    /** Time to establish a connection to a node; unset: the driver's default (5 s). Positive, at most one hour. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Consistency level of calls that set none, for example {@code LOCAL_QUORUM}; unset: the driver's default. */
    public String getDefaultConsistencyLevel() {
        return defaultConsistencyLevel;
    }

    public void setDefaultConsistencyLevel(String defaultConsistencyLevel) {
        this.defaultConsistencyLevel = defaultConsistencyLevel;
    }

    /**
     * Most statements one {@code cassandra-batch} call may carry; a larger list fails before anything is sent. At least 1,
     * at most 65535 (the native protocol's limit).
     */
    public int getMaxBatchStatements() {
        return maxBatchStatements;
    }

    public void setMaxBatchStatements(int maxBatchStatements) {
        this.maxBatchStatements = maxBatchStatements;
    }

    /** Row limit of {@code cassandra-select} when a call sets none; at least 1, at most {@link #getMaxRowsLimit()}. */
    public int getDefaultMaxRows() {
        return defaultMaxRows;
    }

    public void setDefaultMaxRows(int defaultMaxRows) {
        this.defaultMaxRows = defaultMaxRows;
    }

    /**
     * Ceiling for the {@code maxRows} input of a call: a larger value fails the call. Bounds what one select can load
     * into a process variable. Default 10000; at least 1 and below {@link Integer#MAX_VALUE}.
     */
    public int getMaxRowsLimit() {
        return maxRowsLimit;
    }

    public void setMaxRowsLimit(int maxRowsLimit) {
        this.maxRowsLimit = maxRowsLimit;
    }

    /**
     * Client-side time limit of one call when it sets none, for all its round trips together (preparing, executing,
     * fetching pages); positive, at most one hour.
     */
    public Duration getDefaultTimeout() {
        return defaultTimeout;
    }

    public void setDefaultTimeout(Duration defaultTimeout) {
        this.defaultTimeout = defaultTimeout;
    }

    /**
     * Most bytes of values one call may read: the serialized size of the values of every row a select reads (and of the
     * current row an LWT returns) is summed, and a larger result fails the call. A session the connector builds also
     * refuses a response frame larger than this plus 1 MiB of headroom. Default 16 MiB; at least 64 KiB, at most 256 MiB.
     */
    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /**
     * Name of an existing {@code CqlSession} bean to use instead of building one. Resolved by the Spring Boot starter
     * only: a registry built in plain Java with a bean name and no session in {@code sessions} fails.
     */
    public String getBeanName() {
        return beanName;
    }

    public void setBeanName(String beanName) {
        this.beanName = beanName;
    }

    /**
     * A copy of every setting. The registry validates and uses a copy, so a later change of the bound bean (a property
     * refresh, a setter call) can never bypass validation.
     */
    CassandraConnectionProperties copy() {
        CassandraConnectionProperties copy = new CassandraConnectionProperties();
        copy.contactPoints = new ArrayList<>(contactPoints);
        copy.maxBatchStatements = maxBatchStatements;
        copy.maxResponseBytes = maxResponseBytes;
        copy.localDatacenter = localDatacenter;
        copy.keyspace = keyspace;
        copy.username = username;
        copy.password = password;
        copy.tls = tls;
        copy.tlsCaFile = tlsCaFile;
        copy.tlsAllowInvalidHostnames = tlsAllowInvalidHostnames;
        copy.allowInsecureTransport = allowInsecureTransport;
        copy.connectTimeout = connectTimeout;
        copy.defaultConsistencyLevel = defaultConsistencyLevel;
        copy.defaultMaxRows = defaultMaxRows;
        copy.maxRowsLimit = maxRowsLimit;
        copy.defaultTimeout = defaultTimeout;
        copy.beanName = beanName;
        return copy;
    }

    @Override
    public String toString() {
        return "CassandraConnectionProperties[contactPoints=" + contactPoints + ", localDatacenter=" + localDatacenter
                + ", keyspace=" + keyspace + ", tls=" + tls + ", beanName=" + beanName + ", username="
                + (username == null ? "unset" : "<hidden>") + ", password="
                + (password == null ? "unset" : "<hidden>") + "]";
    }
}
