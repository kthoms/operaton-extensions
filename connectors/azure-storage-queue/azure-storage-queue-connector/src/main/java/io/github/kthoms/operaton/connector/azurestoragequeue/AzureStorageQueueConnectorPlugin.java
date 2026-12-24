/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueDeleteDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueReceiveDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueSendDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.QueueProcessConsumer;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler;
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
 * Process engine plugin that configures the Azure Queue Storage integration of one engine: the named connections for the
 * connectors {@code azure-storage-queue-send}, {@code -receive}, {@code -peek} and {@code -delete} and their delegates,
 * and the inbound subscriptions.
 *
 * <pre>{@code
 * QueueConnectionConfig account = new QueueConnectionConfig();
 * account.setConnectionString(System.getenv("STORAGE_QUEUE_CONNECTION_STRING"));
 * AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
 * plugin.setConnections(Map.of("default", account));
 * plugin.setSubscriptions(List.of(InboundSubscription.builder("results")
 *     .queue("results").correlateMessage("work-done").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(plugin);   // with the ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The connectors are registered through the Connect SPI and need no plugin; they find the connections of the engine
 * that runs the task through this plugin. The delegates are registered as the expression beans {@value #SEND_BEAN},
 * {@value #RECEIVE_BEAN}, {@value #PEEK_BEAN} and {@value #DELETE_BEAN} on engines that resolve beans from {@code
 * ProcessEngineConfigurationImpl#getBeans()}; Spring applications get them from the starter.
 *
 * <p>Properties are plain setters for XML configuration. The plugin must be {@link #close() closed} after the engine (the
 * Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class AzureStorageQueueConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the send delegate bean for {@code operaton:delegateExpression}. */
    public static final String SEND_BEAN = "azureStorageQueueSend";

    /** Name of the receive delegate bean. */
    public static final String RECEIVE_BEAN = "azureStorageQueueReceive";

    /** Name of the peek delegate bean. */
    public static final String PEEK_BEAN = "azureStorageQueuePeek";

    /** Name of the delete delegate bean. */
    public static final String DELETE_BEAN = "azureStorageQueueDelete";

    private static final Logger LOG = LoggerFactory.getLogger(AzureStorageQueueConnectorPlugin.class);

    private Map<String, QueueConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<InboundSubscription> subscriptions = List.of();
    private Duration shutdownTimeout = QueueProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT;
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBeans = true;
    private int stringVariableLimit = QueueConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;

    // Locking: the registry is read on every publish (job threads, inbound handler threads), so reading it takes no
    // lock once it exists. registryLock only serialises its creation and release. lifecycleLock only guards the
    // consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads publish through getRegistry().
    private volatile QueueConnectionRegistry registry;
    private final Object registryLock = new Object();
    private final boolean ownsRegistry;
    private final Object lifecycleLock = new Object();
    private final List<QueueProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;
    private volatile boolean registryReleased;

    public AzureStorageQueueConnectorPlugin() {
        this.ownsRegistry = true;
    }

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it and does not close it. */
    public AzureStorageQueueConnectorPlugin(QueueConnectionRegistry registry) {
        this.registry = registry;
        this.ownsRegistry = false;
    }

    /** The connections by name. */
    public void setConnections(Map<String, QueueConnectionConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /**
     * A custom handler for failed after-commit publishes (default: log at ERROR). It is called on a client thread
     * after the engine command has returned and must not block.
     */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    /**
     * The longest text stored as a string variable, default 2000 (the width of the engine's text column on Oracle; the
     * other supported databases hold 4000). A longer text, a mapped inbound value or the message id the delegate
     * writes, becomes a JSON object value (needs Spin JSON). A value outside 1 to 4000 stops the engine when the plugin
     * initialises. With a ready registry, set it on the registry instead.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    public void setSubscriptions(List<InboundSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /**
     * How long stopping the consumers waits for the message in progress; 1 millisecond to 10 minutes, default 30
     * seconds. A value outside that range (or null) is refused at once, see {@link
     * QueueProcessConsumer#checkShutdownTimeout(Duration)}.
     */
    public void setShutdownTimeout(Duration shutdownTimeout) {
        this.shutdownTimeout = QueueProcessConsumer.checkShutdownTimeout(shutdownTimeout);
    }

    /** The same as {@link #setShutdownTimeout(Duration)}, in milliseconds, for XML configuration. */
    public void setShutdownTimeoutMillis(long shutdownTimeoutMillis) {
        setShutdownTimeout(Duration.ofMillis(shutdownTimeoutMillis));
    }

    /**
     * Whether the consumers start when the engine has been built (default). Set to {@code false} to start them
     * yourself with {@link #startConsumers(ProcessEngine)}, for example after the deployments.
     */
    public void setAutoStartConsumers(boolean autoStartConsumers) {
        this.autoStartConsumers = autoStartConsumers;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #SEND_BEAN} (and the other delegate beans) through {@code
     * ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve beans from a
     * container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The registry with the connections; created on first use. Lock-free once created.
     *
     * @throws AzureStorageQueueException when the configuration is invalid (no connection, a malformed endpoint, ...) or the
     *     plugin is {@link #close() closed}
     */
    public QueueConnectionRegistry getRegistry() {
        if (registryReleased) {
            throw new AzureStorageQueueException("The Azure Queue Storage plugin is closed");
        }
        QueueConnectionRegistry current = registry;
        if (current != null) {
            return current;
        }
        synchronized (registryLock) {
            if (registryReleased) {
                throw new AzureStorageQueueException("The Azure Queue Storage plugin is closed");
            }
            if (registry == null) {
                DeliveryFailureHandler handler =
                        deliveryFailureHandler != null ? deliveryFailureHandler : DeliveryFailureHandler.logging();
                registry = new QueueConnectionRegistry(connections, defaultConnection, handler, stringVariableLimit);
            }
            return registry;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        QueueConnectionRegistry created = getRegistry();
        if (!ownsRegistry && stringVariableLimitSet && stringVariableLimit != created.stringVariableLimit()) {
            throw new AzureStorageQueueException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + created.stringVariableLimit()
                    + "; set the limit on the registry (the QueueConnectionRegistry constructor) instead");
        }
        if (registerDelegateBeans) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the beans '{}', '{}', '{}'"
                                + " and '{}' there",
                        SEND_BEAN,
                        RECEIVE_BEAN,
                        PEEK_BEAN,
                        DELETE_BEAN);
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                QueueConnectionRegistry connections = getRegistry();
                beans.put(SEND_BEAN, new QueueSendDelegate(connections));
                beans.put(RECEIVE_BEAN, new QueueReceiveDelegate(connections, false));
                beans.put(PEEK_BEAN, new QueueReceiveDelegate(connections, true));
                beans.put(DELETE_BEAN, new QueueDeleteDelegate(connections));
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link QueueProcessConsumer} per subscription. Blocks while the subscriptions are checked and
     * started (up to a minute each against an unreachable endpoint) but never blocks publishes or {@link
     * #getRegistry()}.
     *
     * @param processEngine the engine whose runtime service the consumers use
     * @throws IllegalStateException when already started or the plugin is closed
     * @throws AzureStorageQueueException when a subscription does not exist or a connection is unknown
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Azure Queue Storage plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Queue Storage consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Queue Storage consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            QueueConnectionRegistry connectionRegistry = getRegistry();
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl engineConfiguration)) {
                throw new AzureStorageQueueException("The engine's configuration is a "
                        + processEngine
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName()
                        + ", not a ProcessEngineConfigurationImpl: the consumers cannot tell whether the engine can store"
                        + " a text over the string-variable-limit as a JSON object value");
            }
            for (InboundSubscription subscription : subscriptions) {
                QueueProcessConsumer consumer = QueueProcessConsumer.create(
                        subscription,
                        connectionOf(connectionRegistry, subscription),
                        processEngine.getRuntimeService(),
                        connectionRegistry.stringVariableLimit(),
                        engineConfiguration,
                        shutdownTimeout);
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The Queue Storage consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Queue Storage consumers were stopped while they started");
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

    private static QueueConnection connectionOf(QueueConnectionRegistry registry, InboundSubscription subscription) {
        try {
            return registry.connection(subscription.connection());
        } catch (AzureStorageQueueException e) {
            throw new AzureStorageQueueException(
                    "Queue subscription '" + subscription.name() + "': " + e.getMessage(), e);
        }
    }

    /**
     * Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. The consumers stop in
     * parallel, so stopping takes about one {@code shutdown-timeout}, not one per subscription.
     */
    public void stopConsumers() {
        List<QueueProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        if (stopping.size() == 1) {
            stopping.get(0).close();
            return;
        }
        List<Thread> stoppers = new ArrayList<>();
        for (QueueProcessConsumer consumer : stopping) {
            Thread stopper = new Thread(
                    consumer::close,
                    "operaton-storage-queue-stop-" + consumer.subscription().name());
            stopper.setDaemon(true);
            stopper.start();
            stoppers.add(stopper);
        }
        // each close() is bounded by the shutdown timeout plus 5 seconds for the client's close; the margin covers it
        long deadline = System.nanoTime() + shutdownTimeout.plusSeconds(10).toNanos();
        for (Thread stopper : stoppers) {
            try {
                stopper.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted while the Queue Storage consumers stop; they go on stopping in the background");
                return;
            }
            if (stopper.isAlive()) {
                LOG.warn(
                        "A Queue Storage consumer did not stop in time ({}); it goes on in the background",
                        stopper.getName());
            }
        }
    }

    /** The running consumers, for status and tests. */
    public List<QueueProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /** Stops the consumers and, if this plugin created it, closes the registry and its publishers. */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the registry while the consumers stop, so it is released afterwards
        stopConsumers();
        QueueConnectionRegistry toClose = null;
        synchronized (registryLock) {
            registryReleased = true;
            if (registry != null && ownsRegistry) {
                toClose = registry;
                registry = null;
            }
        }
        if (toClose != null) {
            toClose.close();
        }
    }
}
