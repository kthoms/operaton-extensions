/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import io.github.kthoms.operaton.connector.awssqssns.delegate.SnsPublishDelegate;
import io.github.kthoms.operaton.connector.awssqssns.delegate.SqsSendDelegate;
import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awssqssns.inbound.SqsProcessConsumer;
import io.github.kthoms.operaton.connector.awssqssns.internal.LongText;
import io.github.kthoms.operaton.connector.awssqssns.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureMode;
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
 * Process engine plugin that configures the AWS integration of one engine: the named connections for the {@code
 * sqs-send} and {@code sns-publish} connectors and delegates, and the inbound SQS subscriptions.
 *
 * <pre>{@code
 * AwsConnectionConfig aws = new AwsConnectionConfig();
 * aws.setRegion("eu-central-1");
 * AwsSqsSnsConnectorPlugin plugin = new AwsSqsSnsConnectorPlugin();
 * plugin.setConnections(Map.of("default", aws));
 * plugin.setSubscriptions(List.of(InboundSubscription.builder("orders")
 *     .queue("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(plugin);   // with the ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The connectors are registered through the Connect SPI and need no plugin; they find the connections of the engine
 * that runs the task through this plugin. The delegates are registered as the expression beans {@value
 * #SQS_SEND_BEAN} and {@value #SNS_PUBLISH_BEAN} on engines that resolve beans from {@code
 * ProcessEngineConfigurationImpl#getBeans()}; Spring applications get them from the starter.
 *
 * <p>Properties are plain setters for XML configuration. The plugin must be {@link #close() closed} after the engine
 * (the Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class AwsSqsSnsConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the SQS delegate bean for {@code operaton:delegateExpression}. */
    public static final String SQS_SEND_BEAN = "sqsSend";

    /** Name of the SNS delegate bean for {@code operaton:delegateExpression}. */
    public static final String SNS_PUBLISH_BEAN = "snsPublish";

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = AwsConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(AwsSqsSnsConnectorPlugin.class);

    private Map<String, AwsConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private List<InboundSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = SqsProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean registerDelegateBeans = true;

    // Locking: the registry is read on every publish (job threads, inbound handler threads), so reading it takes no
    // lock once it exists. registryLock only serialises its creation and release. lifecycleLock only guards the
    // consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads publish through getRegistry().
    private volatile AwsConnectionRegistry registry;
    private final Object registryLock = new Object();
    private final boolean ownsRegistry;
    private final Object lifecycleLock = new Object();
    private final List<SqsProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;
    private volatile boolean registryReleased;

    public AwsSqsSnsConnectorPlugin() {
        this.ownsRegistry = true;
    }

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it and does not close it. */
    public AwsSqsSnsConnectorPlugin(AwsConnectionRegistry registry) {
        this.registry = registry;
        this.ownsRegistry = false;
    }

    /** The connections by name. */
    public void setConnections(Map<String, AwsConnectionConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /**
     * The number of threads that send {@code AFTER_COMMIT} messages, 1 to 256; default 1. The engine thread that
     * commits only hands the message over, so an unreachable AWS never holds an engine thread or database connection.
     * With more than one thread the order in which messages reach AWS is not defined; keep the default 1 where the order of the
     * sends matters. Not used when the plugin was given a registry (it has its own dispatcher).
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /**
     * How many {@code AFTER_COMMIT} messages may wait for a free sender thread, 1 to 1,000,000; default 1000. A full
     * queue is reported to the failure handler ({@link DeliveryFailureMode#THROW} throws to the committing caller).
     * Not used when the plugin was given a registry.
     */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} sends, milliseconds, at most five
     * minutes; default 10 seconds. Messages still unsent after that are logged at ERROR and passed to the failure
     * handler. Not used when the plugin was given a registry.
     */
    public void setAfterCommitShutdownTimeoutMillis(long millis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(millis);
    }

    /**
     * What happens when an after-commit send fails: {@code LOG} (default) or {@code THROW}. {@code THROW} only adds
     * that a message that cannot be queued (the sender queue is full or closed) is thrown to the caller of the engine
     * command; a failed send on a sender thread is logged in both modes.
     */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /**
     * A custom handler for failed after-commit sends; takes precedence over the mode. {@code onFailure} runs on a
     * sender thread and must not block for long; {@code onRejected} (by default {@code onFailure}) runs on the
     * committing thread.
     */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    public void setSubscriptions(List<InboundSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /** How long stopping the consumers waits for the poll and message in progress, milliseconds; default 30000. */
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
     * The longest text a delegate or an inbound message stores as a string variable, 1 to 4000; a longer text is stored
     * as a JSON object value instead (it reads back as the same {@code String}; needs Spin JSON in the engine). Default
     * 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold
     * 4000. Applies to the registry the plugin builds itself; a registry passed to the constructor carries its own limit,
     * and setting a limit on a plugin that has one is refused.
     *
     * @throws AwsSqsSnsException for a value outside 1 to 4000, or when the registry exists already (the plugin was given one, or
     *     the engine started): it carries the limit
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        int checked = LongText.checkLimit(stringVariableLimit);
        if (registry != null) {
            throw new AwsSqsSnsException(
                    "The string-variable-limit must be set before the plugin creates its registry (before the engine starts); the registry in use has the limit "
                            + registry.stringVariableLimit());
        }
        this.stringVariableLimit = checked;
    }

    /** The limit in force: the one of the registry when it exists, else the configured one. */
    public int getStringVariableLimit() {
        AwsConnectionRegistry current = registry;
        return current != null ? current.stringVariableLimit() : stringVariableLimit;
    }

    /**
     * Whether {@code preInit} exposes the delegates as the expression beans {@value #SQS_SEND_BEAN} and {@value
     * #SNS_PUBLISH_BEAN} through {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false}
     * where expressions resolve beans from a container (Spring): setting a beans map there would hide the container's
     * beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The registry with the connections; created on first use. Lock-free once created.
     *
     * @throws AwsSqsSnsException when the configuration is invalid (no connection, a malformed endpoint, ...) or the
     *     plugin is {@link #close() closed}
     */
    public AwsConnectionRegistry getRegistry() {
        if (registryReleased) {
            throw new AwsSqsSnsException("The AWS SQS/SNS plugin is closed");
        }
        AwsConnectionRegistry current = registry;
        if (current != null) {
            return current;
        }
        synchronized (registryLock) {
            if (registryReleased) {
                throw new AwsSqsSnsException("The AWS SQS/SNS plugin is closed");
            }
            if (registry == null) {
                DeliveryFailureHandler handler =
                        deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
                registry = new AwsConnectionRegistry(
                        connections,
                        defaultConnection,
                        handler,
                        new AfterCommitDispatcher(
                                afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout),
                        stringVariableLimit);
            }
            return registry;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getRegistry();
        if (registerDelegateBeans) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the beans '{}' ({}) and"
                                + " '{}' ({}) there",
                        SQS_SEND_BEAN,
                        SqsSendDelegate.class.getSimpleName(),
                        SNS_PUBLISH_BEAN,
                        SnsPublishDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(SQS_SEND_BEAN, new SqsSendDelegate(getRegistry()));
                beans.put(SNS_PUBLISH_BEAN, new SnsPublishDelegate(getRegistry()));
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
     * Starts one {@link SqsProcessConsumer} per subscription. Blocks while the queues are resolved and the pollers
     * start, but never blocks sends or {@link #getRegistry()}.
     *
     * @param processEngine the engine whose runtime service the consumers use
     * @throws IllegalStateException when already started or starting, or the plugin is closed
     * @throws AwsSqsSnsException when a queue does not exist or an AWS connection is unknown
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The AWS SQS/SNS plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The SQS consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The SQS consumers are already started");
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
            AwsConnectionRegistry connectionRegistry = getRegistry();
            int connectionLimit = connectionRegistry.stringVariableLimit();
            warnWithoutJsonSerializer(engineConfiguration, connectionLimit);
            for (InboundSubscription subscription : subscriptions) {
                SqsProcessConsumer consumer = SqsProcessConsumer.create(
                        subscription,
                        connectionRegistry.connection(subscription.connection()),
                        processEngine.getRuntimeService(),
                        connectionLimit,
                        engineConfiguration,
                        Duration.ofMillis(shutdownTimeoutMillis));
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The SQS consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The SQS consumers were stopped while they started");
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
     * engine without a JSON serializer (Spin JSON), so the operator knows before the first long message arrives.
     */
    private void warnWithoutJsonSerializer(ProcessEngineConfigurationImpl configuration, int limit) {
        if (!subscriptions.isEmpty() && !LongText.hasJsonSerializer(configuration)) {
            LOG.warn(
                    "The AWS SQS/SNS plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a message whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, sent to the dead-letter queue (on-poison dead-letter) or deleted (on-poison delete). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    limit);
        }
    }

    /** Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<SqsProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(SqsProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<SqsProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /**
     * Stops the consumers and, if this plugin created it, closes the registry (which sends the queued after-commit
     * messages first) and its AWS clients. A closed plugin refuses new sends.
     */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the registry while the consumers stop, so it is released afterwards
        stopConsumers();
        AwsConnectionRegistry toClose = null;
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
