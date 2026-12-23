/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import io.github.kthoms.operaton.connector.azureeventhubs.delegate.EventHubsSendDelegate;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.EventHubsProcessConsumer;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.DeliveryFailureHandler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the Azure Event Hubs integration of one engine: the named connections for the
 * {@code eventhubs-send} connector and delegate, and the inbound subscriptions.
 *
 * <pre>{@code
 * AzureConnectionConfig azure = new AzureConnectionConfig();
 * azure.setConnectionString(System.getenv("EVENTHUBS_CONNECTION_STRING"));
 * azure.setCheckpointConnectionString(System.getenv("CHECKPOINT_STORAGE_CONNECTION_STRING"));
 * AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
 * plugin.setConnections(Map.of("default", azure));
 * plugin.setSubscriptions(List.of(InboundSubscription.builder("orders")
 *     .eventHub("orders").startProcess("order-process").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(plugin);   // with the ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The connector is registered through the Connect SPI and needs no plugin; it finds the connections of the engine
 * that runs the task through this plugin. The delegate is registered as the expression bean {@value
 * #EVENTHUBS_SEND_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()}; Spring
 * applications get it from the starter.
 *
 * <p>Properties are plain setters for XML configuration. The plugin must be {@link #close() closed} after the engine
 * (the Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class AzureEventHubsConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String EVENTHUBS_SEND_BEAN = "eventHubsSend";

    private static final Logger LOG = LoggerFactory.getLogger(AzureEventHubsConnectorPlugin.class);

    private Map<String, AzureConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<InboundSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = EventHubsProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBeans = true;
    private int stringVariableLimit = AzureConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;

    // Locking: the registry is read on every publish (job threads, inbound handler threads), so reading it takes no
    // lock once it exists. registryLock only serialises its creation and release. lifecycleLock only guards the
    // consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads publish through getRegistry().
    private volatile AzureConnectionRegistry registry;
    private final Object registryLock = new Object();
    private final boolean ownsRegistry;
    private final Object lifecycleLock = new Object();
    private final List<EventHubsProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;
    private volatile boolean registryReleased;

    public AzureEventHubsConnectorPlugin() {
        this.ownsRegistry = true;
    }

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it and does not close it. */
    public AzureEventHubsConnectorPlugin(AzureConnectionRegistry registry) {
        this.registry = registry;
        this.ownsRegistry = false;
    }

    /** The connections by name. */
    public void setConnections(Map<String, AzureConnectionConfig> connections) {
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
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #EVENTHUBS_SEND_BEAN} through {@code
     * ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve beans from a
     * container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The registry with the connections; created on first use. Lock-free once created.
     *
     * @throws AzureEventHubsException when the configuration is invalid (no connection, a malformed endpoint, ...) or the
     *     plugin is {@link #close() closed}
     */
    public AzureConnectionRegistry getRegistry() {
        if (registryReleased) {
            throw new AzureEventHubsException("The Event Hubs plugin is closed");
        }
        AzureConnectionRegistry current = registry;
        if (current != null) {
            return current;
        }
        synchronized (registryLock) {
            if (registryReleased) {
                throw new AzureEventHubsException("The Event Hubs plugin is closed");
            }
            if (registry == null) {
                DeliveryFailureHandler handler =
                        deliveryFailureHandler != null ? deliveryFailureHandler : DeliveryFailureHandler.logging();
                registry = new AzureConnectionRegistry(connections, defaultConnection, handler, stringVariableLimit);
            }
            return registry;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        AzureConnectionRegistry created = getRegistry();
        if (!ownsRegistry && stringVariableLimitSet && stringVariableLimit != created.stringVariableLimit()) {
            throw new AzureEventHubsException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + created.stringVariableLimit()
                    + "; set the limit on the registry (the AzureConnectionRegistry constructor) instead");
        }
        if (registerDelegateBeans) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the bean '{}' ({}) there",
                        EVENTHUBS_SEND_BEAN,
                        EventHubsSendDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(EVENTHUBS_SEND_BEAN, new EventHubsSendDelegate(getRegistry()));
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
     * Starts one {@link EventHubsProcessConsumer} per subscription. Blocks while the subscriptions are checked and
     * started (up to a minute each against an unreachable endpoint) but never blocks publishes or {@link
     * #getRegistry()}.
     *
     * @param processEngine the engine whose runtime service the consumers use
     * @throws IllegalStateException when already started or the plugin is closed
     * @throws AzureEventHubsException when a subscription does not exist or a connection is unknown, when two
     *     subscriptions have the same name, or when two consume the same event hub and consumer group through the
     *     same connection and checkpoint container (see {@link #checkDistinct})
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Event Hubs plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Event Hubs consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Event Hubs consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            AzureConnectionRegistry connectionRegistry = getRegistry();
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl engineConfiguration)) {
                throw new AzureEventHubsException("The engine's configuration is a "
                        + processEngine
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName()
                        + ", not a ProcessEngineConfigurationImpl: the consumers cannot tell whether the engine can store"
                        + " a text over the string-variable-limit as a JSON object value");
            }
            checkDistinct(subscriptions, connectionRegistry);
            for (InboundSubscription subscription : subscriptions) {
                EventHubsProcessConsumer consumer = EventHubsProcessConsumer.create(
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
                                "The Event Hubs consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Event Hubs consumers were stopped while they started");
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
     * Refuses subscriptions that cannot run side by side, before any of them starts: two with the same name (logs,
     * thread names and status would mix them up), and two on the same connection, event hub, consumer group and
     * checkpoint container. The Event Hubs client balances the partitions of a consumer group between the processors
     * that share a checkpoint store, so two such subscriptions in one engine would split the partitions between them:
     * each event would reach only one of the two routes, silently. Event hub and consumer group names are compared
     * without case, as Event Hubs does.
     *
     * @throws AzureEventHubsException naming both subscriptions
     */
    static void checkDistinct(List<InboundSubscription> subscriptions, AzureConnectionRegistry registry) {
        Map<String, InboundSubscription> byName = new HashMap<>();
        Map<String, InboundSubscription> byPartitions = new HashMap<>();
        for (InboundSubscription subscription : subscriptions) {
            InboundSubscription sameName = byName.putIfAbsent(subscription.name(), subscription);
            if (sameName != null) {
                throw new AzureEventHubsException("Two Event Hubs subscriptions are named '" + subscription.name()
                        + "' (event hub '" + sameName.eventHub() + "' and event hub '" + subscription.eventHub()
                        + "'): subscription names must be unique");
            }
            AzureConnection connection = registry.connection(subscription.connection());
            String container = subscription.checkpointContainer() != null
                    ? subscription.checkpointContainer()
                    : connection.config().getCheckpointContainer();
            String key = connection.name() + "\n" + subscription.eventHub().toLowerCase(Locale.ROOT) + "\n"
                    + subscription.consumerGroup().toLowerCase(Locale.ROOT) + "\n" + container;
            InboundSubscription samePartitions = byPartitions.putIfAbsent(key, subscription);
            if (samePartitions != null) {
                throw new AzureEventHubsException("Event Hubs subscriptions '" + samePartitions.name() + "' and '"
                        + subscription.name() + "' both consume event hub '" + subscription.eventHub()
                        + "', consumer group '" + subscription.consumerGroup() + "' through connection '"
                        + connection.name() + "' with checkpoint container '" + container
                        + "': the Event Hubs client would split the partitions between them, so each would get only"
                        + " part of the events. Give each subscription its own consumer group");
            }
        }
    }

    /**
     * Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. The consumers stop in
     * parallel, so stopping takes about one {@code shutdown-timeout}, not one per subscription.
     */
    public void stopConsumers() {
        List<EventHubsProcessConsumer> stopping;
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
        for (EventHubsProcessConsumer consumer : stopping) {
            Thread stopper = new Thread(
                    consumer::close,
                    "operaton-eventhubs-stop-" + consumer.subscription().name());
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
                LOG.warn("Interrupted while the Event Hubs consumers stop; they go on stopping in the background");
                return;
            }
            if (stopper.isAlive()) {
                LOG.warn(
                        "An Event Hubs consumer did not stop in time ({}); it goes on in the background",
                        stopper.getName());
            }
        }
    }

    /** The running consumers, for status and tests. */
    public List<EventHubsProcessConsumer> getConsumers() {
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
        AzureConnectionRegistry toClose = null;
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
