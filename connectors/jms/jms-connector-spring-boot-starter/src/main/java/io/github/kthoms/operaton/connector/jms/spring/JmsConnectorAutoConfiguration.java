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
package io.github.kthoms.operaton.connector.jms.spring;

import io.github.kthoms.operaton.connector.jms.JmsConnectorPlugin;
import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.broker.JmsBrokers;
import io.github.kthoms.operaton.connector.jms.connector.JmsRequestDelegate;
import io.github.kthoms.operaton.connector.jms.connector.JmsSendDelegate;
import io.github.kthoms.operaton.connector.jms.consumer.JmsSubscription;
import jakarta.jms.ConnectionFactory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Configures the JMS connector from the application's {@code ConnectionFactory} beans: the
 * {@link JmsConnectorPlugin} (a process engine plugin, picked up by the Operaton starter), the {@code jmsSend} and
 * {@code jmsRequest} delegate beans, the {@link JmsBrokers} and a lifecycle that starts the configured
 * subscriptions' consumers after the context is complete.
 *
 * <p>With a single {@code ConnectionFactory} bean the broker is named {@code default} and needs no configuration.
 * Further brokers, or several factories, are named under {@code operaton.extensions.connector.jms.brokers.<name>}
 * with the bean name in {@code connection-factory}.
 */
@AutoConfiguration(
        afterName = {
            "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration",
            "org.springframework.boot.artemis.autoconfigure.ArtemisAutoConfiguration",
            "org.springframework.boot.jms.autoconfigure.JmsAutoConfiguration",
            "org.springframework.boot.jms.autoconfigure.JndiConnectionFactoryAutoConfiguration",
            "org.springframework.boot.activemq.autoconfigure.ActiveMQAutoConfiguration"
        })
@ConditionalOnClass({JmsConnectorPlugin.class, ConnectionFactory.class})
@Conditional(ConnectionFactoryAvailableCondition.class)
@EnableConfigurationProperties(JmsConnectorProperties.class)
public class JmsConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    JmsConnectorPlugin jmsConnectorPlugin(JmsConnectorProperties properties, ListableBeanFactory beans) {
        JmsConnectorPlugin plugin = new JmsConnectorPlugin();
        plugin.setBrokers(brokers(properties, beans.getBeansOfType(ConnectionFactory.class)));
        plugin.setDefaultBroker(properties.getDefaultBroker());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        plugin.setDeliveryFailureMode(properties.getPublisher().getFailureMode());
        plugin.setAfterCommitThreads(properties.getPublisher().getThreads());
        plugin.setAfterCommitQueueCapacity(properties.getPublisher().getQueueCapacity());
        plugin.setAfterCommitShutdownTimeoutMillis(
                properties.getPublisher().getShutdownTimeout().toMillis());
        plugin.setShutdownTimeoutMillis(
                properties.getConsumer().getShutdownTimeout().toMillis());
        List<JmsSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(JmsConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        // Spring resolves ${jmsSend} and ${jmsRequest} from the context, and the lifecycle below starts the consumers
        plugin.setRegisterDelegateBean(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    static Map<String, BrokerConfig> brokers(
            JmsConnectorProperties properties, Map<String, ConnectionFactory> factories) {
        Map<String, BrokerConfig> brokers = new LinkedHashMap<>();
        if (properties.getBrokers().isEmpty()) {
            brokers.put(
                    "default",
                    BrokerConfig.builder("default", only(factories, "default")).build());
            return brokers;
        }
        properties.getBrokers().forEach((name, broker) -> {
            ConnectionFactory factory;
            if (broker.getConnectionFactory() == null
                    || broker.getConnectionFactory().isBlank()) {
                factory = only(factories, name);
            } else {
                factory = factories.get(broker.getConnectionFactory());
                if (factory == null) {
                    throw new IllegalStateException(
                            "JMS broker '%s': there is no ConnectionFactory bean '%s'; beans: %s"
                                    .formatted(name, broker.getConnectionFactory(), factories.keySet()));
                }
            }
            brokers.put(name, broker.toConfig(name, factory));
        });
        return brokers;
    }

    private static ConnectionFactory only(Map<String, ConnectionFactory> factories, String broker) {
        if (factories.size() != 1) {
            throw new IllegalStateException(
                    "JMS broker '%s': %s ConnectionFactory beans %s; name the one to use in operaton.extensions.connector.jms.brokers.<name>.connection-factory"
                            .formatted(
                                    broker,
                                    factories.isEmpty() ? "there are no" : "there are several",
                                    factories.keySet()));
        }
        return factories.values().iterator().next();
    }

    @Bean(name = JmsConnectorPlugin.SEND_DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = JmsConnectorPlugin.SEND_DELEGATE_BEAN)
    JmsSendDelegate jmsSend(JmsConnectorPlugin plugin) {
        return plugin.getSendDelegate();
    }

    @Bean(name = JmsConnectorPlugin.REQUEST_DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = JmsConnectorPlugin.REQUEST_DELEGATE_BEAN)
    JmsRequestDelegate jmsRequest(JmsConnectorPlugin plugin) {
        return plugin.getRequestDelegate();
    }

    /** The plugin owns and closes the brokers. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    JmsBrokers jmsBrokers(JmsConnectorPlugin plugin) {
        return plugin.getBrokers();
    }

    @Bean
    JmsInboundLifecycle jmsInboundLifecycle(JmsConnectorPlugin plugin, ProcessEngine processEngine) {
        return new JmsInboundLifecycle(plugin, processEngine);
    }
}
