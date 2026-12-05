/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.connector.AmqpPublishConnector;
import io.github.kthoms.operaton.connector.amqp.connector.AmqpPublishDelegate;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpProcessConsumer;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpSubscription;
import io.github.kthoms.operaton.connector.amqp.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureMode;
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
 * Process engine plugin that configures the RabbitMQ integration of one engine: the named brokers, the
 * {@code amqp-publish} connector, the {@link AmqpPublishDelegate} and the inbound subscriptions.
 *
 * <pre>{@code
 * AmqpConnectorPlugin amqp = new AmqpConnectorPlugin();
 * amqp.setBrokers(Map.of("main", BrokerConfig.builder("main").host("localhost").build()));
 * amqp.setSubscriptions(List.of(AmqpSubscription.builder("payments")
 *     .queue("payment-requested").startProcess("payment-process").businessKey("$.paymentId").build()));
 * configuration.getProcessEnginePlugins().add(amqp);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${amqpPublish}"});
 * Spring applications get the same bean from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide
 * registry, so the {@code amqp-publish} connector uses the brokers of the <em>last</em> plugin that was started in
 * the JVM; use one plugin per JVM.
 *
 * <p>Connections open on first use (publish) or when the consumers start. Properties are plain setters for XML
 * configuration. The plugin must be {@link #close() closed} after the engine (the Spring Boot starter does so; a
 * plain engine has no hook for it). Thread-safe after configuration.
 */
public class AmqpConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "amqpPublish";

    private static final Logger LOG = LoggerFactory.getLogger(AmqpConnectorPlugin.class);

    private Map<String, BrokerConfig> brokerConfigs = Map.of();
    private String defaultBroker;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<AmqpSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = AmqpProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;

    private AmqpBrokers brokers;
    private AmqpPublishDelegate delegate;
    private final List<AmqpProcessConsumer> consumers = new ArrayList<>();

    /** The brokers by logical name; at least one is required. */
    public void setBrokers(Map<String, BrokerConfig> brokers) {
        this.brokerConfigs = new LinkedHashMap<>(brokers);
    }

    /** The broker used when a task or subscription names none; optional when exactly one broker is configured. */
    public void setDefaultBroker(String defaultBroker) {
        this.defaultBroker = defaultBroker;
    }

    /** What happens when an after-commit publish fails: {@code LOG} (default) or {@code THROW}. */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /** A custom handler for failed after-commit publishes; takes precedence over the mode. */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    public void setSubscriptions(List<AmqpSubscription> subscriptions) {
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
     * The named brokers; created on first use. No connection is opened yet.
     *
     * @throws IllegalArgumentException when no broker is configured or the default broker is invalid
     */
    public synchronized AmqpBrokers getBrokers() {
        if (brokers == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            brokers = new AmqpBrokers(brokerConfigs, defaultBroker, handler);
        }
        return brokers;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link AmqpPublishDelegate}. */
    public synchronized AmqpPublishDelegate getPublishDelegate() {
        if (delegate == null) {
            delegate = new AmqpPublishDelegate(getBrokers());
        }
        return delegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getBrokers();
        for (AmqpSubscription subscription : subscriptions) {
            getBrokers().get(subscription.broker()); // fails now for an unknown broker
        }
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        AmqpPublishDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(DELEGATE_BEAN, getPublishDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            ConnectorWiring.wire(getBrokers());
        } else {
            LOG.info(
                    "Operaton Connect is not on the class path: the {} connector is not available",
                    AmqpPublishConnector.ID);
        }
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link AmqpProcessConsumer} per subscription.
     *
     * @throws IllegalStateException when already started, or a queue is missing or conflicts
     * @throws io.github.kthoms.operaton.connector.amqp.broker.AmqpConnectionException when a broker is unreachable
     */
    public synchronized void startConsumers(ProcessEngine processEngine) {
        if (!consumers.isEmpty()) {
            throw new IllegalStateException("The AMQP consumers are already started");
        }
        try {
            for (AmqpSubscription subscription : subscriptions) {
                AmqpProcessConsumer consumer = AmqpProcessConsumer.create(
                        subscription,
                        getBrokers().get(subscription.broker()),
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
        consumers.forEach(AmqpProcessConsumer::close);
        consumers.clear();
    }

    /** The running consumers, for status and tests. */
    public synchronized List<AmqpProcessConsumer> getConsumers() {
        return List.copyOf(consumers);
    }

    /** Stops the consumers and closes the connections. */
    @Override
    public synchronized void close() {
        stopConsumers();
        if (brokers != null) {
            brokers.close();
            brokers = null;
            delegate = null;
        }
    }
}
