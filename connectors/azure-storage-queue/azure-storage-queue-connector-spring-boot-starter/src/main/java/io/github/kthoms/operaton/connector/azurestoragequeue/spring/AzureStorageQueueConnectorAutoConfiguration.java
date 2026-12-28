/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.spring;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueConnectorPlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueDeleteDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueReceiveDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueSendDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Azure Queue Storage connections from {@code operaton.extensions.connector.azure-storage-queue.*}, the
 * engine plugin that hands them to the connectors, the delegate beans ({@code azureStorageQueueSend}, {@code
 * azureStorageQueueReceive}, {@code azureStorageQueuePeek}, {@code azureStorageQueueDelete}) and a lifecycle that starts
 * the configured subscriptions' consumers after the context is complete. Active unless {@code enabled=false}; invalid
 * configuration (including no connection at all) stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(AzureStorageQueueConnectorPlugin.class)
@ConditionalOnProperty(prefix = AzureStorageQueueConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(AzureStorageQueueConnectorProperties.class)
public class AzureStorageQueueConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    QueueConnectionRegistry queueConnectionRegistry(AzureStorageQueueConnectorProperties properties) {
        return new QueueConnectionRegistry(
                properties.getConnections(),
                properties.getDefaultConnection(),
                DeliveryFailureHandler.logging(),
                properties.getStringVariableLimit());
    }

    /** The registry is owned (and closed) by its own bean; the plugin only closes what it started. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    AzureStorageQueueConnectorPlugin azureStorageQueuePlugin(
            QueueConnectionRegistry registry, AzureStorageQueueConnectorProperties properties) {
        AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin(registry);
        List<InboundSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(AzureStorageQueueConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        // the Duration itself is checked (null, bounds, overflow), never converted to millis first
        plugin.setShutdownTimeout(properties.getConsumer().getShutdownTimeout());
        // Spring resolves the delegate beans from the context, and the lifecycle below starts the consumers
        plugin.setRegisterDelegateBeans(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = AzureStorageQueueConnectorPlugin.SEND_BEAN)
    @ConditionalOnMissingBean(name = AzureStorageQueueConnectorPlugin.SEND_BEAN)
    QueueSendDelegate azureStorageQueueSend(QueueConnectionRegistry registry) {
        return new QueueSendDelegate(registry);
    }

    @Bean(name = AzureStorageQueueConnectorPlugin.RECEIVE_BEAN)
    @ConditionalOnMissingBean(name = AzureStorageQueueConnectorPlugin.RECEIVE_BEAN)
    QueueReceiveDelegate azureStorageQueueReceive(QueueConnectionRegistry registry) {
        return new QueueReceiveDelegate(registry, false);
    }

    @Bean(name = AzureStorageQueueConnectorPlugin.PEEK_BEAN)
    @ConditionalOnMissingBean(name = AzureStorageQueueConnectorPlugin.PEEK_BEAN)
    QueueReceiveDelegate azureStorageQueuePeek(QueueConnectionRegistry registry) {
        return new QueueReceiveDelegate(registry, true);
    }

    @Bean(name = AzureStorageQueueConnectorPlugin.DELETE_BEAN)
    @ConditionalOnMissingBean(name = AzureStorageQueueConnectorPlugin.DELETE_BEAN)
    QueueDeleteDelegate azureStorageQueueDelete(QueueConnectionRegistry registry) {
        return new QueueDeleteDelegate(registry);
    }

    @Bean
    AzureStorageQueueInboundLifecycle azureStorageQueueInboundLifecycle(
            AzureStorageQueueConnectorPlugin plugin, ProcessEngine processEngine) {
        return new AzureStorageQueueInboundLifecycle(plugin, processEngine);
    }
}
