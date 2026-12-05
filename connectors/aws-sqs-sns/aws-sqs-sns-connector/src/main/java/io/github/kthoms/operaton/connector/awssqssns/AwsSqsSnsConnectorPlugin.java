/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import io.github.kthoms.operaton.connector.awssqssns.delegate.SnsPublishDelegate;
import io.github.kthoms.operaton.connector.awssqssns.delegate.SqsSendDelegate;
import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awssqssns.inbound.SqsProcessConsumer;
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

    private static final Logger LOG = LoggerFactory.getLogger(AwsSqsSnsConnectorPlugin.class);

    private Map<String, AwsConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<InboundSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = SqsProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBeans = true;

    private AwsConnectionRegistry registry;
    private final boolean ownsRegistry;
    private final List<SqsProcessConsumer> consumers = new ArrayList<>();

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

    /** What happens when an after-commit send fails: {@code LOG} (default) or {@code THROW}. */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /** A custom handler for failed after-commit sends; takes precedence over the mode. */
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
     * Whether {@code preInit} exposes the delegates as the expression beans {@value #SQS_SEND_BEAN} and {@value
     * #SNS_PUBLISH_BEAN} through {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false}
     * where expressions resolve beans from a container (Spring): setting a beans map there would hide the container's
     * beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The registry with the connections; created on first use.
     *
     * @throws AwsSqsSnsException when the configuration is invalid (no connection, a malformed endpoint, ...)
     */
    public synchronized AwsConnectionRegistry getRegistry() {
        if (registry == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            registry = new AwsConnectionRegistry(connections, defaultConnection, handler);
        }
        return registry;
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
     * Starts one {@link SqsProcessConsumer} per subscription.
     *
     * @param processEngine the engine whose runtime service the consumers use
     * @throws IllegalStateException when already started
     * @throws AwsSqsSnsException when a queue does not exist or an AWS connection is unknown
     */
    public synchronized void startConsumers(ProcessEngine processEngine) {
        if (!consumers.isEmpty()) {
            throw new IllegalStateException("The SQS consumers are already started");
        }
        AwsConnectionRegistry connectionRegistry = getRegistry();
        try {
            for (InboundSubscription subscription : subscriptions) {
                SqsProcessConsumer consumer = SqsProcessConsumer.create(
                        subscription,
                        connectionRegistry.connection(subscription.connection()),
                        processEngine.getRuntimeService(),
                        Duration.ofMillis(shutdownTimeoutMillis));
                consumers.add(consumer);
                consumer.start();
            }
        } catch (RuntimeException e) {
            stopConsumers();
            throw e;
        }
    }

    /** Stops the consumers gracefully. */
    public synchronized void stopConsumers() {
        consumers.forEach(SqsProcessConsumer::close);
        consumers.clear();
    }

    /** The running consumers, for status and tests. */
    public synchronized List<SqsProcessConsumer> getConsumers() {
        return List.copyOf(consumers);
    }

    /** Stops the consumers and, if this plugin created it, closes the registry and its AWS clients. */
    @Override
    public synchronized void close() {
        stopConsumers();
        if (registry != null && ownsRegistry) {
            registry.close();
            registry = null;
        }
    }
}
