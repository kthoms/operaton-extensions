/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.spring;

import io.github.kthoms.operaton.connector.redis.RedisConnectorPlugin;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.connector.RedisDelegate;
import io.github.kthoms.operaton.connector.redis.consumer.StreamSubscription;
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
 * Configures the Redis connector when at least one connection is configured under
 * {@code operaton.extensions.connector.redis.connections.<name>}: the {@link RedisConnectorPlugin} (a process engine
 * plugin, picked up by the Operaton starter), the {@code redis} delegate bean, the {@link RedisConnections} and a
 * lifecycle that starts the configured subscriptions' consumers after the context is complete.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(RedisConnectorPlugin.class)
@Conditional(ConnectionsConfiguredCondition.class)
@EnableConfigurationProperties(RedisConnectorProperties.class)
public class RedisConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    RedisConnectorPlugin redisConnectorPlugin(RedisConnectorProperties properties) {
        RedisConnectorPlugin plugin = new RedisConnectorPlugin();
        Map<String, RedisConnectionConfig> connections = new LinkedHashMap<>();
        properties.getConnections().forEach((name, connection) -> connections.put(name, connection.toConfig(name)));
        plugin.setConnections(connections);
        plugin.setDefaultConnection(properties.getDefaultConnection());
        plugin.setDeliveryFailureMode(properties.getPublisher().getFailureMode());
        plugin.setAfterCommitThreads(properties.getPublisher().getAfterCommit().getThreads());
        plugin.setAfterCommitQueueCapacity(
                properties.getPublisher().getAfterCommit().getQueueCapacity());
        plugin.setAfterCommitShutdownTimeoutMillis(
                properties.getPublisher().getAfterCommit().getShutdownTimeout().toMillis());
        plugin.setShutdownTimeoutMillis(
                properties.getConsumer().getShutdownTimeout().toMillis());
        List<StreamSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(RedisConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        // Spring resolves ${redis} from the context, and the lifecycle below starts the consumers
        plugin.setRegisterDelegateBean(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = RedisConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = RedisConnectorPlugin.DELEGATE_BEAN)
    RedisDelegate redis(RedisConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    /** The plugin owns and closes the connections. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    RedisConnections redisConnections(RedisConnectorPlugin plugin) {
        return plugin.getConnections();
    }

    @Bean
    RedisInboundLifecycle redisInboundLifecycle(RedisConnectorPlugin plugin, ProcessEngine processEngine) {
        return new RedisInboundLifecycle(plugin, processEngine);
    }
}
