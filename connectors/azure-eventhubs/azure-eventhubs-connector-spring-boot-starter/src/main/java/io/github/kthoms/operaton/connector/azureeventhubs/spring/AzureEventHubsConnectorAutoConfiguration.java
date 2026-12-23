/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.spring;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.delegate.EventHubsSendDelegate;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.DeliveryFailureHandler;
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
 * Registers the Azure Event Hubs connections from {@code operaton.extensions.connector.azure-eventhubs.*}, the engine plugin
 * that hands them to the connector, the delegate bean {@code serviceBusSend} and a lifecycle that starts the configured
 * subscriptions' subscribers after the context is complete. Active unless {@code enabled=false}; invalid configuration
 * (including no connection at all) stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(AzureEventHubsConnectorPlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.connector.azure-eventhubs",
        name = "enabled",
        matchIfMissing = true)
@EnableConfigurationProperties(AzureEventHubsConnectorProperties.class)
public class AzureEventHubsConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    AzureConnectionRegistry azureConnectionRegistry(AzureEventHubsConnectorProperties properties) {
        return new AzureConnectionRegistry(
                properties.getConnections(),
                properties.getDefaultConnection(),
                DeliveryFailureHandler.logging(),
                properties.getStringVariableLimit());
    }

    /** The registry is owned (and closed) by its own bean; the plugin only closes what it started. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    AzureEventHubsConnectorPlugin azureEventHubsConnectorPlugin(
            AzureConnectionRegistry registry, AzureEventHubsConnectorProperties properties) {
        AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin(registry);
        List<InboundSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(AzureEventHubsConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        Duration shutdownTimeout = properties.getConsumer().getShutdownTimeout();
        plugin.setShutdownTimeoutMillis(shutdownTimeout.toMillis());
        // Spring resolves ${serviceBusSend} from the context, and the lifecycle below starts the subscribers
        plugin.setRegisterDelegateBeans(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = AzureEventHubsConnectorPlugin.EVENTHUBS_SEND_BEAN)
    @ConditionalOnMissingBean(name = AzureEventHubsConnectorPlugin.EVENTHUBS_SEND_BEAN)
    EventHubsSendDelegate serviceBusSend(AzureConnectionRegistry registry) {
        return new EventHubsSendDelegate(registry);
    }

    @Bean
    AzureEventHubsInboundLifecycle azureEventHubsInboundLifecycle(
            AzureEventHubsConnectorPlugin plugin, ProcessEngine processEngine) {
        return new AzureEventHubsInboundLifecycle(plugin, processEngine);
    }
}
