/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.connector.RedisConnector;
import io.github.kthoms.operaton.connector.redis.connector.RedisDelegate;
import io.github.kthoms.operaton.connector.redis.consumer.RedisStreamConsumer;
import io.github.kthoms.operaton.connector.redis.consumer.StreamSubscription;
import io.github.kthoms.operaton.connector.redis.delivery.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.redis.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.redis.internal.LongText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the Redis integration of one engine: the named connections, the
 * {@code redis} connector, the {@link RedisDelegate} and the inbound subscriptions.
 *
 * <pre>{@code
 * RedisConnectorPlugin redis = new RedisConnectorPlugin();
 * redis.setConnections(Map.of("main", RedisConnectionConfig.builder("main").host("localhost").build()));
 * redis.setSubscriptions(List.of(StreamSubscription.builder("orders")
 *     .stream("orders").startProcess("order-process").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(redis);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${redis}"});
 * Spring applications get the same bean from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide
 * registry, so the {@code redis} connector uses the connections of the <em>last</em> plugin that was started in
 * the JVM; use one plugin per JVM.
 *
 * <p>Connections open on first use or when the consumers start. Properties are plain setters for XML
 * configuration. The plugin must be {@link #close() closed} after the engine (the Spring Boot starter does so; a
 * plain engine has no hook for it). Thread-safe after configuration.
 */
public class RedisConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "redis";

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(RedisConnectorPlugin.class);

    private Map<String, RedisConnectionConfig> connectionConfigs = Map.of();
    private String defaultConnection;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private List<StreamSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = RedisStreamConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean registerDelegateBean = true;

    // Locking: the connections are read on every command (job threads, inbound handler threads), so reading them takes
    // no lock once they exist. connectionsLock only serialises their creation and release. lifecycleLock only guards
    // the consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads run commands through getConnections().
    private volatile RedisConnections connections;
    private volatile RedisDelegate delegate;
    private final Object connectionsLock = new Object();
    private volatile boolean connectionsReleased;
    private final Object lifecycleLock = new Object();
    private final List<RedisStreamConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;

    /** The connections by logical name; at least one is required. */
    public void setConnections(Map<String, RedisConnectionConfig> connections) {
        this.connectionConfigs = new LinkedHashMap<>(connections);
    }

    /** The connection used when a task or subscription names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /**
     * The number of threads that run {@code AFTER_COMMIT} {@code PUBLISH} and {@code XADD} commands, 1 to 256; default
     * 1. The engine thread that commits only hands the command over, so a Redis server that is down never holds an
     * engine thread or database connection. With more than one thread the order in which commands reach Redis is not
     * defined; keep the default 1 where the order of the commands matters. ({@code UNLOCK} always runs on the committing thread.)
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /**
     * How many {@code AFTER_COMMIT} commands may wait for a free sender thread, 1 to 1,000,000; default 1000. A full
     * queue is reported to the failure handler ({@link DeliveryFailureMode#THROW} throws to the committing caller).
     */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} commands, milliseconds, at most five
     * minutes; default 10 seconds. Commands still unsent after that are logged at ERROR and passed to the failure
     * handler.
     */
    public void setAfterCommitShutdownTimeoutMillis(long millis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(millis);
    }

    /**
     * What happens when an after-commit publish fails: {@code LOG} (default) or {@code THROW}. {@code THROW} only adds
     * that a {@code PUBLISH} or {@code XADD} that cannot be queued (the sender queue is full or closed) is thrown to
     * the caller of the engine command; a command that fails on a sender thread is logged in both modes. A failed
     * {@code UNLOCK} runs on the committing thread and is reported through {@code onRejected}, so {@code THROW} throws
     * it there. The other deliveries of the transaction are always made first.
     */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /**
     * A custom handler for failed after-commit publishes; takes precedence over the mode. {@code onFailure} runs on a
     * sender thread and must not block for long (a throw there is logged, it never reaches the engine);
     * {@code onRejected} (by default {@code onFailure}) runs on the committing thread, for a command that could not be
     * queued and for a failed {@code UNLOCK}, and may throw to the caller of the engine command.
     */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    public void setSubscriptions(List<StreamSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /** How long stopping the consumers waits for the messages in progress, milliseconds; default 15000. */
    public void setShutdownTimeoutMillis(long shutdownTimeoutMillis) {
        this.shutdownTimeoutMillis = shutdownTimeoutMillis;
    }

    /**
     * Whether the consumers start when the engine has been built (default). Set to {@code false} to start them
     * yourself with {@link #startConsumers(ProcessEngine)}, for example after the deployments.
     */
    public void setAutoStartConsumers(boolean autoStartConsumers) {
        this.autoStartConsumers = autoStartConsumers;
    }

    /**
     * The longest text an inbound entry or a delegate stores as a string variable, 1 to 4000; a longer text is stored as a
     * JSON object value instead (it reads back as the same {@code String}; needs Spin JSON in the engine). Default 2000, the
     * width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000.
     *
     * @throws IllegalArgumentException for a value outside 1 to 4000
     * @throws IllegalStateException when the connections exist already, which carry the limit
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        int checked = LongText.checkLimit(stringVariableLimit);
        if (connections != null) {
            throw new IllegalStateException(
                    "The string-variable-limit must be set before the plugin creates its connections (before the engine starts)");
        }
        this.stringVariableLimit = checked;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBean(boolean registerDelegateBean) {
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The named connections; created on first use. No connection is opened yet. Lock-free once created.
     *
     * @throws IllegalArgumentException when no connection is configured or the default connection is invalid
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public RedisConnections getConnections() {
        if (connectionsReleased) {
            throw new IllegalStateException("The Redis plugin is closed");
        }
        RedisConnections current = connections;
        if (current != null) {
            return current;
        }
        synchronized (connectionsLock) {
            if (connectionsReleased) {
                throw new IllegalStateException("The Redis plugin is closed");
            }
            if (connections == null) {
                DeliveryFailureHandler handler =
                        deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
                connections = new RedisConnections(
                        connectionConfigs,
                        defaultConnection,
                        handler,
                        new AfterCommitDispatcher(
                                afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout),
                        stringVariableLimit);
            }
            return connections;
        }
    }

    /**
     * The delegate for {@code operaton:delegateExpression}; see {@link RedisDelegate}. Lock-free once created.
     *
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public RedisDelegate getDelegate() {
        RedisDelegate current = delegate;
        if (current != null && !connectionsReleased) {
            return current;
        }
        synchronized (connectionsLock) {
            if (delegate == null) {
                delegate = new RedisDelegate(getConnections());
            }
            return delegate;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getConnections();
        for (StreamSubscription subscription : subscriptions) {
            getConnections().get(subscription.connection()); // fails now for an unknown connection
        }
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        RedisDelegate.class.getSimpleName());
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
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            ConnectorWiring.wire(getConnections());
        } else {
            LOG.info("Operaton Connect is not on the class path: the {} connector is not available", RedisConnector.ID);
        }
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link RedisStreamConsumer} per subscription. Blocks while the consumer groups are checked and the
     * consumers start, but never blocks commands or {@link #getConnections()}.
     *
     * @throws IllegalStateException when already started or starting, the plugin is closed, or the consumer group does
     *     not exist and is not created
     * @throws io.github.kthoms.operaton.connector.redis.connection.RedisOperationException when a connection is unreachable
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Redis plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Redis consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Redis consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl engineConfiguration)) {
                throw new IllegalStateException(
                        "The engine's configuration is a "
                                + processEngine
                                        .getProcessEngineConfiguration()
                                        .getClass()
                                        .getName()
                                + ", not a ProcessEngineConfigurationImpl: the consumers cannot tell whether it stores JSON object values");
            }
            warnWithoutJsonSerializer(engineConfiguration, stringVariableLimit);
            for (StreamSubscription subscription : subscriptions) {
                RedisStreamConsumer consumer = RedisStreamConsumer.create(
                        subscription,
                        getConnections().get(subscription.connection()),
                        processEngine.getRuntimeService(),
                        stringVariableLimit,
                        engineConfiguration,
                        Duration.ofMillis(shutdownTimeoutMillis));
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The Redis consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Redis consumers were stopped while they started");
                }
            }
        } catch (RuntimeException e) {
            stopConsumers();
            throw e;
        } finally {
            synchronized (lifecycleLock) {
                starting = false;
            }
        }
    }

    /**
     * Logs once, when the consumers start, that texts over the {@code string-variable-limit} cannot be stored by an
     * engine without a JSON serializer (Spin JSON), so the operator knows before the first long entry arrives.
     */
    private void warnWithoutJsonSerializer(ProcessEngineConfigurationImpl configuration, int limit) {
        if (!subscriptions.isEmpty() && !LongText.hasJsonSerializer(configuration)) {
            LOG.warn(
                    "The Redis plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a entry whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, dead-lettered (on-poison dead-letter) or skipped (on-poison skip). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    limit);
        }
    }

    /** Stops the consumers gracefully; waits for the entries in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<RedisStreamConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(RedisStreamConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<RedisStreamConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /**
     * Stops the consumers, runs the queued after-commit commands and closes the connections. A closed plugin refuses
     * new commands.
     */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the connections while the consumers stop, so they are released afterwards
        stopConsumers();
        RedisConnections toClose;
        synchronized (connectionsLock) {
            connectionsReleased = true;
            toClose = connections;
            connections = null;
            delegate = null;
        }
        if (toClose != null) {
            toClose.close();
        }
    }
}
