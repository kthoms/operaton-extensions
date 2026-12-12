/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.spring;

import io.github.kthoms.operaton.connector.pulsar.PulsarConnectorPlugin;
import io.github.kthoms.operaton.connector.pulsar.connector.PulsarProduceDelegate;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.time.Duration;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the Apache Pulsar connector when {@code operaton.extensions.connector.pulsar.service-url} is set: the
 * {@link PulsarConnectorPlugin} (a process engine plugin, picked up by the Operaton starter), the
 * {@code pulsarProduce} delegate bean, the {@link PulsarMessageSender} and a lifecycle that starts the configured
 * subscriptions' consumers after the context is complete.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(PulsarConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.pulsar", name = "service-url")
@EnableConfigurationProperties(PulsarConnectorProperties.class)
public class PulsarConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    PulsarConnectorPlugin pulsarConnectorPlugin(PulsarConnectorProperties properties) {
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();
        plugin.setServiceUrl(properties.getServiceUrl());
        plugin.setAuthToken(properties.getAuthToken());
        plugin.setClientProperties(properties.getClient().getProperties());
        plugin.setProducerProperties(properties.getProducer().getProperties());
        plugin.setSendTimeoutMillis(properties.getProducer().getSendTimeout().toMillis());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        plugin.setDeliveryFailureMode(properties.getProducer().getFailureMode());
        plugin.setAfterCommitThreads(properties.getProducer().getThreads());
        plugin.setAfterCommitQueueCapacity(properties.getProducer().getQueueCapacity());
        plugin.setAfterCommitShutdownTimeoutMillis(
                properties.getProducer().getShutdownTimeout().toMillis());
        Duration shutdownTimeout = properties.getConsumer().getShutdownTimeout();
        plugin.setShutdownTimeoutMillis(shutdownTimeout.toMillis());
        List<InboundSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(PulsarConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        // Spring resolves ${pulsarProduce} from the context, and the lifecycle below starts the consumers
        plugin.setRegisterDelegateBean(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = PulsarConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = PulsarConnectorPlugin.DELEGATE_BEAN)
    PulsarProduceDelegate pulsarProduce(PulsarConnectorPlugin plugin) {
        return plugin.getProduceDelegate();
    }

    /** The plugin owns and closes the producers and the client. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    PulsarMessageSender pulsarMessageSender(PulsarConnectorPlugin plugin) {
        return plugin.getSender();
    }

    @Bean
    PulsarInboundLifecycle pulsarInboundLifecycle(PulsarConnectorPlugin plugin, ProcessEngine processEngine) {
        return new PulsarInboundLifecycle(plugin, processEngine);
    }
}
