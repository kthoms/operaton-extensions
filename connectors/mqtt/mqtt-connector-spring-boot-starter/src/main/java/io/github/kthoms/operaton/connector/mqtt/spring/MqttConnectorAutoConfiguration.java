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
package io.github.kthoms.operaton.connector.mqtt.spring;

import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.connector.MqttPublishDelegate;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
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
 * Configures the MQTT connector from {@code operaton.extensions.connector.mqtt.*}: the {@link MqttConnectorPlugin} (a
 * process engine plugin, picked up by the Operaton starter), the {@code mqttPublish} delegate bean, the
 * {@link MqttBrokers} and a lifecycle that starts the configured subscriptions' consumers after the context is
 * complete. Active when at least one broker is configured under
 * {@code operaton.extensions.connector.mqtt.brokers.<name>}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(MqttConnectorPlugin.class)
@Conditional(BrokersConfiguredCondition.class)
@EnableConfigurationProperties(MqttConnectorProperties.class)
public class MqttConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    MqttConnectorPlugin mqttConnectorPlugin(MqttConnectorProperties properties) {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        Map<String, BrokerConfig> brokers = new LinkedHashMap<>();
        properties.getBrokers().forEach((name, broker) -> brokers.put(name, broker.toConfig(name)));
        plugin.setBrokers(brokers);
        plugin.setDefaultBroker(properties.getDefaultBroker());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        plugin.setDeliveryFailureMode(properties.getPublisher().getFailureMode());
        plugin.setAfterCommitThreads(properties.getPublisher().getThreads());
        plugin.setAfterCommitQueueCapacity(properties.getPublisher().getQueueCapacity());
        plugin.setAfterCommitShutdownTimeoutMillis(
                properties.getPublisher().getShutdownTimeout().toMillis());
        plugin.setShutdownTimeoutMillis(
                properties.getConsumer().getShutdownTimeout().toMillis());
        List<MqttSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(MqttConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        // Spring resolves ${mqttPublish} from the context, and the lifecycle below starts the consumers
        plugin.setRegisterDelegateBean(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @Bean(name = MqttConnectorPlugin.PUBLISH_DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = MqttConnectorPlugin.PUBLISH_DELEGATE_BEAN)
    MqttPublishDelegate mqttPublish(MqttConnectorPlugin plugin) {
        return plugin.getPublishDelegate();
    }

    /** The plugin owns and closes the brokers. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    MqttBrokers mqttBrokers(MqttConnectorPlugin plugin) {
        return plugin.getBrokers();
    }

    @Bean
    MqttInboundLifecycle mqttInboundLifecycle(MqttConnectorPlugin plugin, ProcessEngine processEngine) {
        return new MqttInboundLifecycle(plugin, processEngine);
    }
}
