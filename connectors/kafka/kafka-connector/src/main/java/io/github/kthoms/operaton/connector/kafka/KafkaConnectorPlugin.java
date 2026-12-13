/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import io.github.kthoms.operaton.connector.kafka.connector.KafkaProduceDelegate;
import io.github.kthoms.operaton.connector.kafka.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.kafka.consumer.KafkaProcessConsumer;
import io.github.kthoms.operaton.connector.kafka.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.kafka.internal.LongText;
import io.github.kthoms.operaton.connector.kafka.producer.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.kafka.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.kafka.producer.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.kafka.producer.KafkaRecordSender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the Kafka integration of one engine: the producer, the {@code kafka-produce}
 * connector, the {@link KafkaProduceDelegate} and the inbound subscriptions.
 *
 * <pre>{@code
 * KafkaConnectorPlugin kafka = new KafkaConnectorPlugin();
 * kafka.setBootstrapServers("localhost:9092");
 * kafka.setSubscriptions(List.of(InboundSubscription.builder("orders")
 *     .topics("order-placed").startProcess("order-process").businessKey("$.orderId").build()));
 * configuration.getProcessEnginePlugins().add(kafka);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${kafkaProduce}"});
 * Spring applications get the same bean from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide
 * registry, so the {@code kafka-produce} connector uses the producer of the <em>last</em> plugin that was started in
 * the JVM; use one plugin per JVM or pass {@code bootstrapServers} per call.
 *
 * <p>Properties are plain setters for XML configuration. The plugin must be {@link #close() closed} after the engine
 * (the Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after configuration.
 */
public class KafkaConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "kafkaProduce";

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(KafkaConnectorPlugin.class);

    private String bootstrapServers;
    private Map<String, String> producerProperties = Map.of();
    private Map<String, String> consumerProperties = Map.of();
    private long sendTimeoutMillis = KafkaRecordSender.DEFAULT_TIMEOUT.toMillis();
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private List<InboundSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = KafkaProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean registerDelegateBean = true;

    // Locking: the sender is read on every publish (job threads, inbound handler threads), so reading it takes no lock
    // once it exists. senderLock only serialises its creation and release. lifecycleLock only guards the consumer list
    // and its flags and is never held while a consumer starts or stops: stopping waits for handler threads, and those
    // threads publish through getSender().
    private volatile KafkaRecordSender sender;
    private volatile KafkaProduceDelegate delegate;
    private final Object senderLock = new Object();
    private volatile boolean senderReleased;
    private final Object lifecycleLock = new Object();
    private final List<KafkaProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;

    /** {@code bootstrap.servers}; required. */
    public void setBootstrapServers(String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /** Further Kafka producer properties (serializers cannot be set). */
    public void setProducerProperties(Map<String, String> producerProperties) {
        this.producerProperties = Map.copyOf(producerProperties);
    }

    /** Further Kafka consumer properties, common to all subscriptions. */
    public void setConsumerProperties(Map<String, String> consumerProperties) {
        this.consumerProperties = Map.copyOf(consumerProperties);
    }

    /** How long an after-commit send waits for the acknowledgement, milliseconds; default 30000. */
    public void setSendTimeoutMillis(long sendTimeoutMillis) {
        this.sendTimeoutMillis = sendTimeoutMillis;
    }

    /**
     * The number of threads that send {@code AFTER_COMMIT} records, 1 to 256; default 1. The engine thread that
     * commits only hands the record over, so a broker that is down never holds an engine thread or database
     * connection. With more than one thread the order in which records of different transactions (or of one) reach
     * the broker is not defined; keep the default 1 where the order of the sends matters.
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /**
     * How many {@code AFTER_COMMIT} records may wait for a free sender thread, 1 to 1,000,000; default 1000. A full
     * queue is reported to the failure handler ({@link DeliveryFailureMode#THROW} throws to the committing caller).
     */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} sends, milliseconds, at most five
     * minutes; default 10 seconds. Records still unsent after that are logged at ERROR and passed to the failure
     * handler.
     */
    public void setAfterCommitShutdownTimeoutMillis(long millis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(millis);
    }

    /**
     * What happens when an after-commit send fails: {@code LOG} (default) or {@code THROW}. {@code THROW} only adds
     * that a record that cannot be queued (the sender queue is full or closed) is thrown to the caller of the engine
     * command; a failed send on a sender thread is logged in both modes.
     */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /**
     * A custom handler for failed after-commit sends; takes precedence over the mode. {@code onFailure} runs on a
     * sender thread and must not block for long; {@code onRejected} (by default {@code onFailure}) runs on the
     * committing thread.
     */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    public void setSubscriptions(List<InboundSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /**
     * The longest mapped text an inbound record stores as a string variable, 1 to 4000; a longer text is stored as a JSON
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

    /** How long stopping the consumers waits for the record in progress, milliseconds; default 15000. */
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
     * The producer; created on first use. Lock-free once created.
     *
     * @throws IllegalStateException when no bootstrap servers are configured or the plugin is {@link #close() closed}
     * @throws org.apache.kafka.common.KafkaException for an invalid producer configuration
     */
    public KafkaRecordSender getSender() {
        if (senderReleased) {
            throw new IllegalStateException("The Kafka plugin is closed");
        }
        KafkaRecordSender current = sender;
        if (current != null) {
            return current;
        }
        synchronized (senderLock) {
            if (senderReleased) {
                throw new IllegalStateException("The Kafka plugin is closed");
            }
            if (sender == null) {
                if (bootstrapServers == null || bootstrapServers.isBlank()) {
                    throw new IllegalStateException("Kafka connector: bootstrapServers is required");
                }
                Map<String, Object> config = new HashMap<>(producerProperties);
                config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
                DeliveryFailureHandler handler =
                        deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
                sender = new KafkaRecordSender(
                        config,
                        Duration.ofMillis(sendTimeoutMillis),
                        handler,
                        new AfterCommitDispatcher(
                                afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout));
            }
            return sender;
        }
    }

    /**
     * The delegate for {@code operaton:delegateExpression}; see {@link KafkaProduceDelegate}. Lock-free once created.
     *
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public KafkaProduceDelegate getProduceDelegate() {
        KafkaProduceDelegate current = delegate;
        if (current != null && !senderReleased) {
            return current;
        }
        synchronized (senderLock) {
            if (delegate == null) {
                delegate = new KafkaProduceDelegate(getSender());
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
                        KafkaProduceDelegate.class.getSimpleName());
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
            ConnectorWiring.wire(getSender());
        } else {
            LOG.info("Operaton Connect is not on the class path: the kafka-produce connector is not available");
        }
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link KafkaProcessConsumer} per subscription. Holds no plugin lock while a consumer starts, so
     * publishes and {@link #getSender()} are never blocked by it.
     *
     * @throws IllegalStateException when already started or starting, or the plugin is closed
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The Kafka plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The Kafka consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The Kafka consumers are already started");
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
            Map<String, Object> config = new HashMap<>(consumerProperties);
            config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
            for (InboundSubscription subscription : subscriptions) {
                KafkaProcessConsumer consumer = KafkaProcessConsumer.create(
                        subscription,
                        config,
                        processEngine.getRuntimeService(),
                        stringVariableLimit,
                        engineConfiguration,
                        getSender(),
                        Duration.ofMillis(shutdownTimeoutMillis));
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The Kafka consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The Kafka consumers were stopped while they started");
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
     * engine without a JSON serializer (Spin JSON), so the operator knows before the first long record arrives.
     */
    private void warnWithoutJsonSerializer(ProcessEngineConfigurationImpl configuration, int limit) {
        if (!subscriptions.isEmpty() && !LongText.hasJsonSerializer(configuration)) {
            LOG.warn(
                    "The Kafka plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a record whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, dead-lettered (on-poison dead-letter) or skipped (on-poison skip). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    limit);
        }
    }

    /** Stops the consumers gracefully; waits for the records in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<KafkaProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(KafkaProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<KafkaProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /** Stops the consumers and closes the producer. A closed plugin refuses new publishes. */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the producer while the consumers stop, so it is released afterwards
        stopConsumers();
        KafkaRecordSender toClose;
        synchronized (senderLock) {
            senderReleased = true;
            toClose = sender;
            sender = null;
            delegate = null;
        }
        if (toClose != null) {
            if (ConnectorWiring.available()) {
                ConnectorWiring.unwire(toClose);
            }
            toClose.close();
        }
    }
}
