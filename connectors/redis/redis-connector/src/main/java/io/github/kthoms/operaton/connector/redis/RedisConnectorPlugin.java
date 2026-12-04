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
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.redis.internal.ConnectorWiring;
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

    private static final Logger LOG = LoggerFactory.getLogger(RedisConnectorPlugin.class);

    private Map<String, RedisConnectionConfig> connectionConfigs = Map.of();
    private String defaultConnection;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<StreamSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = RedisStreamConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;

    private RedisConnections connections;
    private RedisDelegate delegate;
    private final List<RedisStreamConsumer> consumers = new ArrayList<>();

    /** The connections by logical name; at least one is required. */
    public void setConnections(Map<String, RedisConnectionConfig> connections) {
        this.connectionConfigs = new LinkedHashMap<>(connections);
    }

    /** The connection used when a task or subscription names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /** What happens when an after-commit publish fails: {@code LOG} (default) or {@code THROW}. */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /** A custom handler for failed after-commit publishes; takes precedence over the mode. */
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
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBean(boolean registerDelegateBean) {
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The named connections; created on first use. No connection is opened yet.
     *
     * @throws IllegalArgumentException when no connection is configured or the default connection is invalid
     */
    public synchronized RedisConnections getConnections() {
        if (connections == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            connections = new RedisConnections(connectionConfigs, defaultConnection, handler);
        }
        return connections;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link RedisDelegate}. */
    public synchronized RedisDelegate getDelegate() {
        if (delegate == null) {
            delegate = new RedisDelegate(getConnections());
        }
        return delegate;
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
     * Starts one {@link RedisStreamConsumer} per subscription.
     *
     * @throws IllegalStateException when already started, or the consumer group does not exist and is not created
     * @throws io.github.kthoms.operaton.connector.redis.connection.RedisOperationException when a connection is unreachable
     */
    public synchronized void startConsumers(ProcessEngine processEngine) {
        if (!consumers.isEmpty()) {
            throw new IllegalStateException("The Redis consumers are already started");
        }
        try {
            for (StreamSubscription subscription : subscriptions) {
                RedisStreamConsumer consumer = RedisStreamConsumer.create(
                        subscription,
                        getConnections().get(subscription.connection()),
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
        consumers.forEach(RedisStreamConsumer::close);
        consumers.clear();
    }

    /** The running consumers, for status and tests. */
    public synchronized List<RedisStreamConsumer> getConsumers() {
        return List.copyOf(consumers);
    }

    /** Stops the consumers and closes the connections. */
    @Override
    public synchronized void close() {
        stopConsumers();
        if (connections != null) {
            connections.close();
            connections = null;
            delegate = null;
        }
    }
}
