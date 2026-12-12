/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.spring;

import io.github.kthoms.operaton.connector.webhook.WebhookHandler;
import io.github.kthoms.operaton.connector.webhook.WebhookRoute;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.InMemoryIdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.JdbcIdempotencyStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Exposes the webhook endpoints when {@code operaton.extensions.connector.webhook.enabled=true} in a servlet web
 * application. Invalid configuration (no routes, a route without authentication, a bad expression) stops the startup.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({DispatcherServlet.class, WebhookHandler.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.webhook", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(WebhookConnectorProperties.class)
public class WebhookConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    IdempotencyStore webhookIdempotencyStore(WebhookConnectorProperties properties, ProcessEngine processEngine) {
        WebhookConnectorProperties.Idempotency config = properties.getIdempotency();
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
                        "operaton.extensions.connector.webhook.idempotency.store must be 'memory' or 'jdbc', not '%s'"
                                .formatted(config.getStore()));
        };
    }

    @Bean
    @ConditionalOnMissingBean
    WebhookHandler webhookHandler(
            WebhookConnectorProperties properties, ProcessEngine processEngine, IdempotencyStore store) {
        String basePath = properties.getBasePath();
        if (basePath == null || !basePath.startsWith("/") || basePath.endsWith("/")) {
            throw new IllegalArgumentException(
                    "operaton.extensions.connector.webhook.base-path must start with '/' and not end with '/'");
        }
        if (properties.getRoutes().isEmpty()) {
            throw new IllegalArgumentException(
                    "operaton.extensions.connector.webhook.enabled is true, but no route is configured under operaton.extensions.connector.webhook.routes");
        }
        List<WebhookRoute> routes = new ArrayList<>();
        properties.getRoutes().forEach((id, route) -> routes.add(WebhookConnectorProperties.toRoute(id, route)));
        return new WebhookHandler(
                processEngine.getRuntimeService(),
                processEngine.getRepositoryService(),
                routes,
                store,
                properties.getIdempotency().getProcessingTimeout(),
                Clock.systemUTC(),
                properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    WebhookController webhookController(WebhookHandler handler) {
        return new WebhookController(handler);
    }
}
