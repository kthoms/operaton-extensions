/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.spring;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsConnectorPlugin;
import io.github.kthoms.operaton.connector.awssqssns.delegate.SnsPublishDelegate;
import io.github.kthoms.operaton.connector.awssqssns.delegate.SqsSendDelegate;
import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awssqssns.outbound.AfterCommitDispatcher;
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
 * Registers the AWS connections from {@code operaton.extensions.connector.aws-sqs-sns.*}, the engine plugin that hands
 * them to the connectors, the delegate beans {@code sqsSend} and {@code snsPublish} and a lifecycle that starts the
 * configured subscriptions' pollers after the context is complete. Active unless {@code enabled=false}; invalid
 * configuration (including no connection at all) stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(AwsSqsSnsConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.aws-sqs-sns", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(AwsSqsSnsConnectorProperties.class)
public class AwsSqsSnsConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    AwsConnectionRegistry awsConnectionRegistry(AwsSqsSnsConnectorProperties properties) {
        AwsSqsSnsConnectorProperties.AfterCommit afterCommit =
                properties.getDelivery().getAfterCommit();
        return new AwsConnectionRegistry(
                properties.getConnections(),
                properties.getDefaultConnection(),
                properties.getDelivery().getFailureMode().handler(),
                new AfterCommitDispatcher(
                        afterCommit.getThreads(), afterCommit.getQueueCapacity(), afterCommit.getShutdownTimeout()),
                properties.getStringVariableLimit());
    }

    /** The registry is owned (and closed) by its own bean; the plugin only closes what it started. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    AwsSqsSnsConnectorPlugin awsSqsSnsConnectorPlugin(
            AwsConnectionRegistry registry, AwsSqsSnsConnectorProperties properties) {
        AwsSqsSnsConnectorPlugin plugin = new AwsSqsSnsConnectorPlugin(registry);
        List<InboundSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(AwsSqsSnsConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        Duration shutdownTimeout = properties.getConsumer().getShutdownTimeout();
        plugin.setShutdownTimeoutMillis(shutdownTimeout.toMillis());
        // Spring resolves ${sqsSend} and ${snsPublish} from the context, and the lifecycle below starts the pollers
        plugin.setRegisterDelegateBeans(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = AwsSqsSnsConnectorPlugin.SQS_SEND_BEAN)
    @ConditionalOnMissingBean(name = AwsSqsSnsConnectorPlugin.SQS_SEND_BEAN)
    SqsSendDelegate sqsSend(AwsConnectionRegistry registry) {
        return new SqsSendDelegate(registry);
    }

    @Bean(name = AwsSqsSnsConnectorPlugin.SNS_PUBLISH_BEAN)
    @ConditionalOnMissingBean(name = AwsSqsSnsConnectorPlugin.SNS_PUBLISH_BEAN)
    SnsPublishDelegate snsPublish(AwsConnectionRegistry registry) {
        return new SnsPublishDelegate(registry);
    }

    @Bean
    AwsSqsSnsInboundLifecycle awsSqsSnsInboundLifecycle(AwsSqsSnsConnectorPlugin plugin, ProcessEngine processEngine) {
        return new AwsSqsSnsInboundLifecycle(plugin, processEngine);
    }
}
