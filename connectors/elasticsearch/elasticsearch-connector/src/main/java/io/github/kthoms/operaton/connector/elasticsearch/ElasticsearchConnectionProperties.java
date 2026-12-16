/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings of one named Elasticsearch connection. Plain bean, so that it binds from Spring Boot properties and from
 * Java code alike; validated when the {@link ElasticsearchClientRegistry} is built.
 * Authentication: an API key ({@code apiKey}) or basic ({@code username} and {@code password}); without them requests
 * are sent unauthenticated. Credentials are never logged.
 */
public class ElasticsearchConnectionProperties {

    private List<String> uris = new ArrayList<>();
    private String username;
    private String password;
    private String apiKey;
    private String defaultIndex;
    private String refresh = "false";
    private int defaultSize = 10;
    private int maxSize = 10_000;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private boolean insecureSkipVerify;
    private boolean allowInsecureHttp;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private String keyStore;
    private String keyStorePassword;
    private String keyStoreType = "PKCS12";

    public List<String> getUris() {
        return uris;
    }

    /** The endpoints, e.g. {@code https://search:9200}; requests are spread over them round-robin. */
    public void setUris(List<String> uris) {
        this.uris = new ArrayList<>(uris);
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

    public String getApiKey() {
        return apiKey;
    }

    /**
     * An Elasticsearch API key, in the {@code encoded} form that the create-API-key call returns (base64 of
     * {@code id:api_key}). Cannot be combined with {@code username}.
     */
    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getDefaultIndex() {
        return defaultIndex;
    }

    /** The index used when a call gives none. */
    public void setDefaultIndex(String defaultIndex) {
        this.defaultIndex = defaultIndex;
    }

    public String getRefresh() {
        return refresh;
    }

    /**
     * When a write becomes visible to search: {@code false} (default, within about a second), {@code true} (at once)
     * or {@code wait_for} (the call returns after the next refresh). A call can override it with its {@code refresh}
     * input.
     */
    public void setRefresh(String refresh) {
        this.refresh = refresh;
    }

    public int getDefaultSize() {
        return defaultSize;
    }

    /** How many hits {@code elasticsearch-search} returns when it is not told. */
    public void setDefaultSize(int defaultSize) {
        this.defaultSize = defaultSize;
    }

    public int getMaxSize() {
        return maxSize;
    }

    /** The most hits one search may ask for; asking for more fails instead of loading them into the engine. */
    public void setMaxSize(int maxSize) {
        this.maxSize = maxSize;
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

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * Allows {@code http://} URIs for hosts that are not loopback addresses (SEC-3). Off by default: with it off,
     * credentials and data never travel in clear text to another host. Setting it logs a warning at startup.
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

    /** Disables certificate and host name verification. For local experiments only. */
    public void setInsecureSkipVerify(boolean insecureSkipVerify) {
        this.insecureSkipVerify = insecureSkipVerify;
    }

    public String getTrustStore() {
        return trustStore;
    }

    /** Path of a trust store with the CA certificate of the cluster; the JVM's default trust is used when unset. */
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
     * An independent copy of every setting (the URI list included), taken by {@link ElasticsearchClientRegistry} before
     * it validates a connection: a later setter on the caller's object, or a refresh of bound Spring properties, cannot
     * change endpoints, credentials or TLS settings of a connection after it was validated.
     */
    ElasticsearchConnectionProperties copy() {
        ElasticsearchConnectionProperties copy = new ElasticsearchConnectionProperties();
        copy.uris = uris == null ? null : new ArrayList<>(uris);
        copy.username = username;
        copy.password = password;
        copy.apiKey = apiKey;
        copy.defaultIndex = defaultIndex;
        copy.refresh = refresh;
        copy.defaultSize = defaultSize;
        copy.maxSize = maxSize;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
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
}
