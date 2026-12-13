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
package io.github.kthoms.operaton.connector.mqtt;

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.connector.MqttPublishDelegate;
import io.github.kthoms.operaton.connector.mqtt.consumer.DeadLetterLoops;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttProcessConsumer;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import io.github.kthoms.operaton.connector.mqtt.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.mqtt.internal.LongText;
import io.github.kthoms.operaton.connector.mqtt.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureMode;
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
 * Process engine plugin that configures the MQTT integration of one engine: the named brokers, the
 * {@code mqtt-publish} connector, the {@link MqttPublishDelegate} and the inbound subscriptions.
 *
 * <pre>{@code
 * MqttConnectorPlugin mqtt = new MqttConnectorPlugin();
 * mqtt.setBrokers(Map.of("main", BrokerConfig.builder("main", "broker.example.com").build()));
 * mqtt.setSubscriptions(List.of(MqttSubscription.builder("readings")
 *     .topicFilter("sensors/+/reading").startProcess("reading-process").businessKey("$.readingId").build()));
 * configuration.getProcessEnginePlugins().add(mqtt);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #PUBLISH_DELEGATE_BEAN} on engines that resolve beans
 * from {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${mqttPublish}"});
 * Spring applications get the same bean from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide
 * registry, so the MQTT connector uses the brokers of the <em>last</em> plugin that was started in the JVM; use one
 * plugin per JVM.
 *
 * <p>Connections open on first use (publish) or when the consumers start. Properties are plain setters for XML
 * configuration. The plugin must be {@link #close() closed} after the engine (the Spring Boot starter does so; a plain
 * engine has no hook for it). Thread-safe after configuration.
 */
public class MqttConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the publish delegate bean for {@code operaton:delegateExpression}. */
    public static final String PUBLISH_DELEGATE_BEAN = "mqttPublish";

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(MqttConnectorPlugin.class);

    private Map<String, BrokerConfig> brokerConfigs = Map.of();
    private String defaultBroker;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<MqttSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = MqttProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    // Locking: the brokers and the delegate are read on every publish (job threads, inbound handler threads), so
    // reading them takes no lock once they exist. brokersLock only serialises their creation, release and the
    // settings that feed them. lifecycleLock only guards the consumer list and its flags and is never held while a
    // consumer starts or stops: stopping waits for handler threads, and those threads publish through getBrokers().
    private volatile MqttBrokers brokers;
    private volatile MqttPublishDelegate publishDelegate;
    private final Object brokersLock = new Object();
    private final Object lifecycleLock = new Object();
    private final List<MqttProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;

    /** The brokers by logical name; at least one is required. */
    public void setBrokers(Map<String, BrokerConfig> brokers) {
        synchronized (brokersLock) {
            requireNotInitialised("brokers");
            this.brokerConfigs = new LinkedHashMap<>(brokers);
        }
    }

    /** The broker used when a task or subscription names none; optional when exactly one broker is configured. */
    public void setDefaultBroker(String defaultBroker) {
        synchronized (brokersLock) {
            requireNotInitialised("defaultBroker");
            this.defaultBroker = defaultBroker;
        }
    }

    /** What happens when an after-commit publish fails: {@code LOG} (default) or {@code THROW}. */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        synchronized (brokersLock) {
            requireNotInitialised("deliveryFailureMode");
            this.deliveryFailureMode = deliveryFailureMode;
        }
    }

    /** A custom handler for failed after-commit publishes; takes precedence over the mode. */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        synchronized (brokersLock) {
            requireNotInitialised("deliveryFailureHandler");
            this.deliveryFailureHandler = deliveryFailureHandler;
        }
    }

    /**
     * Threads that send {@code AFTER_COMMIT} messages (1-256, default 1, which keeps the commit order); the committing
     * engine thread only hands over.
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        synchronized (brokersLock) {
            requireNotInitialised("afterCommitThreads");
            this.afterCommitThreads = afterCommitThreads;
        }
    }

    /** How many {@code AFTER_COMMIT} messages may wait for a sender thread (1-1,000,000, default 1000). */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        synchronized (brokersLock) {
            requireNotInitialised("afterCommitQueueCapacity");
            this.afterCommitQueueCapacity = afterCommitQueueCapacity;
        }
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} sends, milliseconds (default 10000,
     * at most 5 minutes); messages still unsent after that are reported to the failure handler.
     */
    public void setAfterCommitShutdownTimeoutMillis(long afterCommitShutdownTimeoutMillis) {
        synchronized (brokersLock) {
            requireNotInitialised("afterCommitShutdownTimeoutMillis");
            this.afterCommitShutdownTimeout = Duration.ofMillis(afterCommitShutdownTimeoutMillis);
        }
    }

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text (a payload or JSON field an inbound
     * subscription maps to a variable) is stored as a JSON object value that reads back as the same {@code String},
     * which needs Spin JSON in the engine. Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. The publish delegate writes no text.
     *
     * @throws IllegalArgumentException for a value outside 1 to 4000, so the engine does not start
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setSubscriptions(List<MqttSubscription> subscriptions) {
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
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #PUBLISH_DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBean(boolean registerDelegateBean) {
        this.registerDelegateBean = registerDelegateBean;
    }

    /** The brokers are created once, so the settings that feed them cannot change afterwards: fail instead of ignoring. */
    private void requireNotInitialised(String setting) {
        // called with brokersLock held
        if (brokers != null) {
            throw new IllegalStateException(
                    "The MQTT brokers are already created: '%s' must be set before the plugin is initialised (or after close())"
                            .formatted(setting));
        }
    }

    /**
     * The named brokers; created on first use. No connection is opened yet. Lock-free once created.
     *
     * @throws IllegalArgumentException when no broker is configured or the default broker is invalid
     */
    public MqttBrokers getBrokers() {
        MqttBrokers current = brokers;
        if (current != null) {
            return current;
        }
        synchronized (brokersLock) {
            return brokersLocked();
        }
    }

    private MqttBrokers brokersLocked() {
        if (brokers == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            brokers = new MqttBrokers(
                    brokerConfigs,
                    defaultBroker,
                    handler,
                    new AfterCommitDispatcher(
                            afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout));
        }
        return brokers;
    }

    /** The publish delegate for {@code operaton:delegateExpression}; see {@link MqttPublishDelegate}. */
    public MqttPublishDelegate getPublishDelegate() {
        MqttPublishDelegate current = publishDelegate;
        if (current != null) {
            return current;
        }
        synchronized (brokersLock) {
            if (publishDelegate == null) {
                publishDelegate = new MqttPublishDelegate(brokersLocked());
            }
            return publishDelegate;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getBrokers();
        for (MqttSubscription subscription : subscriptions) {
            getBrokers().get(subscription.broker()); // fails now for an unknown broker
        }
        DeadLetterLoops.check(subscriptions, name -> getBrokers().get(name).name());
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the bean '{}' ({}) there",
                        PUBLISH_DELEGATE_BEAN,
                        MqttPublishDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(PUBLISH_DELEGATE_BEAN, getPublishDelegate());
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
            LOG.info("Operaton Connect is not on the class path: the {} connector is not available", "mqtt-publish");
        }
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link MqttProcessConsumer} per subscription. Blocks while the consumers connect and subscribe, but
     * never blocks publishes or {@link #getBrokers()}.
     *
     * @throws IllegalStateException when already started, the plugin is closing, or a consumer cannot be created
     * @throws io.github.kthoms.operaton.connector.mqtt.broker.MqttConnectionException when credentials are rejected or
     *     a subscription is refused
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The MQTT plugin is closing");
            }
            if (starting) {
                throw new IllegalStateException("The MQTT consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The MQTT consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl configuration)) {
                throw new IllegalStateException("The MQTT consumers need a ProcessEngineConfigurationImpl to store long"
                        + " texts, the engine has a "
                        + processEngine
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName());
            }
            warnWithoutJsonSerializer(configuration);
            MqttBrokers mqttBrokers = getBrokers();
            for (MqttSubscription subscription : subscriptions) {
                MqttProcessConsumer consumer = MqttProcessConsumer.create(
                        subscription,
                        mqttBrokers.get(subscription.broker()),
                        processEngine.getRuntimeService(),
                        Duration.ofMillis(shutdownTimeoutMillis),
                        stringVariableLimit,
                        configuration);
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The MQTT consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The MQTT consumers were stopped while they started");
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
                    "The MQTT plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a message whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, dead-lettered (on-poison dead-letter) or lost (on-poison discard). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    stringVariableLimit);
        }
    }

    /** Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<MqttProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(MqttProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<MqttProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /**
     * Stops the consumers, drains the after-commit sender threads (bounded by the after-commit shutdown timeout; a
     * message still unsent after that is reported to the failure handler) and closes the connections. Afterwards the {@code mqtt-publish} connector fails with "No MQTT
     * broker configured" and a delegate that was handed out fails with a "closed" error: nothing reconnects silently.
     * The plugin can be configured and initialised again after {@code close()}.
     */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        try {
            // in-flight handlers still need the brokers while the consumers stop, so they are released afterwards
            stopConsumers();
            MqttBrokers toClose;
            synchronized (brokersLock) {
                toClose = brokers;
                brokers = null;
                publishDelegate = null;
            }
            if (toClose != null) {
                if (ConnectorWiring.available()) {
                    ConnectorWiring.unwire(toClose);
                }
                toClose.close();
            }
        } finally {
            synchronized (lifecycleLock) {
                closing = false;
            }
        }
    }
}
