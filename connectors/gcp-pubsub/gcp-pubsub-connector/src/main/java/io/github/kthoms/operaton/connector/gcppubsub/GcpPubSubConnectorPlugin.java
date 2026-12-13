/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import io.github.kthoms.operaton.connector.gcppubsub.delegate.PubSubPublishDelegate;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.PubSubProcessConsumer;
import io.github.kthoms.operaton.connector.gcppubsub.internal.LongText;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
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
 * Process engine plugin that configures the Google Cloud Pub/Sub integration of one engine: the named connections for
 * the {@code pubsub-publish} connector and delegate, and the inbound subscriptions.
 *
 * <pre>{@code
 * GcpConnectionConfig gcp = new GcpConnectionConfig();
 * gcp.setProjectId("my-project");
 * GcpPubSubConnectorPlugin plugin = new GcpPubSubConnectorPlugin();
 * plugin.setConnections(Map.of("default", gcp));
 * plugin.setSubscriptions(List.of(InboundSubscription.builder("orders")
 *     .subscription("order-placed-engine").startProcess("order-process").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(plugin);   // with the ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The connector is registered through the Connect SPI and needs no plugin; it finds the connections of the engine
 * that runs the task through this plugin. The delegate is registered as the expression bean {@value
 * #PUBSUB_PUBLISH_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()}; Spring
 * applications get it from the starter.
 *
 * <p>Properties are plain setters for XML configuration. The plugin must be {@link #close() closed} after the engine
 * (the Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class GcpPubSubConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String PUBSUB_PUBLISH_BEAN = "pubsubPublish";

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = GcpConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(GcpPubSubConnectorPlugin.class);

    private Map<String, GcpConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<InboundSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = PubSubProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean registerDelegateBeans = true;

    // Locking: the registry is read on every publish (job threads, inbound handler threads), so reading it takes no
    // lock once it exists. registryLock only serialises its creation and release. lifecycleLock only guards the
    // consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads publish through getRegistry().
    private volatile GcpConnectionRegistry registry;
    private final Object registryLock = new Object();
    private final boolean ownsRegistry;
    private final Object lifecycleLock = new Object();
    private final List<PubSubProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;
    private volatile boolean registryReleased;

    public GcpPubSubConnectorPlugin() {
        this.ownsRegistry = true;
    }

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it and does not close it. */
    public GcpPubSubConnectorPlugin(GcpConnectionRegistry registry) {
        this.registry = registry;
        this.ownsRegistry = false;
    }

    /** The connections by name. */
    public void setConnections(Map<String, GcpConnectionConfig> connections) {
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

    public void setSubscriptions(List<InboundSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /** How long stopping the consumers waits for the message in progress, milliseconds; default 30000. */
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
     * @throws GcpPubSubException for a value outside 1 to 4000, or when the registry exists already (the plugin was given one, or
     *     the engine started): it carries the limit
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        int checked = LongText.checkLimit(stringVariableLimit);
        if (registry != null) {
            throw new GcpPubSubException(
                    "The string-variable-limit must be set before the plugin creates its registry (before the engine starts); the registry in use has the limit "
                            + registry.stringVariableLimit());
        }
        this.stringVariableLimit = checked;
    }

    /** The limit in force: the one of the registry when it exists, else the configured one. */
    public int getStringVariableLimit() {
        GcpConnectionRegistry current = registry;
        return current != null ? current.stringVariableLimit() : stringVariableLimit;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #PUBSUB_PUBLISH_BEAN} through {@code
     * ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve beans from a
     * container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The registry with the connections; created on first use. Lock-free once created.
     *
     * @throws GcpPubSubException when the configuration is invalid (no connection, a malformed endpoint, ...) or the
     *     plugin is {@link #close() closed}
     */
    public GcpConnectionRegistry getRegistry() {
        if (registryReleased) {
            throw new GcpPubSubException("The Pub/Sub plugin is closed");
        }
        GcpConnectionRegistry current = registry;
        if (current != null) {
            return current;
        }
        synchronized (registryLock) {
            if (registryReleased) {
                throw new GcpPubSubException("The Pub/Sub plugin is closed");
            }
            if (registry == null) {
                DeliveryFailureHandler handler =
                        deliveryFailureHandler != null ? deliveryFailureHandler : DeliveryFailureHandler.logging();
                registry = new GcpConnectionRegistry(connections, defaultConnection, handler, stringVariableLimit);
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
                        "The engine resolves expression beans from a Spring context: declare the bean '{}' ({}) there",
                        PUBSUB_PUBLISH_BEAN,
                        PubSubPublishDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(PUBSUB_PUBLISH_BEAN, new PubSubPublishDelegate(getRegistry()));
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
     * Starts one {@link PubSubProcessConsumer} per subscription. Blocks while the subscriptions are checked and
     * started (up to a minute each against an unreachable endpoint) but never blocks publishes or {@link
     * #getRegistry()}.
     *
     * @param processEngine the engine whose runtime service the consumers use
     * @throws IllegalStateException when already started or the plugin is closed
     * @throws GcpPubSubException when a subscription does not exist or a connection is unknown
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Pub/Sub plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Pub/Sub consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Pub/Sub consumers are already started");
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
            GcpConnectionRegistry connectionRegistry = getRegistry();
            int connectionLimit = connectionRegistry.stringVariableLimit();
            warnWithoutJsonSerializer(engineConfiguration, connectionLimit);
            for (InboundSubscription subscription : subscriptions) {
                PubSubProcessConsumer consumer = PubSubProcessConsumer.create(
                        subscription,
                        connectionRegistry.connection(subscription.connection()),
                        processEngine.getRuntimeService(),
                        connectionLimit,
                        engineConfiguration,
                        Duration.ofMillis(shutdownTimeoutMillis));
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The Pub/Sub consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Pub/Sub consumers were stopped while they started");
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
                    "The Pub/Sub plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a message whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, published to the dead-letter topic (on-poison dead-letter) or dropped (on-poison drop). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    limit);
        }
    }

    /** Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<PubSubProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(PubSubProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<PubSubProcessConsumer> getConsumers() {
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
        GcpConnectionRegistry toClose = null;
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
