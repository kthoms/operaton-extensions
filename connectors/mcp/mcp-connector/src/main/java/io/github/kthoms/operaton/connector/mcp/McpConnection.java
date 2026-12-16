/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A named connection to a remote MCP server: the server's URL, the transport and the credentials to call
 * it with. Credentials are never logged and never part of {@link #toString()}. Calls and credentials go
 * only to the origin of {@link #getUrl()}: the HTTP client does not follow redirects, and a request to any
 * other origin (an SSE message endpoint a server names, say) is refused before it is sent.
 */
public class McpConnection {

    private static final Logger LOG = LoggerFactory.getLogger(McpConnection.class);

    /** The MCP HTTP transports the connector supports. */
    public enum Transport {
        /** Streamable HTTP (MCP 2025-03-26 and later): one endpoint, POST. The default. */
        STREAMABLE_HTTP("/mcp"),
        /** The older HTTP+SSE transport: a GET event stream plus a POST message endpoint the server names. */
        SSE("/sse");

        private final String defaultPath;

        Transport(String defaultPath) {
            this.defaultPath = defaultPath;
        }

        /** The endpoint path used when the connection URL names none. */
        public String defaultPath() {
            return defaultPath;
        }

        /** Reads {@code streamable-http} or {@code sse} (also {@code STREAMABLE_HTTP}); case-insensitive. */
        public static Transport parse(String value) {
            String text = value.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            return switch (text) {
                case "streamable-http", "streamablehttp", "http" -> STREAMABLE_HTTP;
                case "sse" -> SSE;
                default -> throw new McpException("transport must be streamable-http or sse, not '" + value + "'");
            };
        }
    }

    /** Default of {@link #setApiKeyHeader}. */
    public static final String DEFAULT_API_KEY_HEADER = "X-API-Key";

    /** Default connect timeout. */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    /** Default timeout of one MCP request (and of the initialization handshake). */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private String url;
    private Transport transport = Transport.STREAMABLE_HTTP;
    private String bearerToken;
    private String apiKey;
    private String apiKeyHeader = DEFAULT_API_KEY_HEADER;
    private Map<String, String> headers = new LinkedHashMap<>();
    private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    private Duration requestTimeout = DEFAULT_REQUEST_TIMEOUT;
    private boolean allowInsecureHttp;

    public McpConnection() {}

    /** Copy constructor. */
    public McpConnection(McpConnection other) {
        this.url = other.url;
        this.transport = other.transport;
        this.bearerToken = other.bearerToken;
        this.apiKey = other.apiKey;
        this.apiKeyHeader = other.apiKeyHeader;
        this.headers = new LinkedHashMap<>(other.headers);
        this.connectTimeout = other.connectTimeout;
        this.requestTimeout = other.requestTimeout;
        this.allowInsecureHttp = other.allowInsecureHttp;
    }

    public String getUrl() {
        return url;
    }

    /**
     * The MCP endpoint URL, for example {@code https://tools.example.com/mcp}. Without a path the transport's
     * default ({@code /mcp}, {@code /sse}) is used. For {@code sse} it is the URL of the event stream.
     */
    public void setUrl(String url) {
        this.url = url;
    }

    public Transport getTransport() {
        return transport;
    }

    /** The HTTP transport. Default {@code streamable-http}. */
    public void setTransport(Transport transport) {
        this.transport = transport;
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

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    /** Timeout of every MCP request and of the initialization handshake. Default 30 seconds. */
    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    /** Allows credentials over plain {@code http://} to a host other than localhost. Default false. */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** True when a bearer token, an API key or fixed headers are configured. */
    public boolean hasCredentials() {
        return notBlank(bearerToken) || notBlank(apiKey) || !headers.isEmpty();
    }

    /** The scheme, host and port of the URL, which the SDK transports take as base URI. */
    public String baseUri() {
        URI uri = parseHttpUrl(url, "url");
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }

    /** Path and query of the URL; the transport's default path when the URL names none. */
    public String endpoint() {
        URI uri = parseHttpUrl(url, "url");
        String path = uri.getRawPath() == null
                        || uri.getRawPath().isEmpty()
                        || uri.getRawPath().equals("/")
                ? transport.defaultPath()
                : uri.getRawPath();
        return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
    }

    /** The URL without query and fragment, for messages and logs: a query may carry a secret. */
    public String displayUrl() {
        if (url == null) {
            return "(no url)";
        }
        try {
            URI uri = parseHttpUrl(url, "url");
            return uri.getScheme() + "://" + uri.getRawAuthority() + (uri.getRawPath() == null ? "" : uri.getRawPath());
        } catch (McpException e) {
            // an invalid url may hold anything: show none of it
            return "(invalid url)";
        }
    }

    /** The raw query of the URL, or null. */
    String rawQuery() {
        try {
            return parseHttpUrl(url, "url").getRawQuery();
        } catch (McpException e) {
            return null;
        }
    }

    /**
     * Checks the configuration.
     *
     * @param name the connection's name, for the error message
     * @throws McpException on a missing or malformed value
     */
    public void validate(String name) {
        String where = "MCP connection '" + name + "': ";
        if (!notBlank(url)) {
            throw new McpException(where + "url is required");
        }
        URI uri = parseHttpUrl(url, where + "url");
        if (uri.getFragment() != null) {
            throw new McpException(where + "url must not have a fragment");
        }
        if (transport == null) {
            throw new McpException(where + "transport must not be null");
        }
        if (notBlank(bearerToken) && notBlank(apiKey)) {
            throw new McpException(where + "set either bearer-token or api-key, not both");
        }
        if (notBlank(apiKey) && !notBlank(apiKeyHeader)) {
            throw new McpException(where + "api-key-header must not be blank");
        }
        requirePositive(connectTimeout, where + "connect-timeout");
        requirePositive(requestTimeout, where + "request-timeout");
        for (String header : headers.keySet()) {
            McpService.requireSettableHeader(header, where + "headers");
        }
        if (hasCredentials()) {
            requireSecureTransport(uri, allowInsecureHttp, where);
        }
    }

    /** Parses an absolute http(s) URL without user info. @throws McpException if it is none of that */
    public static URI parseHttpUrl(String value, String what) {
        URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (IllegalArgumentException e) {
            throw new McpException(what + " is not a valid URL: " + e.getMessage(), e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https")) || uri.getHost() == null) {
            throw new McpException(what + " must be an absolute http(s) URL, but is '" + value + "'");
        }
        if (uri.getUserInfo() != null) {
            throw new McpException(what + " must not contain user info (user:password@host); use a bearer token, "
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
            throw new McpException(where + "credentials would be sent over plain http to " + uri.getHost()
                    + "; use https, or set allow-insecure-http for a trusted network");
        }
    }

    private static void requirePositive(Duration value, String what) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new McpException(what + " must be a positive duration");
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public String toString() {
        return "McpConnection[url=" + displayUrl() + ", transport=" + transport + ", credentials="
                + (hasCredentials() ? "configured" : "none") + "]";
    }
}
