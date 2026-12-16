/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents;

import io.github.kthoms.operaton.connector.cloudevents.connector.CloudEventsConnector;
import io.github.kthoms.operaton.connector.cloudevents.connector.CloudEventsDelegate;
import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventRoute;
import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventsHandler;
import io.github.kthoms.operaton.connector.cloudevents.inbound.DuplicateResponse;
import io.github.kthoms.operaton.connector.cloudevents.inbound.TokenVerifier;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.inbound.server.CloudEventsHttpServer;
import io.github.kthoms.operaton.connector.cloudevents.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.cloudevents.internal.LongText;
import io.github.kthoms.operaton.connector.cloudevents.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTarget;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import io.github.kthoms.operaton.connector.cloudevents.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.cloudevents.outbound.DeliveryFailureMode;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the CloudEvents integration of one engine, for plain (non-Spring) engines.
 *
 * <p><b>Outbound</b> (when {@link #setTargets targets} are set): the named targets, the {@code cloudevents}
 * connector and the {@link CloudEventsDelegate}, which BPMN uses to send events.
 *
 * <p><b>Inbound</b> (when {@link #setRoutes routes} are set): after the engine is built, a {@link CloudEventsHandler}
 * for the routes and, when {@link #setServerEnabled enabled}, a {@link CloudEventsHttpServer} for it. In a servlet
 * container use the handler from {@link #getHandler()} in your own servlet; with Spring Boot use the starter instead.
 *
 * <pre>{@code
 * CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
 * plugin.setTargets(List.of(CloudEventTarget.builder("crm").url("https://crm.example.com/events")
 *     .defaultSource("/operaton/orders").build()));
 * plugin.setRoutes(List.of(CloudEventRoute.builder("orders").type("com.acme.order.placed")
 *     .processDefinitionKey("order-process").businessKey("$.orderId").build()));
 * plugin.setToken("a long random secret");
 * plugin.setServerEnabled(true);
 * configuration.getProcessEnginePlugins().add(plugin);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${cloudevents}"}); the
 * Spring Boot starter provides the same bean. The Operaton Connect SPI keeps connectors in a JVM-wide registry, so
 * the {@code cloudevents} connector uses the targets of the <em>last</em> plugin started in the JVM; use one plugin
 * per JVM. The endpoint refuses to start without a {@link #setToken token} unless
 * {@link #setAllowUnauthenticated(boolean)} is set. The idempotency store defaults to an {@link
 * InMemoryIdempotencyStore}; set a {@link io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.JdbcIdempotencyStore}
 * for events that must stay deduplicated across restarts and nodes. Call {@link #close()} after the engine is closed
 * to stop the server and the sender threads of {@code AFTER_COMMIT} deliveries. Properties are plain setters for XML configuration. Thread-safe after configuration.
 */
public class CloudEventsConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "cloudevents";

    private static final Logger LOG = LoggerFactory.getLogger(CloudEventsConnectorPlugin.class);

    private List<CloudEventTarget> targetConfigs = List.of();
    private String defaultTarget;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private boolean registerDelegateBean = true;

    private List<CloudEventRoute> routes = List.of();
    private String token;
    private String previousToken;
    private boolean allowUnauthenticated;
    private IdempotencyStore idempotencyStore;
    private Duration idempotencyTtl = CloudEventsHandler.DEFAULT_IDEMPOTENCY_TTL;
    private Duration processingTimeout = CloudEventsHandler.DEFAULT_PROCESSING_TIMEOUT;
    private DuplicateResponse onDuplicate = DuplicateResponse.OK;
    private long maxBodySize = CloudEventsHandler.DEFAULT_MAX_BODY_SIZE;
    private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;
    private List<String> allowedOrigins = List.of();
    private boolean serverEnabled;
    private String serverHost = "127.0.0.1";
    private int serverPort = 8088;
    private String serverPath = "/operaton-cloudevents";
    private int serverThreads = 8;
    private long serverRequestTimeoutMillis = 10_000;

    private CloudEventTargets targets;
    private CloudEventsDelegate delegate;
    private CloudEventsHandler handler;
    private CloudEventsHttpServer server;

    /** The targets events are sent to; required for sending. */
    public void setTargets(List<CloudEventTarget> targets) {
        this.targetConfigs = List.copyOf(targets);
    }

    /** The target used when a task names none; optional when exactly one target is configured. */
    public void setDefaultTarget(String defaultTarget) {
        this.defaultTarget = defaultTarget;
    }

    /**
     * The number of threads that send {@code AFTER_COMMIT} events, 1 to 256; default 4. The engine thread that commits
     * only hands the event over, so a receiver that is down never holds an engine thread or database connection.
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /**
     * How many {@code AFTER_COMMIT} events may wait for a free sender thread, 1 to 1,000,000; default 1000. A full queue
     * is reported to the failure handler ({@link DeliveryFailureMode#THROW} throws to the committing caller).
     */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} sends, milliseconds, at most five
     * minutes; default 10 seconds. Events still unsent after that are logged at ERROR and dropped.
     */
    public void setAfterCommitShutdownTimeoutMillis(long millis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(millis);
    }

    /**
     * What happens when an after-commit delivery fails: {@code LOG} (default) or {@code THROW}. {@code THROW} only adds
     * that an event that cannot be queued (the sender queue is full) is thrown to the caller of the engine command; a
     * failed send on a sender thread is logged in both modes.
     */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /** A custom handler for failed after-commit deliveries; takes precedence over the mode. */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBean(boolean registerDelegateBean) {
        this.registerDelegateBean = registerDelegateBean;
    }

    /** The inbound routes, tried in order; required for receiving. */
    public void setRoutes(List<CloudEventRoute> routes) {
        this.routes = List.copyOf(routes);
    }

    /** The bearer token senders must present ({@code Authorization: Bearer <token>}). A secret, never logged. */
    public void setToken(String token) {
        this.token = token;
    }

    /** The previous token, still accepted while senders switch to a new one. */
    public void setPreviousToken(String previousToken) {
        this.previousToken = previousToken;
    }

    /** Explicitly allows deliveries without a token; default {@code false}. */
    public void setAllowUnauthenticated(boolean allowUnauthenticated) {
        this.allowUnauthenticated = allowUnauthenticated;
    }

    /** Where event ids are kept; default: in memory. */
    public void setIdempotencyStore(IdempotencyStore idempotencyStore) {
        this.idempotencyStore = idempotencyStore;
    }

    /** How long an event id is remembered after a successful delivery, milliseconds; default 24 hours. */
    public void setIdempotencyTtlMillis(long millis) {
        this.idempotencyTtl = Duration.ofMillis(millis);
    }

    /** How long a claimed, unfinished delivery blocks its duplicates, milliseconds; default five minutes. */
    public void setProcessingTimeoutMillis(long millis) {
        this.processingTimeout = Duration.ofMillis(millis);
    }

    /** The answer to a duplicate event: {@code OK} (default) or {@code CONFLICT}. */
    public void setOnDuplicate(DuplicateResponse onDuplicate) {
        this.onDuplicate = onDuplicate;
    }

    /** The largest accepted request body in bytes; default 1 MiB. */
    public void setMaxBodySize(long maxBodySize) {
        this.maxBodySize = maxBodySize;
    }

    /**
     * The longest text stored as a string variable, 1 to 4000; default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle (on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 it holds 4000). A longer
     * text (a mapped inbound value, the id, type or source the delegate writes) is stored as a JSON object value, which
     * needs Spin JSON; a value outside 1 to 4000 stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * Retired in 0.3.0: a mapped text over the limit is no longer a 422 but stored as a JSON object value. Refuses the
     * old property so that a {@code bpm-platform.xml} that still sets it does not start with the setting ignored
     * silently.
     *
     * @param maxVariableLength ignored
     * @throws IllegalArgumentException always
     * @deprecated replaced by {@link #setStringVariableLimit(int)}
     */
    @Deprecated(forRemoval = true)
    public void setMaxVariableLength(int maxVariableLength) {
        throw new IllegalArgumentException("maxVariableLength was replaced by the plugin property stringVariableLimit"
                + " (1 to 4000, default 2000): a longer text is no longer a 422 but stored as a JSON object value,"
                + " which needs Spin JSON; remove maxVariableLength");
    }

    /** The {@code string-variable-limit} set on the plugin, default 2000. */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /** The origins that may pass the webhook validation handshake; without any, every origin may (a WARN says so). */
    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = List.copyOf(allowedOrigins);
    }

    /** Whether to start the JDK HTTP server for the inbound routes; default {@code false}. */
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

    /** The path the server accepts events at; default {@code /operaton-cloudevents}. */
    public void setServerPath(String serverPath) {
        this.serverPath = serverPath;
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

    /**
     * The configured targets; created on first use.
     *
     * @throws IllegalArgumentException when no target is configured or the default target is invalid
     */
    public synchronized CloudEventTargets getTargets() {
        if (targets == null) {
            DeliveryFailureHandler failureHandler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            targets = new CloudEventTargets(
                    targetConfigs,
                    defaultTarget,
                    failureHandler,
                    new AfterCommitDispatcher(
                            afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout));
        }
        return targets;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link CloudEventsDelegate}. */
    public synchronized CloudEventsDelegate getDelegate() {
        if (delegate == null) {
            delegate = new CloudEventsDelegate(getTargets(), LongText.checkLimit(stringVariableLimit));
        }
        return delegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        LongText.checkLimit(stringVariableLimit);
        if (targetConfigs.isEmpty() && routes.isEmpty()) {
            throw new IllegalStateException(
                    "the CloudEvents plugin has nothing to do: configure targets (to send) and/or routes (to receive)");
        }
        if (targetConfigs.isEmpty()) {
            return;
        }
        getTargets();
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        CloudEventsDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(DELEGATE_BEAN, getDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public synchronized void postProcessEngineBuild(ProcessEngine processEngine) {
        if (!targetConfigs.isEmpty()) {
            // after every preInit: the connect plugin (re)loads the connectors in its preInit
            if (ConnectorWiring.available()) {
                ConnectorWiring.wire(getTargets());
            } else {
                LOG.info(
                        "Operaton Connect is not on the class path: the {} connector is not available",
                        CloudEventsConnector.ID);
            }
        }
        if (routes.isEmpty()) {
            return;
        }
        if (handler != null) {
            throw new IllegalStateException("the CloudEvents plugin was already attached to an engine");
        }
        IdempotencyStore store = idempotencyStore != null ? idempotencyStore : new InMemoryIdempotencyStore();
        CloudEventsHandler.Builder builder = CloudEventsHandler.builder(
                        processEngine.getRuntimeService(), processEngine.getRepositoryService())
                .routes(routes)
                .idempotencyStore(store)
                .allowUnauthenticated(allowUnauthenticated)
                .maxBodySize(maxBodySize)
                .stringVariableLimit(stringVariableLimit)
                .engineConfiguration(engineConfiguration(processEngine))
                .processingTimeout(processingTimeout)
                .idempotencyTtl(idempotencyTtl)
                .onDuplicate(onDuplicate)
                .allowedOrigins(allowedOrigins);
        if (token != null && !token.isEmpty()) {
            TokenVerifier.Builder verifier = TokenVerifier.builder().token(token);
            if (previousToken != null && !previousToken.isEmpty()) {
                verifier.token(previousToken);
            }
            builder.verifier(verifier.build());
        }
        handler = builder.build();
        LOG.info("CloudEvents connector ready: routes {}", new ArrayList<>(handler.routes()));
        if (serverEnabled) {
            if (serverRequestTimeoutMillis <= 0) {
                throw new IllegalStateException("serverRequestTimeoutMillis (setServerRequestTimeoutMillis) must be "
                        + "positive, was " + serverRequestTimeoutMillis);
            }
            try {
                server = CloudEventsHttpServer.builder(handler)
                        .host(serverHost)
                        .port(serverPort)
                        .path(serverPath)
                        .threads(serverThreads)
                        .requestTimeout(Duration.ofMillis(serverRequestTimeoutMillis))
                        .build();
            } catch (IOException e) {
                throw new IllegalStateException(
                        "cannot start the CloudEvents server on %s:%d".formatted(serverHost, serverPort), e);
            }
            server.start();
        }
    }

    /**
     * The engine's configuration, which says whether the engine can store a JSON object value (CFG-9). Another kind of
     * configuration is refused at startup: every event with a text over the limit would otherwise answer 500.
     */
    private static ProcessEngineConfigurationImpl engineConfiguration(ProcessEngine processEngine) {
        if (processEngine.getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl impl) {
            return impl;
        }
        throw new IllegalStateException("The engine's configuration is a "
                + processEngine.getProcessEngineConfiguration().getClass().getName()
                + ", not a ProcessEngineConfigurationImpl: the CloudEvents endpoint cannot tell whether the engine can"
                + " store a text over the string-variable-limit as a JSON object value");
    }

    /** The inbound handler, available once the engine is built. */
    public synchronized CloudEventsHandler getHandler() {
        if (handler == null) {
            throw new IllegalStateException(
                    "the CloudEvents plugin has no inbound handler: set routes, and build the engine first");
        }
        return handler;
    }

    /** The server, {@code null} when it is not enabled. */
    public synchronized CloudEventsHttpServer getServer() {
        return server;
    }

    /**
     * Stops the server, if any, and the {@code AFTER_COMMIT} sender threads: pending events are sent for at most the
     * shutdown timeout, the rest is logged at ERROR. Idempotent.
     */
    @Override
    public synchronized void close() {
        if (server != null) {
            server.close();
            server = null;
        }
        if (targets != null) {
            targets.close();
        }
    }
}
