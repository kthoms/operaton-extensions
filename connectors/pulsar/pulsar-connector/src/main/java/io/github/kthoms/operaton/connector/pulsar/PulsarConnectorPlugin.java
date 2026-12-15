/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import io.github.kthoms.operaton.connector.pulsar.connector.PulsarProduceDelegate;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.pulsar.consumer.PulsarProcessConsumer;
import io.github.kthoms.operaton.connector.pulsar.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.pulsar.internal.LongText;
import io.github.kthoms.operaton.connector.pulsar.producer.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the Pulsar integration of one engine: the client, the {@code pulsar-produce}
 * connector, the {@link PulsarProduceDelegate} and the inbound subscriptions.
 *
 * <pre>{@code
 * PulsarConnectorPlugin pulsar = new PulsarConnectorPlugin();
 * pulsar.setServiceUrl("pulsar://localhost:6650");
 * pulsar.setSubscriptions(List.of(InboundSubscription.builder("orders")
 *     .topics("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(pulsar);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${pulsarProduce}"});
 * Spring applications get the same bean from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide
 * registry, so the {@code pulsar-produce} connector uses the sender of the <em>last</em> plugin that was started in
 * the JVM; use one plugin per JVM or pass {@code serviceUrl} per call.
 *
 * <p>Properties are plain setters for XML configuration. The plugin must be {@link #close() closed} after the engine
 * (the Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class PulsarConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "pulsarProduce";

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(PulsarConnectorPlugin.class);

    private String serviceUrl;
    private String authToken;
    private Map<String, String> clientProperties = Map.of();
    private Map<String, String> producerProperties = Map.of();
    private long sendTimeoutMillis = PulsarMessageSender.DEFAULT_TIMEOUT.toMillis();
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<InboundSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = PulsarProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    // Locking: the sender is read on every send (job threads, inbound handler threads), so reading it takes no lock
    // once it exists. senderLock only serialises its creation, release and the wiring flag. lifecycleLock only guards
    // the consumer list and its flags and is never held while a consumer starts or stops: stopping waits for handler
    // threads, and those threads send through getSender().
    private volatile PulsarMessageSender sender;
    private boolean wired;
    private volatile PulsarProduceDelegate delegate;
    private final Object senderLock = new Object();
    private volatile boolean released;
    private final Object lifecycleLock = new Object();
    private final List<PulsarProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;

    /** The broker service URL ({@code pulsar://host:6650}, {@code pulsar+ssl://...}); required. */
    public void setServiceUrl(String serviceUrl) {
        this.serviceUrl = serviceUrl;
    }

    /** A JWT for token authentication; optional. Never logged. */
    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    /**
     * Further Pulsar client configuration: names of the fields of the client's configuration, for example
     * {@code tlsTrustCertsFilePath}, {@code authPluginClassName}, {@code authParams}, {@code operationTimeoutMs}.
     */
    public void setClientProperties(Map<String, String> clientProperties) {
        this.clientProperties = Map.copyOf(clientProperties);
    }

    /**
     * Further Pulsar producer configuration, for every producer: names of the fields of the producer's
     * configuration, for example {@code compressionType}, {@code batchingEnabled}.
     */
    public void setProducerProperties(Map<String, String> producerProperties) {
        this.producerProperties = Map.copyOf(producerProperties);
    }

    /** How long an after-commit send waits for the acknowledgement, milliseconds; default 30000. */
    public void setSendTimeoutMillis(long sendTimeoutMillis) {
        this.sendTimeoutMillis = sendTimeoutMillis;
    }

    /** What happens when an after-commit send fails: {@code LOG} (default) or {@code THROW}. */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /** A custom handler for failed after-commit sends; takes precedence over the mode. */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    /**
     * Threads that send {@code AFTER_COMMIT} messages (1-256, default 1, which keeps the commit order); the committing
     * engine thread only hands over.
     */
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
     * The longest text stored as a string variable, 1 to 4000; longer text (a payload or JSON field an inbound
     * subscription maps to a variable) is stored as a JSON object value that reads back as the same {@code String},
     * which needs Spin JSON in the engine. Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. Set it before the delegate is used.
     *
     * @throws IllegalArgumentException for a value outside 1 to 4000, so the engine does not start
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setSubscriptions(List<InboundSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /**
     * How long stopping the consumers waits for the message in progress, milliseconds; default 15000. The wait is at
     * least the send timeout plus five seconds when poison messages are dead-lettered, so that a dead-letter publish
     * in flight is not interrupted.
     */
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
     * The sender (and with it the client); created on first use. Lock-free once created.
     *
     * @throws IllegalStateException when no service URL is configured or the plugin is {@link #close() closed}
     * @throws IllegalArgumentException for an unknown client or producer property
     * @throws io.github.kthoms.operaton.connector.pulsar.producer.PulsarDeliveryException when the client cannot be
     *     created
     */
    public PulsarMessageSender getSender() {
        if (released) {
            throw new IllegalStateException("The Pulsar plugin is closed");
        }
        PulsarMessageSender current = sender;
        if (current != null) {
            return current;
        }
        synchronized (senderLock) {
            return senderLocked();
        }
    }

    private PulsarMessageSender senderLocked() {
        if (released) {
            throw new IllegalStateException("The Pulsar plugin is closed");
        }
        if (sender == null) {
            if (serviceUrl == null || serviceUrl.isBlank()) {
                throw new IllegalStateException("Pulsar connector: serviceUrl is required");
            }
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            sender = PulsarMessageSender.create(
                    serviceUrl,
                    authToken,
                    clientProperties,
                    producerProperties,
                    Duration.ofMillis(sendTimeoutMillis),
                    handler,
                    new AfterCommitDispatcher(
                            afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout));
        }
        return sender;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link PulsarProduceDelegate}. */
    public PulsarProduceDelegate getProduceDelegate() {
        PulsarProduceDelegate current = delegate;
        if (current != null && !released) {
            return current;
        }
        synchronized (senderLock) {
            if (delegate == null) {
                delegate = new PulsarProduceDelegate(senderLocked(), stringVariableLimit);
            }
            return delegate;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getSender();
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        PulsarProduceDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(DELEGATE_BEAN, getProduceDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            PulsarMessageSender messageSender = getSender();
            ConnectorWiring.wire(messageSender);
            synchronized (senderLock) {
                wired = true;
            }
        } else {
            LOG.info("Operaton Connect is not on the class path: the pulsar-produce connector is not available");
        }
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link PulsarProcessConsumer} per subscription. A worker that fails later keeps trying to recover
     * (see {@link PulsarProcessConsumer}); watch {@link #isHealthy()}. Blocks while the consumers subscribe, but never
     * blocks sends or {@link #getSender()}.
     *
     * @throws IllegalStateException when already started or the plugin is closed
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Pulsar plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Pulsar consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Pulsar consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl configuration)) {
                throw new IllegalStateException(
                        "The Pulsar consumers need a ProcessEngineConfigurationImpl to store long"
                                + " texts, the engine has a "
                                + processEngine
                                        .getProcessEngineConfiguration()
                                        .getClass()
                                        .getName());
            }
            warnWithoutJsonSerializer(configuration);
            PulsarMessageSender messageSender = getSender();
            for (InboundSubscription subscription : subscriptions) {
                PulsarProcessConsumer consumer = PulsarProcessConsumer.create(
                        subscription,
                        messageSender.client(),
                        processEngine.getRuntimeService(),
                        messageSender,
                        Duration.ofMillis(shutdownTimeoutMillis),
                        stringVariableLimit,
                        configuration);
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The Pulsar consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Pulsar consumers were stopped while they started");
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
                    "The Pulsar plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a message whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, dead-lettered (on-poison dead-letter) or lost (on-poison skip). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    stringVariableLimit);
        }
    }

    /** Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<PulsarProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(PulsarProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<PulsarProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /**
     * Whether every started consumer is healthy: its workers run and none is failing. {@code true} when no consumer
     * was started. A failing worker is also logged at ERROR on every attempt to recover.
     */
    public boolean isHealthy() {
        return getConsumers().stream().allMatch(PulsarProcessConsumer::isHealthy);
    }

    /** The current failures of all consumers' workers (empty when {@link #isHealthy()}). */
    public List<Throwable> getConsumerFailures() {
        List<Throwable> failures = new ArrayList<>();
        getConsumers().forEach(consumer -> failures.addAll(consumer.failures()));
        return failures;
    }

    /**
     * Stops the consumers, detaches the {@code pulsar-produce} connector from the sender (and closes the clients it
     * created for requests with their own {@code serviceUrl}), drains the after-commit sender threads (bounded by the
     * after-commit shutdown timeout) and closes the producers and the client. Sends after this fail loudly.
     */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the sender while the consumers stop, so it is released afterwards
        stopConsumers();
        PulsarMessageSender toClose;
        boolean unwire;
        synchronized (senderLock) {
            released = true;
            toClose = sender;
            unwire = wired;
            sender = null;
            delegate = null;
            wired = false;
        }
        if (toClose != null) {
            if (unwire) {
                ConnectorWiring.unwire(toClose);
            }
            toClose.close();
        }
    }
}
