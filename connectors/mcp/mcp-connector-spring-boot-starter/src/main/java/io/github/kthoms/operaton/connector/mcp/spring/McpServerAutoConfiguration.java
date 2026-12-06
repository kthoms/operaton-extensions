/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.spring;

import io.github.kthoms.operaton.connector.mcp.McpException;
import io.github.kthoms.operaton.connector.mcp.server.McpProcessServer;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import jakarta.servlet.Servlet;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * Exposes the configured processes as an MCP server (Streamable HTTP, stateless) when
 * {@code operaton.extensions.connector.mcp.server.enabled=true} in a servlet web application. The SDK's
 * servlet transport is registered at {@code server.path}, behind a filter that checks the bearer token.
 * Invalid configuration (no tool, no authentication decision, a blank name) stops the startup.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({Servlet.class, McpProcessServer.class, HttpServletStatelessServerTransport.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = McpConnectorProperties.PREFIX + ".server", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(McpConnectorProperties.class)
public class McpServerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    McpProcessServer mcpProcessServer(McpConnectorProperties properties, ProcessEngine processEngine) {
        McpConnectorProperties.Server server = properties.getServer();
        requireValidEndpoint(server);
        return new McpProcessServer(processEngine, server);
    }

    /** The endpoint settings, checked before any bean uses them (the transport reads them too). */
    private static void requireValidEndpoint(McpConnectorProperties.Server server) {
        String path = server.getPath();
        if (path == null || !path.startsWith("/") || path.length() < 2 || path.endsWith("/")) {
            throw new McpException(McpConnectorProperties.PREFIX
                    + ".server.path must start with '/' and not end with '/', but is '" + path + "'");
        }
        if (server.getMaxRequestBytes() < 1) {
            throw new McpException(McpConnectorProperties.PREFIX + ".server.max-request-bytes must be positive");
        }
    }

    @Bean
    @ConditionalOnMissingBean
    HttpServletStatelessServerTransport mcpServerTransport(McpConnectorProperties properties) {
        McpConnectorProperties.Server server = properties.getServer();
        requireValidEndpoint(server);
        HttpServletStatelessServerTransport.Builder builder = HttpServletStatelessServerTransport.builder()
                .messageEndpoint(server.getPath())
                .maxRequestSize(server.getMaxRequestBytes())
                .contextExtractor(request -> {
                    Object client = request.getAttribute(McpAuthenticationFilter.CLIENT_ATTRIBUTE);
                    // without the filter there is no client: the tool handler then fails loudly
                    return client instanceof String name
                            ? McpTransportContext.create(Map.of(McpProcessServer.CONTEXT_CLIENT, name))
                            : McpTransportContext.EMPTY;
                });
        // always validated (MCP specification: Origin must be checked against DNS rebinding)
        builder.httpHeaderValidator(McpOriginValidator.of(server.getAllowedOrigins(), server.getAllowedHosts()));
        return builder.build();
    }

    @Bean(destroyMethod = "closeGracefully")
    @ConditionalOnMissingBean
    McpStatelessSyncServer mcpServer(McpProcessServer processServer, HttpServletStatelessServerTransport transport) {
        return processServer.buildServer(transport);
    }

    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> mcpServlet(
            HttpServletStatelessServerTransport transport,
            McpStatelessSyncServer
                    server, // the server sets the transport's handler: it must exist before the first request
            McpConnectorProperties properties) {
        ServletRegistrationBean<HttpServletStatelessServerTransport> registration =
                new ServletRegistrationBean<>(transport, properties.getServer().getPath());
        registration.setName("mcpServlet");
        registration.setLoadOnStartup(1);
        return registration;
    }

    @Bean
    FilterRegistrationBean<McpAuthenticationFilter> mcpAuthenticationFilter(
            McpProcessServer processServer, McpConnectorProperties properties) {
        FilterRegistrationBean<McpAuthenticationFilter> registration =
                new FilterRegistrationBean<>(new McpAuthenticationFilter(processServer));
        registration.addUrlPatterns(properties.getServer().getPath());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registration.setName("mcpAuthenticationFilter");
        return registration;
    }
}
