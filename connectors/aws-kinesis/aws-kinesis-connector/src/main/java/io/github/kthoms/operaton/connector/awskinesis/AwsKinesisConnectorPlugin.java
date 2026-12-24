/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import io.github.kthoms.operaton.connector.awskinesis.delegate.KinesisPutRecordDelegate;
import io.github.kthoms.operaton.connector.awskinesis.delegate.KinesisPutRecordsDelegate;
import io.github.kthoms.operaton.connector.awskinesis.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awskinesis.inbound.KinesisProcessConsumer;
import io.github.kthoms.operaton.connector.awskinesis.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode;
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
 * Process engine plugin that configures the Amazon Kinesis integration of one engine: the named connections for the
 * {@code kinesis-put-record} and {@code kinesis-put-records} connectors and delegates, and the inbound subscriptions.
 *
 * <pre>{@code
 * AwsConnectionConfig aws = new AwsConnectionConfig();
 * aws.setRegion("eu-central-1");   // credentials: the AWS default provider chain
 * AwsKinesisConnectorPlugin plugin = new AwsKinesisConnectorPlugin();
 * plugin.setConnections(Map.of("default", aws));
 * plugin.setSubscriptions(List.of(InboundSubscription.builder("alerts")
 *     .stream("alerts").startProcess("alert-process").businessKey("$.alertId").build()));
 * configuration.getProcessEnginePlugins().add(plugin);   // with the ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The connectors are registered through the Connect SPI and need no plugin; they find the connections of the engine
 * that runs the task through this plugin. The delegates are registered as the expression beans {@value
 * #PUT_RECORD_BEAN} and {@value #PUT_RECORDS_BEAN} on engines that resolve beans from {@code
 * ProcessEngineConfigurationImpl#getBeans()}; Spring applications get them from the starter.
 *
 * <p>Properties are plain setters for XML configuration (for the shared engine, see the README: a connection with
 * secrets or a subscription needs a small subclass). The plugin must be {@link #close() closed} after the engine (the
 * Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class AwsKinesisConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean of {@code kinesis-put-record} for {@code operaton:delegateExpression}. */
    public static final String PUT_RECORD_BEAN = "kinesisPutRecord";

    /** Name of the delegate bean of {@code kinesis-put-records} for {@code operaton:delegateExpression}. */
    public static final String PUT_RECORDS_BEAN = "kinesisPutRecords";

    private static final Logger LOG = LoggerFactory.getLogger(AwsKinesisConnectorPlugin.class);

    private Map<String, AwsConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private List<InboundSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = KinesisProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBeans = true;
    private int stringVariableLimit = AwsConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;

    // Locking: the registry is read on every publish (job threads, inbound handler threads), so reading it takes no
    // lock once it exists. registryLock only serialises its creation and release. lifecycleLock only guards the
    // consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads publish through getRegistry().
    private volatile AwsConnectionRegistry registry;
    private final Object registryLock = new Object();
    private final boolean ownsRegistry;
    private final Object lifecycleLock = new Object();
    private final List<KinesisProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;
    private volatile boolean registryReleased;

    public AwsKinesisConnectorPlugin() {
        this.ownsRegistry = true;
    }

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it and does not close it. */
    public AwsKinesisConnectorPlugin(AwsConnectionRegistry registry) {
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
     * The number of threads that send {@code AFTER_COMMIT} records, 1 to 256; default 1. The engine thread that commits
     * only hands the records over, so an unreachable AWS never holds an engine thread or database connection. With more
     * than one thread the order in which records reach Kinesis is not defined; keep the default 1 where the order of the
     * puts matters. Not used when the plugin was given a registry (it has its own dispatcher).
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /**
     * How many {@code AFTER_COMMIT} puts may wait for a free sender thread, 1 to 1,000,000; default 1000. A full queue is
     * reported to the failure handler ({@link DeliveryFailureMode#THROW} throws to the committing caller). Not used when
     * the plugin was given a registry.
     */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} puts, milliseconds, at most five
     * minutes; default 10 seconds. Puts still unsent after that are logged at ERROR and passed to the failure handler.
     * Not used when the plugin was given a registry.
     */
    public void setAfterCommitShutdownTimeoutMillis(long millis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(millis);
    }

    /**
     * What happens when an after-commit put fails: {@code LOG} (default) or {@code THROW}. {@code THROW} only adds that
     * records that cannot be queued (the sender queue is full or closed) are thrown to the caller of the engine command;
     * a failed put on a sender thread is logged in both modes.
     */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /**
     * A custom handler for failed after-commit puts; takes precedence over the mode. {@code onFailure} runs on a sender
     * thread and must not block for long; {@code onRejected} (by default {@code onFailure}) runs on the committing
     * thread.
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

    /** The {@code string-variable-limit} set on the plugin, default 2000. */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setSubscriptions(List<InboundSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /** The longest {@code shutdownTimeoutMillis}: 5 minutes, as the shutdown timeouts of the sibling connectors. */
    public static final long MAX_SHUTDOWN_TIMEOUT_MILLIS = 300_000;

    /**
     * How long stopping the consumers waits for the round in progress, milliseconds, 1 to {@value
     * #MAX_SHUTDOWN_TIMEOUT_MILLIS}; default 30000 ({@code consumer.shutdown-timeout} of the starter).
     *
     * @throws IllegalArgumentException for a value outside 1 to {@value #MAX_SHUTDOWN_TIMEOUT_MILLIS}: a zero or negative
     *     wait would abandon every round in progress at once, a longer one holds the engine's shutdown
     */
    public void setShutdownTimeoutMillis(long shutdownTimeoutMillis) {
        this.shutdownTimeoutMillis = checkShutdownTimeoutMillis(shutdownTimeoutMillis);
    }

    /**
     * Checks a shutdown timeout ({@code consumer.shutdown-timeout}, {@code shutdownTimeoutMillis}).
     *
     * @return the timeout
     * @throws IllegalArgumentException unless it is between 1 and {@value #MAX_SHUTDOWN_TIMEOUT_MILLIS} milliseconds
     */
    public static long checkShutdownTimeoutMillis(long shutdownTimeoutMillis) {
        if (shutdownTimeoutMillis < 1 || shutdownTimeoutMillis > MAX_SHUTDOWN_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException(
                    "consumer.shutdown-timeout (shutdownTimeoutMillis) must be between 1 ms and "
                            + MAX_SHUTDOWN_TIMEOUT_MILLIS + " ms (5 minutes), was " + shutdownTimeoutMillis + " ms");
        }
        return shutdownTimeoutMillis;
    }

    /**
     * Whether the consumers start when the engine has been built (default). Set to {@code false} to start them
     * yourself with {@link #startConsumers(ProcessEngine)}, for example after the deployments.
     */
    public void setAutoStartConsumers(boolean autoStartConsumers) {
        this.autoStartConsumers = autoStartConsumers;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression beans {@value #PUT_RECORD_BEAN} and {@value #PUT_RECORDS_BEAN} through {@code
     * ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve beans from a
     * container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The registry with the connections; created on first use. Lock-free once created.
     *
     * @throws AwsKinesisException when the configuration is invalid (no connection, a malformed endpoint, ...) or the
     *     plugin is {@link #close() closed}
     */
    public AwsConnectionRegistry getRegistry() {
        if (registryReleased) {
            throw new AwsKinesisException("The Kinesis plugin is closed");
        }
        AwsConnectionRegistry current = registry;
        if (current != null) {
            return current;
        }
        synchronized (registryLock) {
            if (registryReleased) {
                throw new AwsKinesisException("The Kinesis plugin is closed");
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
        AwsConnectionRegistry created = getRegistry();
        if (!ownsRegistry && stringVariableLimitSet && stringVariableLimit != created.stringVariableLimit()) {
            throw new AwsKinesisException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + created.stringVariableLimit()
                    + "; set the limit on the registry (the AwsConnectionRegistry constructor) instead");
        }
        if (registerDelegateBeans) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the beans '{}' ({}) and '{}'"
                                + " ({}) there",
                        PUT_RECORD_BEAN,
                        KinesisPutRecordDelegate.class.getSimpleName(),
                        PUT_RECORDS_BEAN,
                        KinesisPutRecordsDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(PUT_RECORD_BEAN, new KinesisPutRecordDelegate(getRegistry()));
                beans.put(PUT_RECORDS_BEAN, new KinesisPutRecordsDelegate(getRegistry()));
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
     * Starts one {@link KinesisProcessConsumer} per subscription. Blocks while the subscriptions are checked and
     * started (up to a minute each against an unreachable endpoint) but never blocks publishes or {@link
     * #getRegistry()}.
     *
     * @param processEngine the engine whose runtime service the consumers use
     * @throws IllegalStateException when already started or the plugin is closed
     * @throws AwsKinesisException when a stream does not exist, the checkpoint store cannot be used or a connection is
     *     unknown, or when two subscriptions have the same name (see {@link #checkDistinct})
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Kinesis plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Kinesis consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Kinesis consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            AwsConnectionRegistry connectionRegistry = getRegistry();
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl engineConfiguration)) {
                throw new AwsKinesisException("The engine's configuration is a "
                        + processEngine
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName()
                        + ", not a ProcessEngineConfigurationImpl: the consumers cannot tell whether the engine can store"
                        + " a text over the string-variable-limit as a JSON object value");
            }
            checkDistinct(subscriptions);
            for (InboundSubscription subscription : subscriptions) {
                if (subscription.connection() != null && !connectionRegistry.hasConnection(subscription.connection())) {
                    throw new AwsKinesisException("Kinesis subscription '" + subscription.name()
                            + "' names the connection '" + subscription.connection() + "', which is not configured");
                }
                KinesisProcessConsumer consumer = KinesisProcessConsumer.create(
                        subscription,
                        connectionRegistry.connection(subscription.connection()),
                        processEngine.getRuntimeService(),
                        processEngine.getHistoryService(),
                        connectionRegistry.stringVariableLimit(),
                        engineConfiguration,
                        Duration.ofMillis(shutdownTimeoutMillis));
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The Kinesis consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Kinesis consumers were stopped while they started");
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
     * Refuses subscriptions that cannot run side by side, before any of them starts: two with the same name. The
     * checkpoints and shard leases of a subscription are keyed by its name and its stream, so two with one name would
     * share them and each would read only part of the records. Subscriptions with different names may read the same
     * stream: each gets every record.
     *
     * @throws AwsKinesisException naming the subscription
     */
    static void checkDistinct(List<InboundSubscription> subscriptions) {
        Map<String, InboundSubscription> byName = new HashMap<>();
        for (InboundSubscription subscription : subscriptions) {
            InboundSubscription sameName = byName.putIfAbsent(subscription.name(), subscription);
            if (sameName != null) {
                throw new AwsKinesisException("Two Kinesis subscriptions are named '" + subscription.name()
                        + "': subscription names must be unique, they key the checkpoints");
            }
        }
    }

    /**
     * Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. The consumers stop in
     * parallel, so stopping takes about one {@code shutdown-timeout}, not one per subscription.
     */
    public void stopConsumers() {
        List<KinesisProcessConsumer> stopping;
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
        for (KinesisProcessConsumer consumer : stopping) {
            Thread stopper = new Thread(
                    consumer::close,
                    "operaton-kinesis-stop-" + consumer.subscription().name());
            stopper.setDaemon(true);
            stopper.start();
            stoppers.add(stopper);
        }
        // each close() is bounded by the shutdown timeout plus 10 seconds for the client's stop; 5 more seconds of
        // margin
        long deadline = System.nanoTime()
                + Duration.ofMillis(shutdownTimeoutMillis).plusSeconds(15).toNanos();
        for (Thread stopper : stoppers) {
            try {
                stopper.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted while the Kinesis consumers stop; they go on stopping in the background");
                return;
            }
            if (stopper.isAlive()) {
                LOG.warn(
                        "A Kinesis consumer did not stop in time ({}); it goes on in the background",
                        stopper.getName());
            }
        }
    }

    /** The running consumers, for status and tests. */
    public List<KinesisProcessConsumer> getConsumers() {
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
