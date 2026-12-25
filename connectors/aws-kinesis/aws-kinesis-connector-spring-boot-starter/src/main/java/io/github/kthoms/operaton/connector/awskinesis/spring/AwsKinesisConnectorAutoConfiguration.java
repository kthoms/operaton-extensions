/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.spring;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisConnectorPlugin;
import io.github.kthoms.operaton.connector.awskinesis.delegate.KinesisPutRecordDelegate;
import io.github.kthoms.operaton.connector.awskinesis.delegate.KinesisPutRecordsDelegate;
import io.github.kthoms.operaton.connector.awskinesis.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awskinesis.outbound.AfterCommitDispatcher;
import java.time.Duration;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the AWS connections from {@code operaton.extensions.connector.aws-kinesis.*}, the engine plugin that hands
 * them to the connectors, the delegate beans {@code kinesisPutRecord} and {@code kinesisPutRecords} and, when the
 * context has a {@link ProcessEngine}, a lifecycle that starts the configured subscriptions' consumers after the
 * context is complete. Active unless {@code enabled=false}; invalid configuration (including no connection at all)
 * stops the application at startup.
 *
 * <p>Ordered after the Operaton starter's auto-configuration, so that its {@code ProcessEngine} bean definition exists
 * when {@code @ConditionalOnBean(ProcessEngine.class)} is evaluated; the plugin bean itself is collected by that starter
 * like every {@code ProcessEnginePlugin} bean, whatever the order.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(AwsKinesisConnectorPlugin.class)
@ConditionalOnProperty(prefix = AwsKinesisConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(AwsKinesisConnectorProperties.class)
public class AwsKinesisConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    AwsConnectionRegistry awsConnectionRegistry(AwsKinesisConnectorProperties properties) {
        AwsKinesisConnectorProperties.AfterCommit afterCommit =
                properties.getDelivery().getAfterCommit();
        return new AwsConnectionRegistry(
                properties.getConnections(),
                properties.getDefaultConnection(),
                properties.getDelivery().getFailureMode().handler(),
                new AfterCommitDispatcher(
                        afterCommit.getThreads(), afterCommit.getQueueCapacity(), afterCommit.getShutdownTimeout()),
                properties.getStringVariableLimit());
    }

    /**
     * The engine plugin; a bean of the application's own replaces it. The registry is owned (and closed) by its own
     * bean; the plugin only closes what it started.
     */
    // destroyMethod "": Spring would otherwise infer and call close() on the plugin; the plugin only stops what it
    // started, and the registry bean (destroyMethod "close") owns the AWS clients
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    AwsKinesisConnectorPlugin awsKinesisConnectorPlugin(
            AwsConnectionRegistry registry, AwsKinesisConnectorProperties properties) {
        AwsKinesisConnectorPlugin plugin = new AwsKinesisConnectorPlugin(registry);
        List<InboundSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(AwsKinesisConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        Duration shutdownTimeout = properties.getConsumer().getShutdownTimeout();
        // checked on the Duration first: toMillis() of a huge Duration overflows, and null has no millis
        if (shutdownTimeout == null
                || shutdownTimeout.isNegative()
                || shutdownTimeout.isZero()
                || shutdownTimeout.compareTo(Duration.ofMillis(AwsKinesisConnectorPlugin.MAX_SHUTDOWN_TIMEOUT_MILLIS))
                        > 0) {
            throw new IllegalArgumentException(AwsKinesisConnectorProperties.PREFIX
                    + ".consumer.shutdown-timeout must be between 1ms and 5m, was " + shutdownTimeout);
        }
        plugin.setShutdownTimeoutMillis(shutdownTimeout.toMillis());
        // Spring resolves ${kinesisPutRecord} from the context, and the lifecycle below starts the consumers
        plugin.setRegisterDelegateBeans(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = AwsKinesisConnectorPlugin.PUT_RECORD_BEAN)
    @ConditionalOnMissingBean(name = AwsKinesisConnectorPlugin.PUT_RECORD_BEAN)
    KinesisPutRecordDelegate kinesisPutRecord(AwsConnectionRegistry registry) {
        return new KinesisPutRecordDelegate(registry);
    }

    @Bean(name = AwsKinesisConnectorPlugin.PUT_RECORDS_BEAN)
    @ConditionalOnMissingBean(name = AwsKinesisConnectorPlugin.PUT_RECORDS_BEAN)
    KinesisPutRecordsDelegate kinesisPutRecords(AwsConnectionRegistry registry) {
        return new KinesisPutRecordsDelegate(registry);
    }

    /** Only with an engine in the context: without one there is nothing to start the subscriptions on. */
    @Bean
    @ConditionalOnBean(ProcessEngine.class)
    AwsKinesisInboundLifecycle awsKinesisInboundLifecycle(
            AwsKinesisConnectorPlugin plugin, ProcessEngine processEngine) {
        return new AwsKinesisInboundLifecycle(plugin, processEngine);
    }
}
