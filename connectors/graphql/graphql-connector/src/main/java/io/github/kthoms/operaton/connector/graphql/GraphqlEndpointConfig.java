/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Configuration of one named GraphQL endpoint: its URL, how to authenticate, fixed headers and the
 * transport settings. A plain mutable bean so it binds from Spring Boot properties, XML or code;
 * {@link GraphqlRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Authentication ({@link #getAuthentication()}):
 *
 * <ul>
 *   <li>{@code none}: no credentials (an endpoint behind a gateway that authenticates the network,
 *       or one that takes its key in a fixed {@linkplain #getHeaders() header}).
 *   <li>{@code basic}: {@code username} and {@code password}.
 *   <li>{@code bearer}: a fixed {@code token}, sent as {@code Authorization: Bearer}.
 * </ul>
 *
 * <p>Passwords and tokens are only read from configuration, never from a process variable, and they
 * do not appear in {@link #toString()}, logs or exception messages. The values of fixed headers are
 * configuration too and are treated the same way (an API key often travels in a header).
 */
public class GraphqlEndpointConfig {

    /** Value of {@link #getAuthentication()}: no credentials. */
    public static final String AUTH_NONE = "none";
    /** Value of {@link #getAuthentication()}: HTTP basic authentication. */
    public static final String AUTH_BASIC = "basic";
    /** Value of {@link #getAuthentication()}: a fixed bearer token. */
    public static final String AUTH_BEARER = "bearer";

    /** Default for {@link #getStringVariableLimit()}: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted {@link #getStringVariableLimit()}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /** The longest any configured duration may be: below the engine's default job lock time (5 minutes). */
    static final Duration MAX_DURATION = Duration.ofMinutes(4);

    /** Header names that the connector sets itself or that would change what a call means. */
    private static final Set<String> RESERVED_HEADERS = Set.of(
            "authorization",
            "proxy-authorization",
            "cookie",
            "host",
            "content-length",
            "content-type",
            "accept",
            "transfer-encoding",
            "connection");

    private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,63}");

    private String url;
    private String authentication;
    private String username;
    private String password;
    private String token;
    private Map<String, String> headers = new LinkedHashMap<>();
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(3);
    private int maxRetries = 3;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * The URL of the GraphQL endpoint, for example {@code https://api.acme.example/graphql}.
     * Required. It must be https, or http to a loopback host (local servers and tests), and carry
     * no user info, query (a key belongs in a header) or fragment.
     */
    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = blankToNull(url);
    }

    /** {@code none}, {@code basic} or {@code bearer}; required. */
    public String getAuthentication() {
        return authentication;
    }

    public void setAuthentication(String authentication) {
        this.authentication = blankToNull(authentication) == null
                ? null
                : authentication.trim().toLowerCase(Locale.ROOT);
    }

    /** The user name of {@code basic}. */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** The password of {@code basic}; a secret. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = blankToNull(password);
    }

    /** The fixed token of {@code bearer}; a secret. */
    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = blankToNull(token);
    }

    /**
     * Fixed headers sent with every request, for example {@code X-Api-Key} or a tenant header. Not
     * accepted: the headers the connector manages ({@code Authorization}, {@code Cookie}, {@code
     * Accept}, {@code Content-Type}, ...).
     */
    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = headers == null ? new LinkedHashMap<>() : new LinkedHashMap<>(headers);
    }

    /** Time allowed to connect; default 10 s. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed per request from sending it to the last byte of the answer; default 30 s. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * One deadline for everything a call does (the request, and the waits and repeats of HTTP 429);
     * the call fails when it expires, and no retry starts when it could not finish inside it. At
     * least {@code request-timeout}; default 3 minutes, at most 4: below the engine's default job
     * lock time (5 minutes), so a job does not run twice.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * How often an HTTP 429 answer is retried (the request was not processed, so a mutation is
     * safe to repeat). Other failures are left to the job executor. Default 3, {@code 0} disables retries.
     */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The first wait of a retry without {@code Retry-After}; doubles with each retry up to {@link #getMaxRetryWait()}. Default 1 s. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** The longest single wait; a longer {@code Retry-After} fails the call at once. Default 30 s. */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest text the delegate stores as a string variable; a longer result text is stored as a
     * JSON object value (needs Spin JSON). Default 2000, the column width of Operaton's Oracle schema
     * (NVARCHAR2(2000)); 1 to 4000, where 4000 is the width on the other databases.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /** A copy, so that later changes of this bean do not reach a validated registry. */
    GraphqlEndpointConfig copy() {
        GraphqlEndpointConfig copy = new GraphqlEndpointConfig();
        copy.url = url;
        copy.authentication = authentication;
        copy.username = username;
        copy.password = password;
        copy.token = token;
        copy.headers = new LinkedHashMap<>(headers);
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /** Checks the configuration; throws {@link GraphqlException} naming the endpoint and the problem. */
    void validate(String name) {
        String where = "GraphQL endpoint '" + name + "': ";
        if (!Names.ENDPOINT_NAME.matcher(name).matches()) {
            throw new GraphqlException("GraphQL endpoint name '" + name
                    + "' must be 1 to 64 letters, digits, '_', '.' or '-', starting with a letter or digit");
        }
        checkSecureUrl(where, "url", url);
        if (authentication == null) {
            throw new GraphqlException(
                    where + "authentication is required: " + AUTH_NONE + ", " + AUTH_BASIC + " or " + AUTH_BEARER);
        }
        switch (authentication) {
            case AUTH_NONE -> {
                forbid(where, "username, password", username != null || password != null);
                forbid(where, "token", token != null);
            }
            case AUTH_BASIC -> {
                require(where, "username", username);
                require(where, "password", password);
                forbid(where, "token", token != null);
                if (username.indexOf(':') >= 0) {
                    throw new GraphqlException(where + "username must not contain ':' (basic authentication)");
                }
            }
            case AUTH_BEARER -> {
                require(where, "token", token);
                forbid(where, "username, password", username != null || password != null);
                requireHeaderSafe(where, "token", token);
            }
            default ->
                throw new GraphqlException(where + "authentication must be " + AUTH_NONE + ", " + AUTH_BASIC + " or "
                        + AUTH_BEARER + ", was '" + authentication + "'");
        }
        headers.forEach((header, value) -> {
            if (header == null || !HEADER_NAME.matcher(header).matches()) {
                throw new GraphqlException(where + "headers: '" + header + "' is not a valid header name");
            }
            if (RESERVED_HEADERS.contains(header.toLowerCase(Locale.ROOT))) {
                throw new GraphqlException(where + "headers: " + header
                        + " is set by the connector (authentication, content negotiation) and cannot be configured");
            }
            if (value == null || value.isBlank()) {
                throw new GraphqlException(where + "headers: the value of " + header + " is blank");
            }
            requireHeaderSafe(where, "headers." + header, value);
        });
        checkBounded(where, "connect-timeout", connectTimeout, true);
        checkBounded(where, "request-timeout", requestTimeout, true);
        checkBounded(where, "max-call-duration", maxCallDuration, true);
        if (maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new GraphqlException(where + "max-call-duration must be at least request-timeout, was "
                    + maxCallDuration + " (request-timeout " + requestTimeout + ")");
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new GraphqlException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkBounded(where, "retry-delay", retryDelay, true);
        checkBounded(where, "max-retry-wait", maxRetryWait, false);
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new GraphqlException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, 4000 on the other databases), was "
                    + stringVariableLimit);
        }
    }

    private static void require(String where, String property, String value) {
        if (value == null) {
            throw new GraphqlException(where + property + " is required for this authentication");
        }
    }

    private static void forbid(String where, String properties, boolean present) {
        if (present) {
            throw new GraphqlException(where + properties + " is not used by this authentication; remove it");
        }
    }

    private static void requireHeaderSafe(String where, String property, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                throw new GraphqlException(
                        where + property + " contains a character that is not allowed in a header value");
            }
        }
    }

    /**
     * Credentials and data travel to this URL: an absolute {@code https} URL without user info, query or
     * fragment; {@code http} only for a loopback host (tests, local servers).
     */
    static void checkSecureUrl(String where, String property, String value) {
        if (value == null) {
            throw new GraphqlException(where + property + " is required");
        }
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            boolean https = "https".equals(uri.getScheme());
            boolean loopbackHttp = "http".equals(uri.getScheme())
                    && host != null
                    && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
            if (host == null
                    || !(https || loopbackHttp)
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException("an absolute https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new GraphqlException(
                    where + property + " is not a valid absolute https URL without user info, query or fragment"
                            + " (http is accepted only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    /** The value is set, positive (or not negative when {@code !positive}) and at most {@link #MAX_DURATION}. */
    private static void checkBounded(String where, String property, Duration value, boolean positive) {
        if (value == null || value.isNegative() || (positive && value.isZero())) {
            throw new GraphqlException(where + property + " must be " + (positive ? "a positive" : "a non-negative")
                    + " duration, was " + value);
        }
        if (value.compareTo(MAX_DURATION) > 0) {
            throw new GraphqlException(where + property + " must not exceed " + MAX_DURATION
                    + " (the engine's default job lock time is 5 minutes), was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "GraphqlEndpointConfig[url=" + url + ", authentication=" + authentication + ", credentials hidden]";
    }
}
