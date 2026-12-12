/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.spring;

import io.github.kthoms.operaton.connector.amqp.AmqpConnectorPlugin;
import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.connector.AmqpPublishDelegate;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpSubscription;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Configures the AMQP connector when at least one broker is configured under
 * {@code operaton.extensions.connector.amqp.brokers.<name>}: the {@link AmqpConnectorPlugin} (a process engine
 * plugin, picked up by the Operaton starter), the {@code amqpPublish} delegate bean, the {@link AmqpBrokers} and a
 * lifecycle that starts the configured subscriptions' consumers after the context is complete.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(AmqpConnectorPlugin.class)
@Conditional(BrokersConfiguredCondition.class)
@EnableConfigurationProperties(AmqpConnectorProperties.class)
public class AmqpConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    AmqpConnectorPlugin amqpConnectorPlugin(AmqpConnectorProperties properties) {
        AmqpConnectorPlugin plugin = new AmqpConnectorPlugin();
        Map<String, BrokerConfig> brokers = new LinkedHashMap<>();
        properties.getBrokers().forEach((name, broker) -> brokers.put(name, broker.toConfig(name)));
        plugin.setBrokers(brokers);
        plugin.setDefaultBroker(properties.getDefaultBroker());
        plugin.setDeliveryFailureMode(properties.getPublisher().getFailureMode());
        plugin.setAfterCommitThreads(properties.getPublisher().getAfterCommit().getThreads());
        plugin.setAfterCommitQueueCapacity(
                properties.getPublisher().getAfterCommit().getQueueCapacity());
        plugin.setAfterCommitShutdownTimeoutMillis(
                properties.getPublisher().getAfterCommit().getShutdownTimeout().toMillis());
        plugin.setShutdownTimeoutMillis(
                properties.getConsumer().getShutdownTimeout().toMillis());
        List<AmqpSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(AmqpConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        // Spring resolves ${amqpPublish} from the context, and the lifecycle below starts the consumers
        plugin.setRegisterDelegateBean(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = AmqpConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = AmqpConnectorPlugin.DELEGATE_BEAN)
    AmqpPublishDelegate amqpPublish(AmqpConnectorPlugin plugin) {
        return plugin.getPublishDelegate();
    }

    /** The plugin owns and closes the brokers. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    AmqpBrokers amqpBrokers(AmqpConnectorPlugin plugin) {
        return plugin.getBrokers();
    }

    @Bean
    AmqpInboundLifecycle amqpInboundLifecycle(AmqpConnectorPlugin plugin, ProcessEngine processEngine) {
        return new AmqpInboundLifecycle(plugin, processEngine);
    }
}
