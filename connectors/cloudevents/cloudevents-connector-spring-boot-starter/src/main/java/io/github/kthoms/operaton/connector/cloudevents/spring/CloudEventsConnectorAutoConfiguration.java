/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.spring;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.connector.CloudEventsDelegate;
import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventRoute;
import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventsHandler;
import io.github.kthoms.operaton.connector.cloudevents.inbound.TokenVerifier;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.JdbcIdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTarget;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Configures the CloudEvents connector. <b>Outbound</b> when at least one target is configured under
 * {@code operaton.extensions.connector.cloudevents.targets.<name>}: the {@link CloudEventsConnectorPlugin} (a process
 * engine plugin, picked up by the Operaton starter) and the {@code cloudevents} delegate bean. <b>Inbound</b> when
 * {@code operaton.extensions.connector.cloudevents.inbound.enabled=true} in a servlet web application: the endpoint.
 * Invalid configuration (no route, no token, a bad expression or target) stops the startup.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(CloudEventsConnectorPlugin.class)
@EnableConfigurationProperties(CloudEventsConnectorProperties.class)
public class CloudEventsConnectorAutoConfiguration {

    /** Sending events from BPMN. */
    @Configuration(proxyBeanMethods = false)
    @Conditional(TargetsConfiguredCondition.class)
    static class Outbound {

        @Bean
        @ConditionalOnMissingBean
        CloudEventsConnectorPlugin cloudEventsConnectorPlugin(CloudEventsConnectorProperties properties) {
            CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
            List<CloudEventTarget> targets = new ArrayList<>();
            properties.getTargets().forEach((name, target) -> targets.add(target.toTarget(name)));
            plugin.setTargets(targets);
            plugin.setDefaultTarget(properties.getDefaultTarget());
            plugin.setStringVariableLimit(properties.getStringVariableLimit());
            plugin.setDeliveryFailureMode(properties.getDelivery().getFailureMode());
            plugin.setAfterCommitThreads(properties.getDelivery().getThreads());
            plugin.setAfterCommitQueueCapacity(properties.getDelivery().getQueueCapacity());
            plugin.setAfterCommitShutdownTimeoutMillis(
                    properties.getDelivery().getShutdownTimeout().toMillis());
            // Spring resolves ${cloudevents} from the context; the inbound side is the controller below
            plugin.setRegisterDelegateBean(false);
            return plugin;
        }

        @Bean(name = CloudEventsConnectorPlugin.DELEGATE_BEAN)
        @ConditionalOnMissingBean(name = CloudEventsConnectorPlugin.DELEGATE_BEAN)
        CloudEventsDelegate cloudevents(CloudEventsConnectorPlugin plugin) {
            return plugin.getDelegate();
        }

        // destroyMethod "": the plugin closes the targets, and it is destroyed after the engine (a dependency of it);
        // a destroy method inferred from AutoCloseable would close the sender threads possibly before the engine
        // stopped committing jobs that emit events
        @Bean(destroyMethod = "")
        @ConditionalOnMissingBean
        CloudEventTargets cloudEventTargets(CloudEventsConnectorPlugin plugin) {
            return plugin.getTargets();
        }
    }

    /** Receiving events. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(DispatcherServlet.class)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(
            prefix = "operaton.extensions.connector.cloudevents.inbound",
            name = "enabled",
            havingValue = "true")
    static class Inbound {

        @Bean
        @ConditionalOnMissingBean
        IdempotencyStore cloudEventsIdempotencyStore(
                CloudEventsConnectorProperties properties, ProcessEngine processEngine) {
            CloudEventsConnectorProperties.Idempotency config =
                    properties.getInbound().getIdempotency();
            return switch (config.getStore().toLowerCase(Locale.ROOT)) {
                case "memory" -> new InMemoryIdempotencyStore();
                case "jdbc" -> {
                    DataSource dataSource =
                            processEngine.getProcessEngineConfiguration().getDataSource();
                    yield new JdbcIdempotencyStore(
                            dataSource, config.getTableName(), config.isInitializeSchema(), Clock.systemUTC());
                }
                default ->
                    throw new IllegalArgumentException(
                            "operaton.extensions.connector.cloudevents.inbound.idempotency.store must be 'memory' or 'jdbc', not '%s'"
                                    .formatted(config.getStore()));
            };
        }

        @Bean
        @ConditionalOnMissingBean
        CloudEventsHandler cloudEventsHandler(
                CloudEventsConnectorProperties properties, ProcessEngine processEngine, IdempotencyStore store) {
            CloudEventsConnectorProperties.Inbound inbound = properties.getInbound();
            String path = inbound.getPath();
            if (path == null || !path.startsWith("/") || path.endsWith("/")) {
                throw new IllegalArgumentException(
                        "operaton.extensions.connector.cloudevents.inbound.path must start with '/' and not end with '/'");
            }
            if (inbound.getRoutes().isEmpty()) {
                throw new IllegalArgumentException(
                        "operaton.extensions.connector.cloudevents.inbound.enabled is true, but no route is configured under operaton.extensions.connector.cloudevents.inbound.routes");
            }
            List<CloudEventRoute> routes = new ArrayList<>();
            inbound.getRoutes().forEach((id, route) -> routes.add(route.toRoute(id)));
            CloudEventsHandler.Builder builder = CloudEventsHandler.builder(
                            processEngine.getRuntimeService(), processEngine.getRepositoryService())
                    .routes(routes)
                    .idempotencyStore(store)
                    .allowUnauthenticated(inbound.isAllowUnauthenticated())
                    .maxBodySize(inbound.getMaxBodySize().toBytes())
                    .stringVariableLimit(properties.getStringVariableLimit())
                    .engineConfiguration(engineConfiguration(processEngine))
                    .processingTimeout(inbound.getIdempotency().getProcessingTimeout())
                    .idempotencyTtl(inbound.getIdempotency().getTtl())
                    .onDuplicate(inbound.getOnDuplicate())
                    .allowedOrigins(inbound.getAllowedOrigins());
            if (inbound.getToken() != null && !inbound.getToken().isEmpty()) {
                TokenVerifier.Builder verifier = TokenVerifier.builder().token(inbound.getToken());
                if (inbound.getPreviousToken() != null
                        && !inbound.getPreviousToken().isEmpty()) {
                    verifier.token(inbound.getPreviousToken());
                }
                builder.verifier(verifier.build());
            }
            return builder.build();
        }

        /**
         * The engine's configuration, which says whether the engine can store a JSON object value (CFG-9). Another kind
         * of configuration stops the application at startup: every event with a text over the limit would otherwise
         * answer 500.
         */
        private static ProcessEngineConfigurationImpl engineConfiguration(ProcessEngine processEngine) {
            if (processEngine.getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl impl) {
                return impl;
            }
            throw new IllegalStateException("The engine's configuration is a "
                    + processEngine.getProcessEngineConfiguration().getClass().getName()
                    + ", not a ProcessEngineConfigurationImpl: the CloudEvents endpoint cannot tell whether the engine"
                    + " can store a text over the string-variable-limit as a JSON object value");
        }

        @Bean
        @ConditionalOnMissingBean
        CloudEventsController cloudEventsController(CloudEventsHandler handler) {
            return new CloudEventsController(handler);
        }
    }
}
