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
import io.github.kthoms.operaton.connector.amqp.internal.LongText;
import io.github.kthoms.operaton.connector.amqp.publisher.AfterCommitDispatcher;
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

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(AmqpConnectorPlugin.class);

    private Map<String, BrokerConfig> brokerConfigs = Map.of();
    private String defaultBroker;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private List<AmqpSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = AmqpProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean registerDelegateBean = true;

    // Locking: the brokers are read on every publish (job threads, inbound handler threads), so reading them takes no
    // lock once they exist. brokersLock only serialises their creation and release. lifecycleLock only guards the
    // consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads publish through getBrokers().
    private volatile AmqpBrokers brokers;
    private volatile AmqpPublishDelegate delegate;
    private final Object brokersLock = new Object();
    private volatile boolean brokersReleased;
    private final Object lifecycleLock = new Object();
    private final List<AmqpProcessConsumer> consumers = new ArrayList<>();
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

    /**
     * The number of threads that publish {@code AFTER_COMMIT} messages, 1 to 256; default 1. The engine thread that
     * commits only hands the message over, so a broker that is down never holds an engine thread or database
     * connection. With more than one thread the order in which messages reach the broker is not defined; use 1 where
     * the order of the publishes matters.
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /**
     * How many {@code AFTER_COMMIT} messages may wait for a free sender thread, 1 to 1,000,000; default 1000. A full
     * queue is reported to the failure handler ({@link DeliveryFailureMode#THROW} throws to the committing caller).
     */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} publishes, milliseconds, at most five
     * minutes; default 10 seconds. Messages still unsent after that are logged at ERROR and passed to the failure
     * handler.
     */
    public void setAfterCommitShutdownTimeoutMillis(long millis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(millis);
    }

    /**
     * What happens when an after-commit publish fails: {@code LOG} (default) or {@code THROW}. {@code THROW} only adds
     * that a message that cannot be queued (the sender queue is full or closed) is thrown to the caller of the engine
     * command; a failed publish on a sender thread is logged in both modes.
     */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /**
     * A custom handler for failed after-commit publishes; takes precedence over the mode. {@code onFailure} runs on a
     * sender thread and must not block for long; {@code onRejected} (by default {@code onFailure}) runs on the
     * committing thread.
     */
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
     * The longest mapped text an inbound message stores as a string variable, 1 to 4000; a longer text is stored as a JSON
     * object value instead (it reads back as the same {@code String}; needs Spin JSON in the engine). Default 2000, the
     * width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000.
     *
     * @throws IllegalArgumentException for a value outside 1 to 4000
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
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
     * The named brokers; created on first use. No connection is opened yet. Lock-free once created.
     *
     * @throws IllegalArgumentException when no broker is configured or the default broker is invalid
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public AmqpBrokers getBrokers() {
        if (brokersReleased) {
            throw new IllegalStateException("The AMQP plugin is closed");
        }
        AmqpBrokers current = brokers;
        if (current != null) {
            return current;
        }
        synchronized (brokersLock) {
            if (brokersReleased) {
                throw new IllegalStateException("The AMQP plugin is closed");
            }
            if (brokers == null) {
                DeliveryFailureHandler handler =
                        deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
                brokers = new AmqpBrokers(
                        brokerConfigs,
                        defaultBroker,
                        handler,
                        new AfterCommitDispatcher(
                                afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout));
            }
            return brokers;
        }
    }

    /**
     * The delegate for {@code operaton:delegateExpression}; see {@link AmqpPublishDelegate}. Lock-free once created.
     *
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public AmqpPublishDelegate getPublishDelegate() {
        AmqpPublishDelegate current = delegate;
        if (current != null && !brokersReleased) {
            return current;
        }
        synchronized (brokersLock) {
            if (delegate == null) {
                delegate = new AmqpPublishDelegate(getBrokers());
            }
            return delegate;
        }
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
     * Starts one {@link AmqpProcessConsumer} per subscription. Blocks while the topology is declared and the
     * consumers start, but never blocks publishes or {@link #getBrokers()}.
     *
     * @throws IllegalStateException when already started or starting, the plugin is closed, or a queue is missing or
     *     conflicts
     * @throws io.github.kthoms.operaton.connector.amqp.broker.AmqpConnectionException when a broker is unreachable
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The AMQP plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The AMQP consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The AMQP consumers are already started");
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
            warnWithoutJsonSerializer(engineConfiguration, stringVariableLimit);
            for (AmqpSubscription subscription : subscriptions) {
                AmqpProcessConsumer consumer = AmqpProcessConsumer.create(
                        subscription,
                        getBrokers().get(subscription.broker()),
                        processEngine.getRuntimeService(),
                        stringVariableLimit,
                        engineConfiguration,
                        Duration.ofMillis(shutdownTimeoutMillis));
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The AMQP consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The AMQP consumers were stopped while they started");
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
                    "The AMQP plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a message whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, dead-lettered (on-poison dead-letter) or rejected (on-poison reject). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    limit);
        }
    }

    /** Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<AmqpProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(AmqpProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<AmqpProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /**
     * Stops the consumers, publishes the queued after-commit messages and closes the connections. A closed plugin
     * refuses new publishes.
     */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the brokers while the consumers stop, so they are released afterwards
        stopConsumers();
        AmqpBrokers toClose;
        synchronized (brokersLock) {
            brokersReleased = true;
            toClose = brokers;
            brokers = null;
            delegate = null;
        }
        if (toClose != null) {
            toClose.close();
        }
    }
}
