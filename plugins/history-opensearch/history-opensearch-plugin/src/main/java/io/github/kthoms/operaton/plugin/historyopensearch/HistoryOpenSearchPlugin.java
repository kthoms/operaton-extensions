/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.CloseOnEngineShutdownInterceptor;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.history.handler.HistoryEventHandler;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that indexes Operaton history into OpenSearch after the engine transaction
 * commits (see {@link OpenSearchHistoryEventHandler} for the document model and the delivery semantics).
 *
 * <p>Register it as a {@code processEnginePlugin} of the engine configuration. By default the database
 * history handler stays active next to OpenSearch; {@link #setKeepDatabaseHandler(boolean)
 * keepDatabaseHandler=false} replaces it (the history tables stay empty then).
 *
 * <p>One plugin instance serves one engine. The writer is created in {@code preInit}; the index
 * templates are installed once the engine is built. The writer is closed (queued documents are written
 * first) when the engine is closed or {@link #close()} is called. Configuration errors fail engine startup
 * with an {@link IllegalArgumentException} or {@link HistoryOpenSearchException}.
 *
 * <p>Thread-safety: configure before the engine is built; after that the instance is safe for concurrent
 * use by the engine's threads.
 */
public class HistoryOpenSearchPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(HistoryOpenSearchPlugin.class);

    private List<String> uris = List.of("http://localhost:9200");
    private boolean allowInsecureHttp;
    private String username;
    private String password;
    private String apiKey;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType;
    private String keyStore;
    private String keyStorePassword;
    private String keyStoreType;
    private boolean insecureSkipVerify;
    private long connectTimeoutMillis = 5_000;
    private long requestTimeoutMillis = 30_000;
    private long maxResponseBytes = OpenSearchConnection.DEFAULT_MAX_RESPONSE_BYTES;
    private String indexPrefix = "operaton";
    private String indexDatePattern = "yyyy.MM";
    private Integer numberOfShards;
    private Integer numberOfReplicas;
    private boolean manageTemplates = true;
    private Collection<String> eventTypes = Set.of();
    private FailurePolicy failurePolicy = FailurePolicy.FAIL;
    private SendMode sendMode = SendMode.ASYNC;
    private int batchSize = 500;
    private long flushIntervalMillis = 1_000;
    private int queueCapacity = 10_000;
    private int maxRetries = 3;
    private long initialBackoffMillis = 200;
    private long maxBackoffMillis = 5_000;
    private long sendTimeoutMillis = 30_000;
    private boolean keepDatabaseHandler = true;
    private boolean includeVariableValues;
    private int maxVariableValueLength = 4_096;
    private int lookupCacheSize = 100_000;

    private volatile OpenSearchHistoryEventHandler handler;
    private final AtomicBoolean closed = new AtomicBoolean();

    /** OpenSearch endpoints, {@code http://host:9200} or {@code https://host:9200}; default {@code http://localhost:9200}. */
    /**
     * Allows {@code http://} URIs for hosts that are not loopback addresses (SEC-3); off by default, so credentials and
     * history data never travel in clear text to another host. Setting it logs a warning at startup. Only {@code http}
     * and {@code https} URIs are accepted either way.
     */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public void setUris(Collection<String> uris) {
        this.uris = uris == null ? List.of() : List.copyOf(uris);
    }

    /**
     * {@link #setUris} for {@code bpm-platform.xml}, which can only pass text: a comma-separated list. The engine
     * converts only int, long, float and boolean properties.
     */
    public void setUrisCsv(String csv) {
        setUris(PropertyText.csv("urisCsv", csv));
    }

    /** User name for basic authentication; needs {@link #setPassword(String)}. */
    public void setUsername(String username) {
        this.username = username;
    }

    /** Password for basic authentication. Never logged. */
    public void setPassword(String password) {
        this.password = password;
    }

    /** API key (base64 of {@code id:secret}), sent as {@code Authorization: ApiKey ...}; excludes basic authentication. Never logged. */
    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    /** Trust store with the CA of the server certificate (default: the JVM's). */
    public void setTrustStore(String trustStore) {
        this.trustStore = trustStore;
    }

    /** Password of the trust store. Never logged. */
    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = trustStorePassword;
    }

    /** Type of the trust store, default {@code PKCS12}. */
    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = trustStoreType;
    }

    /** Key store with the client certificate, for mutual TLS. */
    public void setKeyStore(String keyStore) {
        this.keyStore = keyStore;
    }

    /** Password of the key store and its key. Never logged. */
    public void setKeyStorePassword(String keyStorePassword) {
        this.keyStorePassword = keyStorePassword;
    }

    /** Type of the key store, default {@code PKCS12}. */
    public void setKeyStoreType(String keyStoreType) {
        this.keyStoreType = keyStoreType;
    }

    /** Skip verification of the server certificate and host name. Development clusters only; logs a warning. */
    public void setInsecureSkipVerify(boolean insecureSkipVerify) {
        this.insecureSkipVerify = insecureSkipVerify;
    }

    /** Connection timeout in milliseconds, default 5000. */
    public void setConnectTimeoutMillis(long connectTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
    }

    /**
     * The most bytes read from one OpenSearch answer, default 16 MiB (16777216), valid from 1 to 2147483638. A
     * larger answer fails the call; a large {@code batchSize} may need a higher value.
     */
    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /** Timeout of one HTTP request in milliseconds, default 30000. */
    public void setRequestTimeoutMillis(long requestTimeoutMillis) {
        this.requestTimeoutMillis = requestTimeoutMillis;
    }

    /** First part of the index names, default {@code operaton} ({@code operaton-process-instances-2026.11}). */
    public void setIndexPrefix(String indexPrefix) {
        this.indexPrefix = indexPrefix;
    }

    /**
     * {@link java.time.format.DateTimeFormatter} pattern (UTC) of the date part of the index names,
     * default {@code yyyy.MM} (monthly). Empty: one index per kind, no date part.
     */
    public void setIndexDatePattern(String indexDatePattern) {
        this.indexDatePattern = indexDatePattern;
    }

    /** Primary shards of new indices; unset: the cluster's default. */
    public void setNumberOfShards(Integer numberOfShards) {
        this.numberOfShards = numberOfShards;
    }

    /** {@link #setNumberOfShards} for {@code bpm-platform.xml}; leave the property out for the cluster's default. */
    public void setNumberOfShardsCount(int numberOfShards) {
        setNumberOfShards(numberOfShards);
    }

    /** {@link #setNumberOfReplicas} for {@code bpm-platform.xml}; leave the property out for the cluster's default. */
    public void setNumberOfReplicasCount(int numberOfReplicas) {
        setNumberOfReplicas(numberOfReplicas);
    }

    /** Replicas of new indices; unset: the cluster's default. */
    public void setNumberOfReplicas(Integer numberOfReplicas) {
        this.numberOfReplicas = numberOfReplicas;
    }

    /** Install and update the index templates at startup (default {@code true}); turn off when they are managed elsewhere. */
    public void setManageTemplates(boolean manageTemplates) {
        this.manageTemplates = manageTemplates;
    }

    /**
     * Categories or category and event names to index, e.g. {@code process-instance}, {@code
     * task-instance.complete}. Categories: {@code process-instance}, {@code activity-instance}, {@code
     * task-instance}, {@code variable-instance}, {@code incident}. Empty: all of them.
     */
    public void setEventTypes(Collection<String> eventTypes) {
        this.eventTypes = eventTypes == null ? Set.of() : List.copyOf(eventTypes);
    }

    /** {@link #setEventTypes} for {@code bpm-platform.xml}: a comma-separated list. */
    public void setEventTypesCsv(String csv) {
        setEventTypes(PropertyText.csv("eventTypesCsv", csv));
    }

    /** {@link #setFailurePolicy} for {@code bpm-platform.xml}: {@code fail} or {@code log-and-count}. */
    public void setFailurePolicyName(String name) {
        setFailurePolicy(PropertyText.enumValue("failurePolicyName", FailurePolicy.class, name));
    }

    /** {@link #setSendMode} for {@code bpm-platform.xml}: {@code async} or {@code sync}. */
    public void setSendModeName(String name) {
        setSendMode(PropertyText.enumValue("sendModeName", SendMode.class, name));
    }

    /** Reaction to documents that cannot be written, default {@link FailurePolicy#FAIL}. */
    public void setFailurePolicy(FailurePolicy failurePolicy) {
        this.failurePolicy = failurePolicy;
    }

    /** Background queue ({@link SendMode#ASYNC}, default) or write before the command returns ({@link SendMode#SYNC}). */
    public void setSendMode(SendMode sendMode) {
        this.sendMode = sendMode;
    }

    /** Documents per bulk request, default 500. */
    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    /** Longest wait of a queued document before its bulk request, in milliseconds, default 1000. */
    public void setFlushIntervalMillis(long flushIntervalMillis) {
        this.flushIntervalMillis = flushIntervalMillis;
    }

    /**
     * Documents the background queue holds (in synchronous mode: committed transactions waiting for the sender
     * thread), default 10000. When it is full the next documents are rejected at once; the committing thread never
     * waits.
     */
    public void setQueueCapacity(int queueCapacity) {
        this.queueCapacity = queueCapacity;
    }

    /** Retries of a failed request or a rejected document, default 3. */
    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** Wait before the first retry in milliseconds (doubles per retry), default 200. */
    public void setInitialBackoffMillis(long initialBackoffMillis) {
        this.initialBackoffMillis = initialBackoffMillis;
    }

    /** Upper limit of the wait between retries in milliseconds, default 5000. */
    public void setMaxBackoffMillis(long maxBackoffMillis) {
        this.maxBackoffMillis = maxBackoffMillis;
    }

    /**
     * Longest wait on shutdown for the queued documents to be written, in milliseconds, default 30000; what is still
     * queued after that is logged at ERROR and counted as failed. The committing thread never waits.
     */
    public void setSendTimeoutMillis(long sendTimeoutMillis) {
        this.sendTimeoutMillis = sendTimeoutMillis;
    }

    /** Keep the engine's database history handler next to OpenSearch (default {@code true}). */
    public void setKeepDatabaseHandler(boolean keepDatabaseHandler) {
        this.keepDatabaseHandler = keepDatabaseHandler;
    }

    /** Index variable values in variable documents (default {@code false}: they may carry personal data). */
    public void setIncludeVariableValues(boolean includeVariableValues) {
        this.includeVariableValues = includeVariableValues;
    }

    /** Longest text value indexed; longer values are cut and flagged {@code valueTruncated}. Default 4096. */
    public void setMaxVariableValueLength(int maxVariableValueLength) {
        this.maxVariableValueLength = maxVariableValueLength;
    }

    /** How many document-to-index assignments are remembered, default 100000. */
    public void setLookupCacheSize(int lookupCacheSize) {
        this.lookupCacheSize = lookupCacheSize;
    }

    /** Only http and https; plain http only to a loopback host unless {@code allowInsecureHttp} is set (a warning). */
    private void checkTransport(URI uri) {
        if (uri.getScheme() == null || uri.getHost() == null) {
            return; // the connection record rejects it with its own message
        }
        String scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalArgumentException("history-opensearch: invalid OpenSearch URI scheme '" + uri.getScheme()
                    + "': must use http or https");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new IllegalArgumentException("history-opensearch: OpenSearch URI (host " + uri.getHost() + ")"
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and history data would travel in clear text)");
        }
        LOG.warn(
                "history-opensearch: OpenSearch URI uses plain http to a non-loopback host ({}): allow-insecure-http is"
                        + " set, so credentials and history data travel in clear text",
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    /** Validates the configuration; called by {@code preInit} and usable for fail-fast startup checks. */
    public HistoryOpenSearchOptions validate() {
        List<URI> parsed = new ArrayList<>();
        for (String uri : uris) {
            try {
                parsed.add(URI.create(uri.trim()));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("history-opensearch: invalid OpenSearch URI '" + uri + "'", e);
            }
        }
        for (URI uri : parsed) {
            checkTransport(uri);
        }
        OpenSearchConnection connection = new OpenSearchConnection(
                parsed,
                username,
                password,
                apiKey,
                new TlsSettings(
                        trustStore,
                        trustStorePassword,
                        trustStoreType,
                        keyStore,
                        keyStorePassword,
                        keyStoreType,
                        insecureSkipVerify),
                Duration.ofMillis(connectTimeoutMillis),
                Duration.ofMillis(requestTimeoutMillis),
                maxResponseBytes);
        return new HistoryOpenSearchOptions(
                connection,
                indexPrefix,
                indexDatePattern,
                numberOfShards,
                numberOfReplicas,
                manageTemplates,
                Set.copyOf(eventTypes),
                failurePolicy,
                sendMode,
                batchSize,
                Duration.ofMillis(flushIntervalMillis),
                queueCapacity,
                maxRetries,
                Duration.ofMillis(initialBackoffMillis),
                Duration.ofMillis(maxBackoffMillis),
                Duration.ofMillis(sendTimeoutMillis),
                includeVariableValues,
                maxVariableValueLength,
                lookupCacheSize);
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        if (handler != null) {
            throw new IllegalStateException(
                    "history-opensearch: this plugin instance already serves an engine; use one plugin per engine");
        }
        HistoryEventHandler existing = configuration.getHistoryEventHandler();
        if (existing != null) {
            throw new HistoryOpenSearchException(
                    "history-opensearch: the engine configuration already has a historyEventHandler ("
                            + existing.getClass().getName()
                            + "); the plugin extends customHistoryEventHandlers, which the engine"
                            + " ignores in that case. Remove the explicit handler or add the OpenSearch handler to it yourself.");
        }
        HistoryOpenSearchOptions options = validate();
        LOG.info("history-opensearch: indexing history into {}", options.connection());
        OpenSearchHistoryEventHandler created =
                new OpenSearchHistoryEventHandler(options, new ObjectMapper(), configuration.getProcessEngineName());
        handler = created;

        List<HistoryEventHandler> handlers = configuration.getCustomHistoryEventHandlers();
        List<HistoryEventHandler> updated = handlers == null ? new ArrayList<>() : new ArrayList<>(handlers);
        updated.add(created);
        configuration.setCustomHistoryEventHandlers(updated);
        configuration.setEnableDefaultDbHistoryEventHandler(keepDatabaseHandler);

        List<CommandInterceptor> interceptors = configuration.getCustomPreCommandInterceptorsTxRequired();
        List<CommandInterceptor> withClose = interceptors == null ? new ArrayList<>() : new ArrayList<>(interceptors);
        withClose.add(new CloseOnEngineShutdownInterceptor(this::close));
        configuration.setCustomPreCommandInterceptorsTxRequired(withClose);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (configuration.getHistoryLevel() != null
                && configuration.getHistoryLevel().getId() == ProcessEngineConfigurationImpl.HISTORYLEVEL_NONE) {
            LOG.warn("history-opensearch: the engine's history level is 'none', no history will be indexed");
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        getHandler().start();
    }

    /** The handler registered with the engine; available after {@code preInit}. */
    public OpenSearchHistoryEventHandler getHandler() {
        OpenSearchHistoryEventHandler current = handler;
        if (current == null) {
            throw new IllegalStateException("history-opensearch: the plugin has not been initialised by an engine yet");
        }
        return current;
    }

    /**
     * Writes what is queued (at most {@code sendTimeoutMillis}), reports the rest as failed and stops the writer
     * threads. Idempotent; called automatically when the engine closes.
     */
    @Override
    public void close() {
        OpenSearchHistoryEventHandler current = handler;
        if (current != null && closed.compareAndSet(false, true)) {
            LOG.info("history-opensearch: closing the writer");
            current.close();
        }
    }
}
