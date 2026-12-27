/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.spring;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusConnectorPlugin;
import io.github.kthoms.operaton.connector.azureservicebus.delegate.ServiceBusSendDelegate;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Azure Service Bus connections from {@code operaton.extensions.connector.azure-service-bus.*}, the engine plugin
 * that hands them to the connector, the delegate bean {@code serviceBusSend} and a lifecycle that starts the configured
 * subscriptions' subscribers after the context is complete. Active unless {@code enabled=false}; invalid configuration
 * (including no connection at all) stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(AzureServiceBusConnectorPlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.connector.azure-service-bus",
        name = "enabled",
        matchIfMissing = true)
@EnableConfigurationProperties(AzureServiceBusConnectorProperties.class)
public class AzureServiceBusConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    AzureConnectionRegistry azureConnectionRegistry(AzureServiceBusConnectorProperties properties) {
        return new AzureConnectionRegistry(
                properties.getConnections(),
                properties.getDefaultConnection(),
                DeliveryFailureHandler.logging(),
                properties.getStringVariableLimit());
    }

    /** The registry is owned (and closed) by its own bean; the plugin only closes what it started. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    AzureServiceBusConnectorPlugin azureServiceBusConnectorPlugin(
            AzureConnectionRegistry registry, AzureServiceBusConnectorProperties properties) {
        AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin(registry);
        List<InboundSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(AzureServiceBusConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        // the Duration itself is checked (null, bounds, overflow), never converted to millis first
        plugin.setShutdownTimeout(properties.getConsumer().getShutdownTimeout());
        // Spring resolves ${serviceBusSend} from the context, and the lifecycle below starts the subscribers
        plugin.setRegisterDelegateBeans(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = AzureServiceBusConnectorPlugin.SERVICEBUS_SEND_BEAN)
    @ConditionalOnMissingBean(name = AzureServiceBusConnectorPlugin.SERVICEBUS_SEND_BEAN)
    ServiceBusSendDelegate serviceBusSend(AzureConnectionRegistry registry) {
        return new ServiceBusSendDelegate(registry);
    }

    @Bean
    AzureServiceBusInboundLifecycle azureServiceBusInboundLifecycle(
            AzureServiceBusConnectorPlugin plugin, ProcessEngine processEngine) {
        return new AzureServiceBusInboundLifecycle(plugin, processEngine);
    }
}
