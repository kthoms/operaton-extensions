/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A named connection to a remote agent: the agent's base URL and the credentials to call it with.
 * Credentials are never logged and never part of {@link #toString()}. Calls and credentials go only to the
 * origin of {@link #getUrl()} (see {@link #setTrustAgentCardEndpoint}).
 */
public class A2aConnection {

    private static final Logger LOG = LoggerFactory.getLogger(A2aConnection.class);

    /** Default of {@link #setApiKeyHeader}. */
    public static final String DEFAULT_API_KEY_HEADER = "X-API-Key";

    /** Default connect timeout. */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    /** Default timeout of one HTTP request. */
    public static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(30);

    private String url;
    private String bearerToken;
    private String apiKey;
    private String apiKeyHeader = DEFAULT_API_KEY_HEADER;
    private Map<String, String> headers = new LinkedHashMap<>();
    private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    private Duration readTimeout = DEFAULT_READ_TIMEOUT;
    private boolean allowInsecureHttp;
    private boolean trustAgentCardEndpoint;

    public A2aConnection() {}

    /** Copy constructor. */
    public A2aConnection(A2aConnection other) {
        this.url = other.url;
        this.bearerToken = other.bearerToken;
        this.apiKey = other.apiKey;
        this.apiKeyHeader = other.apiKeyHeader;
        this.headers = new LinkedHashMap<>(other.headers);
        this.connectTimeout = other.connectTimeout;
        this.readTimeout = other.readTimeout;
        this.allowInsecureHttp = other.allowInsecureHttp;
        this.trustAgentCardEndpoint = other.trustAgentCardEndpoint;
    }

    public String getUrl() {
        return url;
    }

    /**
     * The agent's base URL; its Agent Card is read from {@code <url>/.well-known/agent-card.json}. A
     * URL that already ends in {@code .json} is used as the Agent Card URL itself.
     */
    public void setUrl(String url) {
        this.url = url;
    }

    public String getBearerToken() {
        return bearerToken;
    }

    /** Sends {@code Authorization: Bearer <token>}. */
    public void setBearerToken(String bearerToken) {
        this.bearerToken = bearerToken;
    }

    public String getApiKey() {
        return apiKey;
    }

    /** Sends the key in the header named by {@link #setApiKeyHeader}. */
    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getApiKeyHeader() {
        return apiKeyHeader;
    }

    /** Name of the API key header. Default {@value #DEFAULT_API_KEY_HEADER}. */
    public void setApiKeyHeader(String apiKeyHeader) {
        this.apiKeyHeader = apiKeyHeader;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    /** Further fixed request headers (for a gateway, say). Their values are treated as secrets. */
    public void setHeaders(Map<String, String> headers) {
        this.headers = headers == null ? new LinkedHashMap<>() : new LinkedHashMap<>(headers);
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    /** Timeout of every single HTTP request (not of the whole task, see {@code waitTimeout}). */
    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    /** Allows credentials over plain {@code http://} to a host other than localhost. Default false. */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public boolean isTrustAgentCardEndpoint() {
        return trustAgentCardEndpoint;
    }

    /**
     * Whether the Agent Card may name a JSON-RPC endpoint on another origin than {@link #getUrl()}. Default
     * false: such a call fails, with or without credentials. When true, the endpoint must still be covered by
     * the plugin's {@code allowed-urls}.
     */
    public void setTrustAgentCardEndpoint(boolean trustAgentCardEndpoint) {
        this.trustAgentCardEndpoint = trustAgentCardEndpoint;
    }

    /** True when a bearer token, an API key or fixed headers are configured. */
    public boolean hasCredentials() {
        return notBlank(bearerToken) || notBlank(apiKey) || !headers.isEmpty();
    }

    /**
     * Checks the configuration.
     *
     * @param name the connection's name, for the error message
     * @throws A2aException on a missing or malformed value
     */
    public void validate(String name) {
        String where = "A2A connection '" + name + "': ";
        if (!notBlank(url)) {
            throw new A2aException(where + "url is required");
        }
        URI uri = parseHttpUrl(url, where + "url");
        if (notBlank(bearerToken) && notBlank(apiKey)) {
            throw new A2aException(where + "set either bearer-token or api-key, not both");
        }
        if (notBlank(apiKey) && !notBlank(apiKeyHeader)) {
            throw new A2aException(where + "api-key-header must not be blank");
        }
        requirePositive(connectTimeout, where + "connect-timeout");
        requirePositive(readTimeout, where + "read-timeout");
        for (String header : headers.keySet()) {
            A2aService.requireSettableHeader(header, where + "headers");
        }
        if (hasCredentials()) {
            requireSecureTransport(uri, allowInsecureHttp, where);
        }
    }

    /** Parses an absolute http(s) URL without user info. @throws A2aException if it is none of that */
    public static URI parseHttpUrl(String value, String what) {
        URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (IllegalArgumentException e) {
            throw new A2aException(what + " is not a valid URL: " + e.getMessage(), e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https")) || uri.getHost() == null) {
            throw new A2aException(what + " must be an absolute http(s) URL, but is '" + value + "'");
        }
        if (uri.getUserInfo() != null) {
            throw new A2aException(what + " must not contain user info (user:password@host); use a bearer token, "
                    + "an API key or headers of the connection");
        }
        return uri;
    }

    static void requireSecureTransport(URI uri, boolean allowInsecureHttp, String where) {
        if (!"http".equalsIgnoreCase(uri.getScheme())) {
            return;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        boolean loopback = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
        if (!loopback && allowInsecureHttp) {
            LOG.warn(
                    "{}plain http to a non-loopback host ({}): allow-insecure-http is set, so credentials travel in"
                            + " clear text",
                    where,
                    uri.getHost());
        }
        if (!loopback && !allowInsecureHttp) {
            throw new A2aException(where + "credentials would be sent over plain http to " + uri.getHost()
                    + "; use https, or set allow-insecure-http for a trusted network");
        }
    }

    private static void requirePositive(Duration value, String what) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new A2aException(what + " must be a positive duration");
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public String toString() {
        return "A2aConnection[url=" + url + ", credentials=" + (hasCredentials() ? "configured" : "none") + "]";
    }
}
