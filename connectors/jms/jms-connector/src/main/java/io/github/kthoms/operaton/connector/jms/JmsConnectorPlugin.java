/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jms;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.broker.JmsBrokers;
import io.github.kthoms.operaton.connector.jms.connector.JmsRequestDelegate;
import io.github.kthoms.operaton.connector.jms.connector.JmsSendDelegate;
import io.github.kthoms.operaton.connector.jms.consumer.JmsProcessConsumer;
import io.github.kthoms.operaton.connector.jms.consumer.JmsSubscription;
import io.github.kthoms.operaton.connector.jms.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryFailureMode;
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
 * Process engine plugin that configures the JMS integration of one engine: the named brokers, the
 * {@code jms-send} and {@code jms-request} connectors, the {@link JmsSendDelegate} and {@link JmsRequestDelegate}
 * and the inbound subscriptions.
 *
 * <pre>{@code
 * JmsConnectorPlugin jms = new JmsConnectorPlugin();
 * jms.setBrokers(Map.of("main", BrokerConfig.builder("main", connectionFactory).build()));
 * jms.setSubscriptions(List.of(JmsSubscription.builder("payments")
 *     .queue("payment.requested").startProcess("payment-process").businessKey("$.paymentId").build()));
 * configuration.getProcessEnginePlugins().add(jms);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegates are registered as the expression beans {@value #SEND_DELEGATE_BEAN} and
 * {@value #REQUEST_DELEGATE_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()}
 * (use {@code operaton:delegateExpression="${jmsSend}"}); Spring applications get the same beans from the starter.
 * The Operaton Connect SPI keeps connectors in a JVM-wide registry, so the JMS connectors use the brokers of the <em>last</em> plugin that was started in
 * the JVM; use one plugin per JVM.
 *
 * <p>Connections open on first use (send) or when the consumers start. Properties are plain setters for XML
 * configuration. The plugin must be {@link #close() closed} after the engine (the Spring Boot starter does so; a
 * plain engine has no hook for it). Thread-safe after configuration.
 */
public class JmsConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the send delegate bean for {@code operaton:delegateExpression}. */
    public static final String SEND_DELEGATE_BEAN = "jmsSend";

    /** Name of the request/reply delegate bean for {@code operaton:delegateExpression}. */
    public static final String REQUEST_DELEGATE_BEAN = "jmsRequest";

    private static final Logger LOG = LoggerFactory.getLogger(JmsConnectorPlugin.class);

    private Map<String, BrokerConfig> brokerConfigs = Map.of();
    private String defaultBroker;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<JmsSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = JmsProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;

    private JmsBrokers brokers;
    private JmsSendDelegate sendDelegate;
    private JmsRequestDelegate requestDelegate;
    private final List<JmsProcessConsumer> consumers = new ArrayList<>();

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

    public void setSubscriptions(List<JmsSubscription> subscriptions) {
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
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #SEND_DELEGATE_BEAN} through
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
    public synchronized JmsBrokers getBrokers() {
        if (brokers == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            brokers = new JmsBrokers(brokerConfigs, defaultBroker, handler);
        }
        return brokers;
    }

    /** The send delegate for {@code operaton:delegateExpression}; see {@link JmsSendDelegate}. */
    public synchronized JmsSendDelegate getSendDelegate() {
        if (sendDelegate == null) {
            sendDelegate = new JmsSendDelegate(getBrokers());
        }
        return sendDelegate;
    }

    /** The request/reply delegate for {@code operaton:delegateExpression}; see {@link JmsRequestDelegate}. */
    public synchronized JmsRequestDelegate getRequestDelegate() {
        if (requestDelegate == null) {
            requestDelegate = new JmsRequestDelegate(getBrokers());
        }
        return requestDelegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getBrokers();
        for (JmsSubscription subscription : subscriptions) {
            getBrokers().get(subscription.broker()); // fails now for an unknown broker
        }
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the beans '{}' ({}) and '{}' ({}) there",
                        SEND_DELEGATE_BEAN,
                        JmsSendDelegate.class.getSimpleName(),
                        REQUEST_DELEGATE_BEAN,
                        JmsRequestDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(SEND_DELEGATE_BEAN, getSendDelegate());
                beans.put(REQUEST_DELEGATE_BEAN, getRequestDelegate());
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
                    "jms-send, jms-request");
        }
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link JmsProcessConsumer} per subscription.
     *
     * @throws IllegalStateException when already started or a consumer cannot be created
     * @throws io.github.kthoms.operaton.connector.jms.broker.JmsConnectionException when a broker is unreachable
     */
    public synchronized void startConsumers(ProcessEngine processEngine) {
        if (!consumers.isEmpty()) {
            throw new IllegalStateException("The JMS consumers are already started");
        }
        try {
            for (JmsSubscription subscription : subscriptions) {
                JmsProcessConsumer consumer = JmsProcessConsumer.create(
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
        consumers.forEach(JmsProcessConsumer::close);
        consumers.clear();
    }

    /** The running consumers, for status and tests. */
    public synchronized List<JmsProcessConsumer> getConsumers() {
        return List.copyOf(consumers);
    }

    /** Stops the consumers and closes the connections. */
    @Override
    public synchronized void close() {
        stopConsumers();
        if (brokers != null) {
            brokers.close();
            brokers = null;
            sendDelegate = null;
            requestDelegate = null;
        }
    }
}
