/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import io.github.kthoms.operaton.connector.azureservicebus.delegate.ServiceBusSendDelegate;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.ServiceBusProcessConsumer;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler;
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
 * Process engine plugin that configures the Azure Service Bus integration of one engine: the named connections for the
 * {@code servicebus-send} connector and delegate, and the inbound subscriptions.
 *
 * <pre>{@code
 * AzureConnectionConfig azure = new AzureConnectionConfig();
 * azure.setConnectionString(System.getenv("SERVICEBUS_CONNECTION_STRING"));
 * AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin();
 * plugin.setConnections(Map.of("default", azure));
 * plugin.setSubscriptions(List.of(InboundSubscription.builder("orders")
 *     .queue("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(plugin);   // with the ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The connector is registered through the Connect SPI and needs no plugin; it finds the connections of the engine
 * that runs the task through this plugin. The delegate is registered as the expression bean {@value
 * #SERVICEBUS_SEND_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()}; Spring
 * applications get it from the starter.
 *
 * <p>Properties are plain setters for XML configuration. The plugin must be {@link #close() closed} after the engine
 * (the Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class AzureServiceBusConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String SERVICEBUS_SEND_BEAN = "serviceBusSend";

    private static final Logger LOG = LoggerFactory.getLogger(AzureServiceBusConnectorPlugin.class);

    private Map<String, AzureConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<InboundSubscription> subscriptions = List.of();
    private Duration shutdownTimeout = ServiceBusProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT;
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
    private final List<ServiceBusProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;
    private volatile boolean registryReleased;

    public AzureServiceBusConnectorPlugin() {
        this.ownsRegistry = true;
    }

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it and does not close it. */
    public AzureServiceBusConnectorPlugin(AzureConnectionRegistry registry) {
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

    /**
     * How long stopping the consumers waits for the message in progress; 1 millisecond to 10 minutes, default 30
     * seconds. A value outside that range (or null) is refused at once, see {@link
     * ServiceBusProcessConsumer#checkShutdownTimeout(Duration)}.
     */
    public void setShutdownTimeout(Duration shutdownTimeout) {
        this.shutdownTimeout = ServiceBusProcessConsumer.checkShutdownTimeout(shutdownTimeout);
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
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #SERVICEBUS_SEND_BEAN} through {@code
     * ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve beans from a
     * container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The registry with the connections; created on first use. Lock-free once created.
     *
     * @throws AzureServiceBusException when the configuration is invalid (no connection, a malformed endpoint, ...) or the
     *     plugin is {@link #close() closed}
     */
    public AzureConnectionRegistry getRegistry() {
        if (registryReleased) {
            throw new AzureServiceBusException("The Service Bus plugin is closed");
        }
        AzureConnectionRegistry current = registry;
        if (current != null) {
            return current;
        }
        synchronized (registryLock) {
            if (registryReleased) {
                throw new AzureServiceBusException("The Service Bus plugin is closed");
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
            throw new AzureServiceBusException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + created.stringVariableLimit()
                    + "; set the limit on the registry (the AzureConnectionRegistry constructor) instead");
        }
        if (registerDelegateBeans) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the bean '{}' ({}) there",
                        SERVICEBUS_SEND_BEAN,
                        ServiceBusSendDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(SERVICEBUS_SEND_BEAN, new ServiceBusSendDelegate(getRegistry()));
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
     * Starts one {@link ServiceBusProcessConsumer} per subscription. Blocks while the subscriptions are checked and
     * started (up to a minute each against an unreachable endpoint) but never blocks publishes or {@link
     * #getRegistry()}.
     *
     * @param processEngine the engine whose runtime service the consumers use
     * @throws IllegalStateException when already started or the plugin is closed
     * @throws AzureServiceBusException when a subscription does not exist or a connection is unknown
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Service Bus plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Service Bus consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Service Bus consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            AzureConnectionRegistry connectionRegistry = getRegistry();
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl engineConfiguration)) {
                throw new AzureServiceBusException("The engine's configuration is a "
                        + processEngine
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName()
                        + ", not a ProcessEngineConfigurationImpl: the consumers cannot tell whether the engine can store"
                        + " a text over the string-variable-limit as a JSON object value");
            }
            for (InboundSubscription subscription : subscriptions) {
                ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                        subscription,
                        connectionRegistry.connection(subscription.connection()),
                        processEngine.getRuntimeService(),
                        connectionRegistry.stringVariableLimit(),
                        engineConfiguration,
                        shutdownTimeout);
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The Service Bus consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Service Bus consumers were stopped while they started");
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
     * Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. The consumers stop in
     * parallel, so stopping takes about one {@code shutdown-timeout}, not one per subscription.
     */
    public void stopConsumers() {
        List<ServiceBusProcessConsumer> stopping;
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
        for (ServiceBusProcessConsumer consumer : stopping) {
            Thread stopper = new Thread(
                    consumer::close,
                    "operaton-servicebus-stop-" + consumer.subscription().name());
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
                LOG.warn("Interrupted while the Service Bus consumers stop; they go on stopping in the background");
                return;
            }
            if (stopper.isAlive()) {
                LOG.warn(
                        "A Service Bus consumer did not stop in time ({}); it goes on in the background",
                        stopper.getName());
            }
        }
    }

    /** The running consumers, for status and tests. */
    public List<ServiceBusProcessConsumer> getConsumers() {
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
