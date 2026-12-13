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
package io.github.kthoms.operaton.connector.nats.spring;

import io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin;
import io.github.kthoms.operaton.connector.nats.connector.NatsPublishDelegate;
import io.github.kthoms.operaton.connector.nats.connector.NatsRequestDelegate;
import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import io.nats.client.Options;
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
 * Configures the {@link NatsConnectorPlugin} from {@code operaton.extensions.connector.nats.*}: the named servers, the
 * delegate beans {@code natsPublish} and {@code natsRequest}, and the lifecycle that starts the JetStream consumers
 * once the application is complete and stops them first on shutdown.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({NatsConnectorPlugin.class, Options.class})
@Conditional(OptionsAvailableCondition.class)
@EnableConfigurationProperties(NatsConnectorProperties.class)
public class NatsConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    NatsConnectorPlugin natsConnectorPlugin(NatsConnectorProperties properties, ListableBeanFactory beans) {
        NatsConnectorPlugin plugin = new NatsConnectorPlugin();
        plugin.setServers(servers(properties, beans.getBeansOfType(Options.class)));
        plugin.setDefaultServer(properties.getDefaultServer());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        plugin.setDeliveryFailureMode(properties.getPublisher().getFailureMode());
        plugin.setAfterCommitThreads(properties.getPublisher().getThreads());
        plugin.setAfterCommitQueueCapacity(properties.getPublisher().getQueueCapacity());
        plugin.setAfterCommitShutdownTimeoutMillis(
                properties.getPublisher().getShutdownTimeout().toMillis());
        plugin.setShutdownTimeoutMillis(
                properties.getConsumer().getShutdownTimeout().toMillis());
        List<NatsSubscription> subscriptions = properties.getSubscriptions().stream()
                .map(NatsConnectorProperties.Subscription::toSubscription)
                .toList();
        plugin.setSubscriptions(subscriptions);
        // Spring resolves ${natsPublish} and ${natsRequest} from the context, and the lifecycle below starts the
        // consumers
        plugin.setRegisterDelegateBean(false);
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    static Map<String, ServerConfig> servers(NatsConnectorProperties properties, Map<String, Options> options) {
        Map<String, ServerConfig> servers = new LinkedHashMap<>();
        if (properties.getServers().isEmpty()) {
            servers.put("default", new NatsConnectorProperties.Server().toConfig("default", only(options, "default")));
            return servers;
        }
        properties.getServers().forEach((name, server) -> {
            Options chosen = null;
            if (server.getOptionsBean() != null && !server.getOptionsBean().isBlank()) {
                chosen = options.get(server.getOptionsBean());
                if (chosen == null) {
                    throw new IllegalStateException("NATS server '%s': there is no Options bean '%s'; beans: %s"
                            .formatted(name, server.getOptionsBean(), options.keySet()));
                }
            }
            servers.put(name, server.toConfig(name, chosen));
        });
        return servers;
    }

    private static Options only(Map<String, Options> options, String server) {
        if (options.size() != 1) {
            throw new IllegalStateException(
                    "NATS server '%s': %s Options beans %s; name the one to use in operaton.extensions.connector.nats.servers.<name>.options-bean"
                            .formatted(
                                    server,
                                    options.isEmpty() ? "there are no" : "there are several",
                                    options.keySet()));
        }
        return options.values().iterator().next();
    }

    @Bean(name = NatsConnectorPlugin.PUBLISH_DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = NatsConnectorPlugin.PUBLISH_DELEGATE_BEAN)
    NatsPublishDelegate natsPublish(NatsConnectorPlugin plugin) {
        return plugin.getPublishDelegate();
    }

    @Bean(name = NatsConnectorPlugin.REQUEST_DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = NatsConnectorPlugin.REQUEST_DELEGATE_BEAN)
    NatsRequestDelegate natsRequest(NatsConnectorPlugin plugin) {
        return plugin.getRequestDelegate();
    }

    /** The plugin owns and closes the servers. */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    NatsServers natsServers(NatsConnectorPlugin plugin) {
        return plugin.getServers();
    }

    @Bean
    NatsInboundLifecycle natsInboundLifecycle(NatsConnectorPlugin plugin, ProcessEngine processEngine) {
        return new NatsInboundLifecycle(plugin, processEngine);
    }
}
