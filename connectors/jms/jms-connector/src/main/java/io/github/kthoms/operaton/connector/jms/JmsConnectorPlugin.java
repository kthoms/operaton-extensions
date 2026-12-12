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
import io.github.kthoms.operaton.connector.jms.internal.LongText;
import io.github.kthoms.operaton.connector.jms.publisher.AfterCommitDispatcher;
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

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(JmsConnectorPlugin.class);

    private Map<String, BrokerConfig> brokerConfigs = Map.of();
    private String defaultBroker;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<JmsSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = JmsProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    // Locking: the brokers and the delegates are read on every send (job threads, inbound handler threads), so reading
    // them takes no lock once they exist. brokersLock only serialises their creation and release. lifecycleLock only
    // guards the consumer list and its flags and is never held while a consumer starts or stops: stopping waits for
    // handler threads, and those threads send through getBrokers().
    private volatile JmsBrokers brokers;
    private volatile JmsSendDelegate sendDelegate;
    private volatile JmsRequestDelegate requestDelegate;
    private final Object brokersLock = new Object();
    private volatile boolean released;
    private final Object lifecycleLock = new Object();
    private final List<JmsProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;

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

    /** Threads that send {@code AFTER_COMMIT} messages (1-256, default 4); the committing engine thread only hands over. */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /** How many {@code AFTER_COMMIT} messages may wait for a sender thread (1-1,000,000, default 1000). */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} sends, milliseconds (default 10000,
     * at most 5 minutes); messages still unsent after that are reported to the failure handler.
     */
    public void setAfterCommitShutdownTimeoutMillis(long afterCommitShutdownTimeoutMillis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(afterCommitShutdownTimeoutMillis);
    }

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text (a reply body of the request delegate, a
     * message body or JSON field an inbound subscription maps to a variable) is stored as a JSON object value that
     * reads back as the same {@code String}, which needs Spin JSON in the engine. Default 2000, the width of the
     * engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. Set it before
     * the delegates are used.
     *
     * @throws IllegalArgumentException for a value outside 1 to 4000, so the engine does not start
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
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
     * The named brokers; created on first use. No connection is opened yet. Lock-free once created.
     *
     * @throws IllegalArgumentException when no broker is configured or the default broker is invalid
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public JmsBrokers getBrokers() {
        if (released) {
            throw new IllegalStateException("The JMS plugin is closed");
        }
        JmsBrokers current = brokers;
        if (current != null) {
            return current;
        }
        synchronized (brokersLock) {
            return brokersLocked();
        }
    }

    private JmsBrokers brokersLocked() {
        if (released) {
            throw new IllegalStateException("The JMS plugin is closed");
        }
        if (brokers == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            brokers = new JmsBrokers(
                    brokerConfigs,
                    defaultBroker,
                    handler,
                    new AfterCommitDispatcher(
                            afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout));
        }
        return brokers;
    }

    /** The send delegate for {@code operaton:delegateExpression}; see {@link JmsSendDelegate}. */
    public JmsSendDelegate getSendDelegate() {
        JmsSendDelegate current = sendDelegate;
        if (current != null && !released) {
            return current;
        }
        synchronized (brokersLock) {
            if (sendDelegate == null) {
                sendDelegate = new JmsSendDelegate(brokersLocked());
            }
            return sendDelegate;
        }
    }

    /** The request/reply delegate for {@code operaton:delegateExpression}; see {@link JmsRequestDelegate}. */
    public JmsRequestDelegate getRequestDelegate() {
        JmsRequestDelegate current = requestDelegate;
        if (current != null && !released) {
            return current;
        }
        synchronized (brokersLock) {
            if (requestDelegate == null) {
                requestDelegate = new JmsRequestDelegate(brokersLocked(), stringVariableLimit);
            }
            return requestDelegate;
        }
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
     * Starts one {@link JmsProcessConsumer} per subscription. Blocks while the consumers connect, but never blocks
     * sends or {@link #getBrokers()}.
     *
     * @throws IllegalStateException when already started, the plugin is closed, or a consumer cannot be created
     * @throws io.github.kthoms.operaton.connector.jms.broker.JmsConnectionException when a broker rejects the
     *     credentials
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The JMS plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The JMS consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The JMS consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl configuration)) {
                throw new IllegalStateException("The JMS consumers need a ProcessEngineConfigurationImpl to store long"
                        + " texts, the engine has a "
                        + processEngine
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName());
            }
            warnWithoutJsonSerializer(configuration);
            JmsBrokers jmsBrokers = getBrokers();
            for (JmsSubscription subscription : subscriptions) {
                JmsProcessConsumer consumer = JmsProcessConsumer.create(
                        subscription,
                        jmsBrokers.get(subscription.broker()),
                        processEngine.getRuntimeService(),
                        Duration.ofMillis(shutdownTimeoutMillis),
                        stringVariableLimit,
                        configuration);
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The JMS consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The JMS consumers were stopped while they started");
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
    private void warnWithoutJsonSerializer(ProcessEngineConfigurationImpl configuration) {
        if (!subscriptions.isEmpty() && !LongText.hasJsonSerializer(configuration)) {
            LOG.warn(
                    "The JMS plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a message whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, dead-lettered (on-poison dead-letter) or rejected for the broker to redeliver (on-poison reject). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    stringVariableLimit);
        }
    }

    /** Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<JmsProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(JmsProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<JmsProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /**
     * Stops the consumers, then drains the after-commit sender threads (bounded by the after-commit shutdown timeout)
     * and closes the connections. Sends after this fail loudly.
     */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the brokers while the consumers stop, so they are released afterwards
        stopConsumers();
        JmsBrokers toClose;
        synchronized (brokersLock) {
            released = true;
            toClose = brokers;
            brokers = null;
            sendDelegate = null;
            requestDelegate = null;
        }
        if (toClose != null) {
            toClose.close();
        }
    }
}
