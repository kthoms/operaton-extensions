/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.InMemoryIdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.internal.LongText;
import io.github.kthoms.operaton.connector.webhook.server.WebhookHttpServer;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin for plain (non-Spring) engines: after the engine is built it creates the {@link
 * WebhookHandler} for the configured routes and, when {@link #setServerEnabled(boolean) enabled}, starts a {@link
 * WebhookHttpServer} for it. In a servlet container use the handler from {@link #getHandler()} in your own servlet;
 * with Spring Boot use the starter instead.
 *
 * <p>Properties are plain setters for XML configuration. The idempotency store defaults to an {@link
 * InMemoryIdempotencyStore}; set a {@link io.github.kthoms.operaton.connector.webhook.idempotency.JdbcIdempotencyStore}
 * (built on {@code processEngineConfiguration.getDataSource()}) for deliveries that must stay deduplicated across
 * restarts and nodes. Call {@link #close()} after the engine is closed to stop the server. The server is off by default.
 */
public class WebhookConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WebhookConnectorPlugin.class);

    private List<WebhookRoute> routes = new ArrayList<>();
    private IdempotencyStore idempotencyStore;
    private Duration processingTimeout = WebhookHandler.DEFAULT_PROCESSING_TIMEOUT;
    private int stringVariableLimit = WebhookHandler.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean serverEnabled;
    private String serverHost = "127.0.0.1";
    private int serverPort = 8088;
    private String serverBasePath = "/operaton-webhooks";
    private int serverThreads = 8;
    private long serverRequestTimeoutMillis = 10_000;

    private WebhookHandler handler;
    private WebhookHttpServer server;

    /** The routes to serve; required. */
    public void setRoutes(List<WebhookRoute> routes) {
        this.routes = new ArrayList<>(routes);
    }

    /** Where idempotency keys are kept; default: in memory. */
    public void setIdempotencyStore(IdempotencyStore idempotencyStore) {
        this.idempotencyStore = idempotencyStore;
    }

    /** How long a claimed, unfinished delivery blocks its duplicates, in milliseconds; default five minutes. */
    public void setProcessingTimeoutMillis(long millis) {
        this.processingTimeout = Duration.ofMillis(millis);
    }

    /**
     * The longest text stored as a string variable, 1 to 4000; a longer value becomes a JSON object value (needs Spin
     * JSON). Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported
     * databases hold 4000. A value outside 1 to 4000 stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /** Whether to start the JDK HTTP server; default {@code false}. */
    public void setServerEnabled(boolean serverEnabled) {
        this.serverEnabled = serverEnabled;
    }

    /** The address the server binds to; default {@code 127.0.0.1}. */
    public void setServerHost(String serverHost) {
        this.serverHost = serverHost;
    }

    /** The server port; default 8088, 0 for any free port. */
    public void setServerPort(int serverPort) {
        this.serverPort = serverPort;
    }

    /** The server's path prefix; default {@code /operaton-webhooks}. */
    public void setServerBasePath(String serverBasePath) {
        this.serverBasePath = serverBasePath;
    }

    /** The number of server request threads; default 8. */
    public void setServerThreads(int serverThreads) {
        this.serverThreads = serverThreads;
    }

    /**
     * How long a client may take to send the request body to the server, in milliseconds; a slower client is
     * disconnected. Default 10000; must be positive.
     */
    public void setServerRequestTimeoutMillis(long serverRequestTimeoutMillis) {
        this.serverRequestTimeoutMillis = serverRequestTimeoutMillis;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public synchronized void postProcessEngineBuild(ProcessEngine processEngine) {
        if (handler != null) {
            throw new IllegalStateException("the webhook plugin was already attached to an engine");
        }
        IdempotencyStore store = idempotencyStore != null ? idempotencyStore : new InMemoryIdempotencyStore();
        handler = new WebhookHandler(
                processEngine.getRuntimeService(),
                processEngine.getRepositoryService(),
                routes,
                store,
                processingTimeout,
                Clock.systemUTC(),
                stringVariableLimit);
        LOG.info("Webhook connector ready: routes {}", handler.routeIds());
        if (serverEnabled) {
            if (serverRequestTimeoutMillis <= 0) {
                throw new IllegalStateException("serverRequestTimeoutMillis (setServerRequestTimeoutMillis) must be "
                        + "positive, was " + serverRequestTimeoutMillis);
            }
            try {
                server = WebhookHttpServer.builder(handler)
                        .host(serverHost)
                        .port(serverPort)
                        .basePath(serverBasePath)
                        .threads(serverThreads)
                        .requestTimeout(Duration.ofMillis(serverRequestTimeoutMillis))
                        .build();
            } catch (IOException e) {
                throw new IllegalStateException(
                        "cannot start the webhook server on %s:%d".formatted(serverHost, serverPort), e);
            }
            server.start();
        }
    }

    /** The handler, available once the engine is built. */
    public synchronized WebhookHandler getHandler() {
        if (handler == null) {
            throw new IllegalStateException("the webhook plugin is not attached to a built engine yet");
        }
        return handler;
    }

    /** The server, {@code null} when it is not enabled. */
    public synchronized WebhookHttpServer getServer() {
        return server;
    }

    /** Stops the server, if any. */
    @Override
    public synchronized void close() {
        if (server != null) {
            server.close();
            server = null;
        }
    }
}
