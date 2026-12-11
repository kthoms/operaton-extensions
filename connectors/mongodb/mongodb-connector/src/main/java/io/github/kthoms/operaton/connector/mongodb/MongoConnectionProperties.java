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
package io.github.kthoms.operaton.connector.mongodb;

import java.time.Duration;

/**
 * Settings of one named MongoDB connection. Exactly one of {@code uri} (the connector builds a client) or, outside this
 * class, an existing {@code MongoClient} instance supplies the client. The password is never part of {@link #toString()}.
 *
 * <p>Plain mutable bean for configuration binding; the registry copies what it needs while building the client.
 */
public class MongoConnectionProperties {

    public static final int DEFAULT_MAX_DOCUMENTS = 1000;
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private String uri;
    private String username;
    private String password;
    private String authSource;
    private String database;
    private Boolean tls;
    private String tlsCaFile;
    private boolean tlsAllowInvalidHostnames;
    private Integer maxPoolSize;
    private Integer minPoolSize;
    private Duration connectTimeout;
    private Duration socketTimeout;
    private Duration serverSelectionTimeout;
    private String applicationName;
    private int defaultMaxDocuments = DEFAULT_MAX_DOCUMENTS;
    private Duration defaultTimeout = DEFAULT_TIMEOUT;
    private boolean allowServerSideJavaScript;
    private boolean allowWriteStages;
    private String beanName;

    /** Connection string, {@code mongodb://} or {@code mongodb+srv://}. May contain credentials; never logged. */
    public String getUri() {
        return uri;
    }

    public void setUri(String uri) {
        this.uri = uri;
    }

    /** User name, when it is not part of the URI. */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    /** Password for {@link #getUsername()}. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    /** Database that holds the user ({@code authSource}); default: the URI's database, else {@code admin}. */
    public String getAuthSource() {
        return authSource;
    }

    public void setAuthSource(String authSource) {
        this.authSource = authSource;
    }

    /** Default database of the calls; default: the database in the URI path. */
    public String getDatabase() {
        return database;
    }

    public void setDatabase(String database) {
        this.database = database;
    }

    /** {@code true}/{@code false} force TLS on or off; unset: as in the URI ({@code tls=} option, {@code +srv}). */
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

    public Integer getMaxPoolSize() {
        return maxPoolSize;
    }

    public void setMaxPoolSize(Integer maxPoolSize) {
        this.maxPoolSize = maxPoolSize;
    }

    public Integer getMinPoolSize() {
        return minPoolSize;
    }

    public void setMinPoolSize(Integer minPoolSize) {
        this.minPoolSize = minPoolSize;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /** How long a call waits for a suitable server; driver default 30 s. */
    public Duration getServerSelectionTimeout() {
        return serverSelectionTimeout;
    }

    public void setServerSelectionTimeout(Duration serverSelectionTimeout) {
        this.serverSelectionTimeout = serverSelectionTimeout;
    }

    public String getApplicationName() {
        return applicationName;
    }

    public void setApplicationName(String applicationName) {
        this.applicationName = applicationName;
    }

    /** Document limit of {@code find} and {@code aggregate} when a call sets none; {@code 0} none. */
    public int getDefaultMaxDocuments() {
        return defaultMaxDocuments;
    }

    public void setDefaultMaxDocuments(int defaultMaxDocuments) {
        this.defaultMaxDocuments = defaultMaxDocuments;
    }

    /** Client-side time limit of one call when it sets none; {@link Duration#ZERO} none. */
    public Duration getDefaultTimeout() {
        return defaultTimeout;
    }

    public void setDefaultTimeout(Duration defaultTimeout) {
        this.defaultTimeout = defaultTimeout;
    }

    /**
     * Allow {@code $where}, {@code $function} and {@code $accumulator} (JavaScript that runs on the database server) in
     * filters, updates, pipelines and projections. Default {@code false}: such a call fails.
     */
    public boolean isAllowServerSideJavaScript() {
        return allowServerSideJavaScript;
    }

    public void setAllowServerSideJavaScript(boolean allowServerSideJavaScript) {
        this.allowServerSideJavaScript = allowServerSideJavaScript;
    }

    /**
     * Allow the stages {@code $out} and {@code $merge} in {@code mongodb-aggregate}. Default {@code false}: such a
     * call fails, so the operation stays a read.
     */
    public boolean isAllowWriteStages() {
        return allowWriteStages;
    }

    public void setAllowWriteStages(boolean allowWriteStages) {
        this.allowWriteStages = allowWriteStages;
    }

    /** Name of an existing {@code MongoClient} bean to use instead of building one (Spring Boot starter only). */
    public String getBeanName() {
        return beanName;
    }

    public void setBeanName(String beanName) {
        this.beanName = beanName;
    }

    /**
     * A copy of every setting. The registry validates and uses a copy, so a later change of the bound bean (a
     * property refresh, a setter call) can never bypass validation.
     */
    MongoConnectionProperties copy() {
        MongoConnectionProperties copy = new MongoConnectionProperties();
        copy.uri = uri;
        copy.username = username;
        copy.password = password;
        copy.authSource = authSource;
        copy.database = database;
        copy.tls = tls;
        copy.tlsCaFile = tlsCaFile;
        copy.tlsAllowInvalidHostnames = tlsAllowInvalidHostnames;
        copy.maxPoolSize = maxPoolSize;
        copy.minPoolSize = minPoolSize;
        copy.connectTimeout = connectTimeout;
        copy.socketTimeout = socketTimeout;
        copy.serverSelectionTimeout = serverSelectionTimeout;
        copy.applicationName = applicationName;
        copy.defaultMaxDocuments = defaultMaxDocuments;
        copy.defaultTimeout = defaultTimeout;
        copy.allowServerSideJavaScript = allowServerSideJavaScript;
        copy.allowWriteStages = allowWriteStages;
        copy.beanName = beanName;
        return copy;
    }

    @Override
    public String toString() {
        return "MongoConnectionProperties[database=" + database + ", tls=" + tls + ", beanName=" + beanName
                + ", uri=" + (uri == null ? "unset" : "<hidden>") + ", password="
                + (password == null ? "unset" : "<hidden>") + "]";
    }
}
