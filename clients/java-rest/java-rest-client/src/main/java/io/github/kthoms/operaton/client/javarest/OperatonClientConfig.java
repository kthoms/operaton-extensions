/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * The settings of a client: the base URL of the engine's REST API, how to authenticate and the timeouts. {@link #apiClient()}
 * creates the {@code ApiClient} that the operation classes ({@code ProcessDefinitionApi}, {@code TaskApi}, ...) take.
 *
 * <pre>{@code
 * ApiClient apiClient = OperatonClientConfig.builder()
 *         .baseUrl("http://localhost:8080/engine-rest")
 *         .basicAuth("demo", "demo")
 *         .build()
 *         .apiClient();
 * VersionApi versionApi = new VersionApi(apiClient);
 * }</pre>
 *
 * <p>Instances are immutable and thread-safe. Credentials are never part of {@link #toString()}, and they are never sent over
 * plain {@code http} to a host that is not the local machine, unless you say so with {@link Builder#allowInsecureHttp(boolean)}.
 * The clients it builds do not follow redirects: a {@code 3xx} answer raises an {@link ApiException}.
 */
public final class OperatonClientConfig {

    private final String baseUrl;
    private final String basicUser;
    private final String basicPassword;
    private final String bearerToken;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final HttpClient.Builder httpClientBuilder;
    private final boolean allowInsecureHttp;

    private OperatonClientConfig(Builder builder) {
        this.baseUrl = builder.baseUrl;
        this.basicUser = builder.basicUser;
        this.basicPassword = builder.basicPassword;
        this.bearerToken = builder.bearerToken;
        this.connectTimeout = builder.connectTimeout;
        this.readTimeout = builder.readTimeout;
        this.httpClientBuilder = builder.httpClientBuilder;
        this.allowInsecureHttp = builder.allowInsecureHttp;
    }

    /** A new builder; the timeouts start at {@link OperatonRestApi#DEFAULT_CONNECT_TIMEOUT} and {@link OperatonRestApi#DEFAULT_READ_TIMEOUT}. */
    public static Builder builder() {
        return new Builder();
    }

    /** The base URL of the REST API, without a trailing slash. */
    public String baseUrl() {
        return baseUrl;
    }

    /** The time to wait for a connection. */
    public Duration connectTimeout() {
        return connectTimeout;
    }

    /** The time to wait, per request, for the whole answer: headers and body. */
    public Duration readTimeout() {
        return readTimeout;
    }

    /**
     * Creates an {@code ApiClient} with these settings. Each call returns a new one. Without {@link Builder#httpClientBuilder(HttpClient.Builder)} the clients are independent. With
     * it, the clients of one config (and of every other config that is given the same builder) share that one builder; each
     * {@code ApiClient} sets its own connect timeout and the redirect policy {@code NEVER} on it just before it builds its own
     * {@code HttpClient}, on first use, and keeps that {@code HttpClient}.
     */
    public ApiClient apiClient() {
        HttpClient.Builder http =
                httpClientBuilder != null ? httpClientBuilder : ApiClient.createDefaultHttpClientBuilder();
        // the connect timeout and the redirect policy (a 302 to a login page, or a 307 with the request's variables and
        // headers to
        // another host, is an error, not a success) are set on the builder by the ApiClient, under the builder's lock,
        // when it
        // builds its HttpClient: the builder may be shared
        ApiClient apiClient = new ApiClient(http, ApiClient.createDefaultObjectMapper(), baseUrl);
        apiClient.setConnectTimeout(connectTimeout);
        apiClient.setReadTimeout(readTimeout);
        Consumer<HttpRequest.Builder> authentication = authentication();
        if (authentication != null) {
            // set apart from the interceptor of the caller: both apply, the authentication last
            apiClient.setAuthentication(authentication);
        }
        return apiClient;
    }

    private Consumer<HttpRequest.Builder> authentication() {
        if (bearerToken != null) {
            String value = "Bearer " + bearerToken;
            return request -> request.setHeader("Authorization", value);
        }
        if (basicUser != null) {
            String value = "Basic "
                    + Base64.getEncoder()
                            .encodeToString((basicUser + ":" + basicPassword).getBytes(StandardCharsets.UTF_8));
            return request -> request.setHeader("Authorization", value);
        }
        return null;
    }

    @Override
    public String toString() {
        String authentication =
                bearerToken != null ? "bearer" : basicUser != null ? "basic(" + basicUser + ")" : "none";
        return "OperatonClientConfig[baseUrl=" + baseUrl + ", authentication=" + authentication + ", connectTimeout="
                + connectTimeout + ", readTimeout=" + readTimeout + "]";
    }

    /** Builder of {@link OperatonClientConfig}. */
    public static final class Builder {
        @Override
        public String toString() {
            return "OperatonClientConfig.Builder[baseUrl=" + baseUrl + ", authentication="
                    + (bearerToken != null ? "bearer" : basicUser != null ? "basic(" + basicUser + ")" : "none") + "]";
        }

        private String baseUrl;
        private String basicUser;
        private String basicPassword;
        private String bearerToken;
        private Duration connectTimeout = OperatonRestApi.DEFAULT_CONNECT_TIMEOUT;
        private Duration readTimeout = OperatonRestApi.DEFAULT_READ_TIMEOUT;
        private HttpClient.Builder httpClientBuilder;

        private Builder() {}

        /** The base URL of the engine's REST API, for example {@code http://localhost:8080/engine-rest}. Required. */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        private boolean allowInsecureHttp;

        /**
         * HTTP basic authentication. Cannot be combined with {@link #bearerToken(String)}.
         *
         * @throws IllegalArgumentException if the user is null, empty or contains a colon (RFC 7617 forbids it: the server would read
         *     the part after it as the start of the password) or the password is null (an empty password is sent); the message never contains a credential
         */
        public Builder basicAuth(String user, String password) {
            if (user == null || user.isEmpty()) {
                throw new IllegalArgumentException("basicAuth needs a user");
            }
            if (user.indexOf(':') >= 0) {
                throw new IllegalArgumentException("the user of basicAuth must not contain a colon (RFC 7617)");
            }
            if (password == null) {
                // an empty password is valid basic authentication and is sent
                throw new IllegalArgumentException("basicAuth needs a password");
            }
            this.basicUser = user;
            this.basicPassword = password;
            return this;
        }

        /**
         * Sends {@code Authorization: Bearer <token>} with every request, for an engine behind a gateway or filter that checks
         * a token. Cannot be combined with {@link #basicAuth(String, String)}.
         */
        public Builder bearerToken(String token) {
            if (token == null || token.isEmpty()) {
                throw new IllegalArgumentException("the bearer token must not be null or empty");
            }
            // a line break (a token read from a file usually ends in one) would make the JDK refuse the header and echo
            // the value
            for (int i = 0; i < token.length(); i++) {
                char c = token.charAt(i);
                if (c < 0x21 || c > 0x7e) {
                    throw new IllegalArgumentException(
                            "the bearer token must be printable ASCII without whitespace or control characters (strip a trailing line break); the value is not shown");
                }
            }
            this.bearerToken = token;
            return this;
        }

        /**
         * Allows basic or bearer credentials, and every request, over plain {@code http} to a host that is not the local machine
         * ({@code localhost}, {@code 127.0.0.0/8}, {@code ::1}). Off by default: credentials sent over plain http can be read by
         * everyone on the path. Use it only on a network you trust, for example between containers.
         */
        public Builder allowInsecureHttp(boolean allow) {
            this.allowInsecureHttp = allow;
            return this;
        }

        /** The time to wait for a connection; positive. */
        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
            return this;
        }

        /**
         * The time to wait, per request, for the whole answer, headers and body; positive. A request that takes longer raises an
         * {@link ApiException} with an {@code HttpTimeoutException} as cause. It must be longer than the
         * {@code asyncResponseTimeout} of a long-polling request ({@code fetchAndLock}). After a timeout of a write the outcome is
         * unknown: the engine may have done it.
         */
        public Builder readTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
            return this;
        }

        /**
         * The {@link HttpClient.Builder} the client is built from, for a proxy, TLS settings or an executor. Its connect timeout
         * is replaced by {@link #connectTimeout(Duration)} and its redirect policy by {@code NEVER}. It is shared: every
         * {@link OperatonClientConfig#apiClient()} of this config builds from, and sets these two on, the same builder, each
         * client just before it builds its own {@code HttpClient} and under the builder's lock, so that sharing is safe between threads.
         */
        public Builder httpClientBuilder(HttpClient.Builder httpClientBuilder) {
            this.httpClientBuilder = httpClientBuilder;
            return this;
        }

        /**
         * @throws IllegalStateException if the base URL is missing, not an absolute http or https URL, has user info, a query or a
         *     fragment, or is plain http to a host that is not the local machine (without {@code allowInsecureHttp(true)}), or both ways
         *     of authenticating are set; no message contains the URL or a credential
         * @throws IllegalArgumentException if a timeout is not positive
         */
        public OperatonClientConfig build() {
            if (baseUrl == null || baseUrl.isBlank()) {
                throw new IllegalStateException("baseUrl is required, for example http://localhost:8080/engine-rest");
            }
            String normalized = baseUrl.strip();
            while (normalized.endsWith("/")) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            // the value is never shown in a message: it may contain credentials
            if (normalized.indexOf('?') >= 0 || normalized.indexOf('#') >= 0) {
                throw new IllegalStateException("baseUrl must not have a query or a fragment (the value is not shown)");
            }
            URI uri;
            try {
                uri = new URI(normalized);
            } catch (java.net.URISyntaxException e) {
                // no cause: its message contains the whole value
                throw new IllegalStateException("baseUrl is not a valid URL (the value is not shown)");
            }
            if (uri.getRawUserInfo() != null
                    || (uri.getRawAuthority() != null && uri.getRawAuthority().indexOf('@') >= 0)) {
                throw new IllegalStateException(
                        "baseUrl must not contain a user name or password: use basicAuth(user, password) (the value is not shown)");
            }
            // a URI scheme is case-insensitive: HTTP://localhost is http
            String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if (uri.getHost() == null || scheme == null || !(scheme.equals("http") || scheme.equals("https"))) {
                throw new IllegalStateException(
                        "baseUrl must be an absolute http or https URL (the value is not shown)");
            }
            if (scheme.equals("http") && !allowInsecureHttp && !isLoopback(uri.getHost())) {
                throw new IllegalStateException(
                        "baseUrl is plain http to host '" + uri.getHost()
                                + "', which is not the local machine: use https, or allowInsecureHttp(true) on a network you trust");
            }
            boolean basic = basicUser != null;
            if (basic && bearerToken != null) {
                throw new IllegalStateException("use either basicAuth or bearerToken, not both");
            }
            requirePositive("connectTimeout", connectTimeout);
            requirePositive("readTimeout", readTimeout);
            Builder checked = new Builder();
            checked.baseUrl = scheme + normalized.substring(normalized.indexOf(':'));
            checked.basicUser = basicUser;
            checked.basicPassword = basicPassword;
            checked.bearerToken = bearerToken;
            checked.connectTimeout = connectTimeout;
            checked.readTimeout = readTimeout;
            checked.httpClientBuilder = httpClientBuilder;
            checked.allowInsecureHttp = allowInsecureHttp;
            return new OperatonClientConfig(checked);
        }

        /** {@code localhost}, an IPv4 address in 127.0.0.0/8 and {@code [::1]}: decided by the text, no lookup (a name is never trusted to resolve to this machine). */
        static boolean isLoopback(String host) {
            String h = host.toLowerCase(java.util.Locale.ROOT);
            if (h.equals("localhost") || h.equals("[::1]") || h.equals("::1")) {
                return true;
            }
            return h.matches("127(\\.\\d{1,3}){3}");
        }

        private static void requirePositive(String name, Duration value) {
            requireTimeout(name, value);
        }
    }

    /**
     * The one check of a timeout, for the builder and for the setters of {@link ApiClient}.
     *
     * @throws IllegalArgumentException if it is zero, negative or too long to be represented
     */
    static void requireTimeout(String name, Duration value) {
        {
            Objects.requireNonNull(value, name);
            if (value.isZero() || value.isNegative()) {
                throw new IllegalArgumentException(name + " must be positive, got " + value);
            }
            // the deadline is System.nanoTime() plus the timeout, a long of nanoseconds: a value near its end wraps
            // around
            long limit = Long.MAX_VALUE / 2;
            try {
                if (value.toNanos() > limit) {
                    throw new ArithmeticException("too long");
                }
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException(
                        name + " is too long to be represented (more than " + Duration.ofNanos(limit) + "), got "
                                + value,
                        e);
            }
        }
    }
}
