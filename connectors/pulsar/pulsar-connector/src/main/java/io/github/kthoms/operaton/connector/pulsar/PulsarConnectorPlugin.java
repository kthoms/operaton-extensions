/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import io.github.kthoms.operaton.connector.pulsar.connector.PulsarProduceDelegate;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.pulsar.consumer.PulsarProcessConsumer;
import io.github.kthoms.operaton.connector.pulsar.internal.ConnectorWiring;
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

    private PulsarMessageSender sender;
    private boolean wired;
    private PulsarProduceDelegate delegate;
    private final List<PulsarProcessConsumer> consumers = new ArrayList<>();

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
     * The sender (and with it the client); created on first use.
     *
     * @throws IllegalStateException when no service URL is configured
     * @throws IllegalArgumentException for an unknown client or producer property
     * @throws io.github.kthoms.operaton.connector.pulsar.producer.PulsarDeliveryException when the client cannot be
     *     created
     */
    public synchronized PulsarMessageSender getSender() {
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
                    handler);
        }
        return sender;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link PulsarProduceDelegate}. */
    public synchronized PulsarProduceDelegate getProduceDelegate() {
        if (delegate == null) {
            delegate = new PulsarProduceDelegate(getSender());
        }
        return delegate;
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
            ConnectorWiring.wire(getSender());
            synchronized (this) {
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
     * (see {@link PulsarProcessConsumer}); watch {@link #isHealthy()}.
     *
     * @throws IllegalStateException when already started
     */
    public synchronized void startConsumers(ProcessEngine processEngine) {
        if (!consumers.isEmpty()) {
            throw new IllegalStateException("The Pulsar consumers are already started");
        }
        PulsarMessageSender messageSender = getSender();
        try {
            for (InboundSubscription subscription : subscriptions) {
                PulsarProcessConsumer consumer = PulsarProcessConsumer.create(
                        subscription,
                        messageSender.client(),
                        processEngine.getRuntimeService(),
                        messageSender,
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
        consumers.forEach(PulsarProcessConsumer::close);
        consumers.clear();
    }

    /** The running consumers, for status and tests. */
    public synchronized List<PulsarProcessConsumer> getConsumers() {
        return List.copyOf(consumers);
    }

    /**
     * Whether every started consumer is healthy: its workers run and none is failing. {@code true} when no consumer
     * was started. A failing worker is also logged at ERROR on every attempt to recover.
     */
    public synchronized boolean isHealthy() {
        return consumers.stream().allMatch(PulsarProcessConsumer::isHealthy);
    }

    /** The current failures of all consumers' workers (empty when {@link #isHealthy()}). */
    public synchronized List<Throwable> getConsumerFailures() {
        List<Throwable> failures = new ArrayList<>();
        consumers.forEach(consumer -> failures.addAll(consumer.failures()));
        return failures;
    }

    /**
     * Stops the consumers, detaches the {@code pulsar-produce} connector from the sender (and closes the clients it
     * created for requests with their own {@code serviceUrl}), and closes the producers and the client.
     */
    @Override
    public synchronized void close() {
        stopConsumers();
        if (sender != null && wired) {
            ConnectorWiring.unwire(sender);
            wired = false;
        }
        if (sender != null) {
            sender.close();
            sender = null;
            delegate = null;
        }
    }
}
