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
 * <p>Instances are immutable and thread-safe. Credentials are never part of {@link #toString()}.
 */
public final class OperatonClientConfig {

    private final String baseUrl;
    private final String basicUser;
    private final String basicPassword;
    private final String bearerToken;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final HttpClient.Builder httpClientBuilder;

    private OperatonClientConfig(Builder builder) {
        this.baseUrl = builder.baseUrl;
        this.basicUser = builder.basicUser;
        this.basicPassword = builder.basicPassword;
        this.bearerToken = builder.bearerToken;
        this.connectTimeout = builder.connectTimeout;
        this.readTimeout = builder.readTimeout;
        this.httpClientBuilder = builder.httpClientBuilder;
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

    /** The time to wait, per request, for the response headers. */
    public Duration readTimeout() {
        return readTimeout;
    }

    /**
     * Creates an {@code ApiClient} with these settings. Each call returns a new, independent one (the {@code ApiClient} is
     * mutable and not synchronized).
     */
    public ApiClient apiClient() {
        HttpClient.Builder http =
                httpClientBuilder != null ? httpClientBuilder : ApiClient.createDefaultHttpClientBuilder();
        http.connectTimeout(connectTimeout);
        ApiClient apiClient = new ApiClient(http, ApiClient.createDefaultObjectMapper(), baseUrl);
        apiClient.setConnectTimeout(connectTimeout);
        apiClient.setReadTimeout(readTimeout);
        Consumer<HttpRequest.Builder> authentication = authentication();
        if (authentication != null) {
            apiClient.setRequestInterceptor(authentication);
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

        /** HTTP basic authentication. Cannot be combined with {@link #bearerToken(String)}. */
        public Builder basicAuth(String user, String password) {
            this.basicUser = user;
            this.basicPassword = password;
            return this;
        }

        /**
         * Sends {@code Authorization: Bearer <token>} with every request, for an engine behind a gateway or filter that checks
         * a token. Cannot be combined with {@link #basicAuth(String, String)}.
         */
        public Builder bearerToken(String token) {
            this.bearerToken = token;
            return this;
        }

        /** The time to wait for a connection; positive. */
        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
            return this;
        }

        /** The time to wait, per request, for the response headers (not for the whole body); positive. */
        public Builder readTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
            return this;
        }

        /**
         * The {@link HttpClient.Builder} the client is built from, for a proxy, TLS settings or an executor. Its connect timeout
         * is replaced by {@link #connectTimeout(Duration)}. Not shared: every {@link OperatonClientConfig#apiClient()} builds from it.
         */
        public Builder httpClientBuilder(HttpClient.Builder httpClientBuilder) {
            this.httpClientBuilder = httpClientBuilder;
            return this;
        }

        /**
         * @throws IllegalStateException if the base URL is missing or not an absolute http or https URL, both ways of
         *     authenticating are set, or a user or password is missing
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
            URI uri;
            try {
                uri = URI.create(normalized);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("baseUrl is not a URL: '" + baseUrl + "'", e);
            }
            if (uri.getHost() == null
                    || uri.getScheme() == null
                    || !(uri.getScheme().equals("http") || uri.getScheme().equals("https"))) {
                throw new IllegalStateException("baseUrl must be an absolute http or https URL, got '" + baseUrl + "'");
            }
            boolean basic = basicUser != null || basicPassword != null;
            if (basic && bearerToken != null) {
                throw new IllegalStateException("use either basicAuth or bearerToken, not both");
            }
            if (basic && (basicUser == null || basicUser.isEmpty() || basicPassword == null)) {
                throw new IllegalStateException("basicAuth needs a user and a password");
            }
            if (bearerToken != null && bearerToken.isBlank()) {
                throw new IllegalStateException("bearerToken must not be blank");
            }
            requirePositive("connectTimeout", connectTimeout);
            requirePositive("readTimeout", readTimeout);
            Builder checked = new Builder();
            checked.baseUrl = normalized;
            checked.basicUser = basicUser;
            checked.basicPassword = basicPassword;
            checked.bearerToken = bearerToken;
            checked.connectTimeout = connectTimeout;
            checked.readTimeout = readTimeout;
            checked.httpClientBuilder = httpClientBuilder;
            return new OperatonClientConfig(checked);
        }

        private static void requirePositive(String name, Duration value) {
            Objects.requireNonNull(value, name);
            if (value.isZero() || value.isNegative()) {
                throw new IllegalArgumentException(name + " must be positive, got " + value);
            }
        }
    }
}
