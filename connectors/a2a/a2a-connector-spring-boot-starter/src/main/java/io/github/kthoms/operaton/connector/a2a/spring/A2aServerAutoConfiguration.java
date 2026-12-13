/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.spring;

import io.github.kthoms.operaton.connector.a2a.A2aException;
import io.github.kthoms.operaton.connector.a2a.server.A2aServer;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Exposes the configured processes as an A2A agent when
 * {@code operaton.extensions.connector.a2a.server.enabled=true} in a servlet web application. Invalid
 * configuration (no skill, no authentication decision, a blank name) stops the startup.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({DispatcherServlet.class, A2aServer.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = A2aConnectorProperties.PREFIX + ".server", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(A2aConnectorProperties.class)
public class A2aServerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    A2aServer a2aServer(A2aConnectorProperties properties, ProcessEngine processEngine, Environment environment) {
        A2aConnectorProperties.Server server = properties.getServer();
        String path = server.getPath();
        if (path == null || !path.startsWith("/") || path.length() < 2 || path.endsWith("/")) {
            throw new A2aException(A2aConnectorProperties.PREFIX
                    + ".server.path must start with '/' and not end with '/', but is '" + path + "'");
        }
        if (server.getMaxRequestBytes() < 1) {
            throw new A2aException(A2aConnectorProperties.PREFIX + ".server.max-request-bytes must be positive");
        }
        if (!environment.containsProperty(A2aConnectorProperties.PREFIX + ".server.string-variable-limit")) {
            // one setting for the whole application unless the server is given its own
            server.setStringVariableLimit(properties.getStringVariableLimit());
        }
        return new A2aServer(processEngine, server);
    }

    @Bean
    @ConditionalOnMissingBean
    A2aServerController a2aServerController(A2aServer server, A2aConnectorProperties properties) {
        return new A2aServerController(server, properties.getServer());
    }
}
