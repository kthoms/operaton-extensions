/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.spring;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubConnectorPlugin;
import io.github.kthoms.operaton.connector.gcppubsub.delegate.PubSubPublishDelegate;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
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
 * Registers the Google Cloud connections from {@code operaton.extensions.connector.gcp-pubsub.*}, the engine plugin
 * that hands them to the connector, the delegate bean {@code pubsubPublish} and a lifecycle that starts the configured
 * subscriptions' subscribers after the context is complete. Active unless {@code enabled=false}; invalid configuration
 * (including no connection at all) stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(GcpPubSubConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.gcp-pubsub", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GcpPubSubConnectorProperties.class)
public class GcpPubSubConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    GcpConnectionRegistry gcpConnectionRegistry(GcpPubSubConnectorProperties properties) {
        return new GcpConnectionRegistry(
                properties.getConnections(),
                properties.getDefaultConnection(),
                DeliveryFailureHandler.logging(),
                properties.getStringVariableLimit());
    }

    /** The registry is owned (and closed) by its own bean; the plugin only closes what it started. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    GcpPubSubConnectorPlugin gcpPubSubConnectorPlugin(
            GcpConnectionRegistry registry, GcpPubSubConnectorProperties properties) {
        GcpPubSubConnectorPlugin plugin = new GcpPubSubConnectorPlugin(registry);
        List<InboundSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(GcpPubSubConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        Duration shutdownTimeout = properties.getConsumer().getShutdownTimeout();
        plugin.setShutdownTimeoutMillis(shutdownTimeout.toMillis());
        // Spring resolves ${pubsubPublish} from the context, and the lifecycle below starts the subscribers
        plugin.setRegisterDelegateBeans(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = GcpPubSubConnectorPlugin.PUBSUB_PUBLISH_BEAN)
    @ConditionalOnMissingBean(name = GcpPubSubConnectorPlugin.PUBSUB_PUBLISH_BEAN)
    PubSubPublishDelegate pubsubPublish(GcpConnectionRegistry registry) {
        return new PubSubPublishDelegate(registry);
    }

    @Bean
    GcpPubSubInboundLifecycle gcpPubSubInboundLifecycle(GcpPubSubConnectorPlugin plugin, ProcessEngine processEngine) {
        return new GcpPubSubInboundLifecycle(plugin, processEngine);
    }
}
