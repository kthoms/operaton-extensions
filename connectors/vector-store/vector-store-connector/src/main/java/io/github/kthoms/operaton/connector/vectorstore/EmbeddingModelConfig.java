/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One named embedding model: which OpenAI-compatible endpoint and model turns text into vectors. A
 * JavaBean, so it can be configured from {@code operaton.cfg.xml}, {@code bpm-platform.xml} or Spring
 * Boot properties ({@code operaton.extensions.connector.vector-store.embedding-models.<name>.*}).
 *
 * <p>The API key comes only from configuration (and so from the environment through property
 * placeholders). It is never accepted as process data and never logged: {@link #toString()} masks it.
 *
 * <p>Mutable while the engine is configured; {@link VectorStorePlugin} copies the values when the engine
 * starts, later changes have no effect.
 */
public class EmbeddingModelConfig {

    /** Default timeout of one embedding call. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    /** Default number of HTTP retries LangChain4j makes for a failed call. */
    public static final int DEFAULT_MAX_RETRIES = 2;

    /** Default number of chunks sent to the endpoint in one request. */
    public static final int DEFAULT_BATCH_SIZE = 64;

    /** Most chunks one request may carry (the limit of the OpenAI embeddings API). */
    public static final int MAX_BATCH_SIZE = 2048;

    /** The providers: OpenAI and every endpoint that speaks its embeddings API, and Azure OpenAI. */
    public enum Provider {
        OPENAI("openai"),
        AZURE_OPENAI("azure-openai");

        private final String id;

        Provider(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        /** The provider with this id (case-insensitive). */
        public static Provider fromId(String id) {
            if (id != null) {
                for (Provider provider : values()) {
                    if (provider.id.equals(id.trim().toLowerCase(Locale.ROOT))) {
                        return provider;
                    }
                }
            }
            throw new VectorStoreException("provider must be 'openai' or 'azure-openai', was '" + id + "'");
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(EmbeddingModelConfig.class);

    private String provider = Provider.OPENAI.id();
    private boolean allowInsecureHttp;
    private String baseUrl;
    private String model;
    private String apiKey;
    private Integer dimensions;
    private Duration timeout = DEFAULT_TIMEOUT;
    private Integer maxRetries = DEFAULT_MAX_RETRIES;
    private Integer batchSize = DEFAULT_BATCH_SIZE;
    private TlsConfig tls = new TlsConfig();

    public EmbeddingModelConfig() {}

    /** Copy constructor. */
    public EmbeddingModelConfig(EmbeddingModelConfig other) {
        this.provider = other.provider;
        this.baseUrl = other.baseUrl;
        this.model = other.model;
        this.apiKey = other.apiKey;
        this.dimensions = other.dimensions;
        this.timeout = other.timeout;
        this.maxRetries = other.maxRetries;
        this.batchSize = other.batchSize;
        this.tls = other.tls == null ? null : new TlsConfig(other.tls);
        this.allowInsecureHttp = other.allowInsecureHttp;
    }

    /**
     * Checks the values and fails with a message naming the model and the property.
     *
     * @param name the name the model is configured under
     */
    public void validate(String name) {
        String prefix = "Embedding model '" + name + "': ";
        Provider parsed;
        try {
            parsed = Provider.fromId(provider);
        } catch (VectorStoreException e) {
            throw new VectorStoreException(prefix + e.getMessage(), e);
        }
        if (model == null || model.isBlank()) {
            throw new VectorStoreException(prefix + "model is required (the provider's model or deployment name)");
        }
        if (parsed == Provider.AZURE_OPENAI && (baseUrl == null || baseUrl.isBlank())) {
            throw new VectorStoreException(
                    prefix + "base-url is required for azure-openai (https://<resource>.openai.azure.com/openai/v1)");
        }
        if (parsed == Provider.AZURE_OPENAI && (apiKey == null || apiKey.isBlank())) {
            throw new VectorStoreException(prefix + "api-key is required for provider azure-openai");
        }
        if (baseUrl != null && !baseUrl.isBlank() && !baseUrl.matches("(?i)https?://.+")) {
            throw new VectorStoreException(prefix + "base-url must be an http(s) URL");
        }
        if (baseUrl != null && !baseUrl.isBlank()) {
            checkTransport(prefix, "base-url", baseUrl);
        }
        if (dimensions != null && dimensions < 1) {
            throw new VectorStoreException(prefix + "dimensions must be at least 1, was " + dimensions);
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new VectorStoreException(prefix + "timeout must be positive, was " + timeout);
        }
        if (maxRetries == null || maxRetries < 0 || maxRetries > 10) {
            throw new VectorStoreException(prefix + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        if (batchSize == null || batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new VectorStoreException(
                    prefix + "batch-size must be between 1 and " + MAX_BATCH_SIZE + ", was " + batchSize);
        }
        if (tls != null) {
            tls.validate(prefix);
        }
    }

    /** The provider, parsed. */
    public Provider providerType() {
        return Provider.fromId(provider);
    }

    public String getProvider() {
        return provider;
    }

    /** {@code openai} (OpenAI and compatible endpoints such as Ollama or vLLM; default) or {@code azure-openai}. */
    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * Base URL of the API, e.g. {@code http://localhost:11434/v1} for Ollama. Optional for {@code openai}
     * (default {@code https://api.openai.com/v1}), required for {@code azure-openai}.
     */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getModel() {
        return model;
    }

    /** The provider's embedding model name (deployment name for Azure). Required. */
    public void setModel(String model) {
        this.model = model;
    }

    public String getApiKey() {
        return apiKey;
    }

    /** API key. Optional for {@code openai} (local servers need none), required for Azure. Never logged. */
    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public Integer getDimensions() {
        return dimensions;
    }

    /** Size of the returned vectors, for models that can shorten them (OpenAI text-embedding-3); the model's own size when unset. */
    public void setDimensions(Integer dimensions) {
        this.dimensions = dimensions;
    }

    public Duration getTimeout() {
        return timeout;
    }

    /** Connect and read timeout of one embedding request. Default 60 seconds. */
    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }

    /** {@link #setTimeout(Duration)} in seconds, for XML configuration. */
    public void setTimeoutSeconds(long seconds) {
        this.timeout = Duration.ofSeconds(seconds);
    }

    public Integer getMaxRetries() {
        return maxRetries;
    }

    /** HTTP retries of a failed request (LangChain4j), 0 to 10. Default 2. */
    public void setMaxRetries(Integer maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Integer getBatchSize() {
        return batchSize;
    }

    /** Number of chunks per embedding request, 1 to 2048. Default 64. */
    public void setBatchSize(Integer batchSize) {
        this.batchSize = batchSize;
    }

    public TlsConfig getTls() {
        return tls;
    }

    /** TLS settings of an https endpoint. */
    public void setTls(TlsConfig tls) {
        this.tls = tls;
    }

    /**
     * Allows {@code http://} URLs that are not loopback addresses (SEC-3). Off by default: with it off, the
     * credentials never travel in clear text to another host, and only {@code http} and {@code https} are
     * accepted. Setting it logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /**
     * Only {@code http} and {@code https}; plain {@code http} only to a loopback host unless
     * {@code allow-insecure-http} is set, which logs a warning.
     */
    private void checkTransport(String where, String property, String value) {
        URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (IllegalArgumentException e) {
            // the value may carry a key or secret: do not echo it
            throw new VectorStoreException(where + property + " is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new VectorStoreException(where + property + " must use http or https");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new VectorStoreException(where + property
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials would travel in clear text)");
        }
        LOG.warn(
                "{}{} uses plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials travel in clear text",
                where,
                property,
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    @Override
    public String toString() {
        return "EmbeddingModelConfig[provider=" + provider + ", baseUrl=" + baseUrl + ", model=" + model + ", apiKey="
                + (apiKey == null || apiKey.isEmpty() ? "<none>" : "****") + ", dimensions=" + dimensions
                + ", timeout=" + timeout + ", maxRetries=" + maxRetries + ", batchSize=" + batchSize + ", tls=" + tls
                + "]";
    }
}
