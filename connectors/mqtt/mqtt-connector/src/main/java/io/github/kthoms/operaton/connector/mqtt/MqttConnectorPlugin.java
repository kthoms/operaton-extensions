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

    private static final Logger LOG = LoggerFactory.getLogger(MqttConnectorPlugin.class);

    private Map<String, BrokerConfig> brokerConfigs = Map.of();
    private String defaultBroker;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<MqttSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = MqttProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;

    private MqttBrokers brokers;
    private MqttPublishDelegate publishDelegate;
    private final List<MqttProcessConsumer> consumers = new ArrayList<>();

    /** The brokers by logical name; at least one is required. */
    public synchronized void setBrokers(Map<String, BrokerConfig> brokers) {
        requireNotInitialised("brokers");
        this.brokerConfigs = new LinkedHashMap<>(brokers);
    }

    /** The broker used when a task or subscription names none; optional when exactly one broker is configured. */
    public synchronized void setDefaultBroker(String defaultBroker) {
        requireNotInitialised("defaultBroker");
        this.defaultBroker = defaultBroker;
    }

    /** What happens when an after-commit publish fails: {@code LOG} (default) or {@code THROW}. */
    public synchronized void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        requireNotInitialised("deliveryFailureMode");
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /** A custom handler for failed after-commit publishes; takes precedence over the mode. */
    public synchronized void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        requireNotInitialised("deliveryFailureHandler");
        this.deliveryFailureHandler = deliveryFailureHandler;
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
        if (brokers != null) {
            throw new IllegalStateException(
                    "The MQTT brokers are already created: '%s' must be set before the plugin is initialised (or after close())"
                            .formatted(setting));
        }
    }

    /**
     * The named brokers; created on first use. No connection is opened yet.
     *
     * @throws IllegalArgumentException when no broker is configured or the default broker is invalid
     */
    public synchronized MqttBrokers getBrokers() {
        if (brokers == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            brokers = new MqttBrokers(brokerConfigs, defaultBroker, handler);
        }
        return brokers;
    }

    /** The publish delegate for {@code operaton:delegateExpression}; see {@link MqttPublishDelegate}. */
    public synchronized MqttPublishDelegate getPublishDelegate() {
        if (publishDelegate == null) {
            publishDelegate = new MqttPublishDelegate(getBrokers());
        }
        return publishDelegate;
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
     * Starts one {@link MqttProcessConsumer} per subscription.
     *
     * @throws IllegalStateException when already started
     * @throws io.github.kthoms.operaton.connector.mqtt.broker.MqttConnectionException when credentials are rejected or
     *     a subscription is refused
     */
    public synchronized void startConsumers(ProcessEngine processEngine) {
        if (!consumers.isEmpty()) {
            throw new IllegalStateException("The MQTT consumers are already started");
        }
        try {
            for (MqttSubscription subscription : subscriptions) {
                MqttProcessConsumer consumer = MqttProcessConsumer.create(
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
        consumers.forEach(MqttProcessConsumer::close);
        consumers.clear();
    }

    /** The running consumers, for status and tests. */
    public synchronized List<MqttProcessConsumer> getConsumers() {
        return List.copyOf(consumers);
    }

    /**
     * Stops the consumers and closes the connections. Afterwards the {@code mqtt-publish} connector fails with "No MQTT
     * broker configured" and a delegate that was handed out fails with a "closed" error: nothing reconnects silently.
     */
    @Override
    public synchronized void close() {
        stopConsumers();
        if (brokers != null) {
            if (ConnectorWiring.available()) {
                ConnectorWiring.unwire(brokers);
            }
            brokers.close();
            brokers = null;
            publishDelegate = null;
        }
    }
}
