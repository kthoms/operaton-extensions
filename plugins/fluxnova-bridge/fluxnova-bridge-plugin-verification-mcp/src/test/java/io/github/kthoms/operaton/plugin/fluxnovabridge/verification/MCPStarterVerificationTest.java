/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.server.McpSyncServer;
import org.finos.fluxnova.ai.mcp.server.autoconfigure.McpServerSpringAutoConfiguration;
import org.finos.fluxnova.ai.mcp.server.plugin.McpServerFluxnovaPlugin;
import org.finos.fluxnova.ai.mcp.server.registry.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerJsonMapperAutoConfiguration;
import org.springframework.ai.mcp.server.webmvc.autoconfigure.McpServerStreamableHttpWebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The released Spring Boot auto-configuration of the AI/MCP server family: real, not a grep. Fluxnova's
 * {@code McpServerSpringAutoConfiguration} is {@code @ConditionalOnClass(McpSyncServer.class)} and needs an
 * {@code McpSyncServer} bean, which only spring-ai's own MCP server auto-configuration provides, gated on
 * {@code spring.ai.mcp.server.enabled} (default {@code true}). With it off, the bean spring-ai would have supplied
 * is absent and the context fails loudly instead of silently skipping the endpoint.
 */
class MCPStarterVerificationTest {

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        JacksonAutoConfiguration.class,
                        McpServerJsonMapperAutoConfiguration.class,
                        McpServerAutoConfiguration.class,
                        McpServerStreamableHttpWebMvcAutoConfiguration.class,
                        McpServerSpringAutoConfiguration.class));
    }

    @Test
    void autoConfigurationExposesTheMcpServerAndRegistersThePlugin() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(McpSyncServer.class);
            assertThat(context).hasSingleBean(ToolRegistry.class);
            assertThat(context).hasSingleBean(McpServerFluxnovaPlugin.class);
            assertThat(context.getBean(McpServerFluxnovaPlugin.class).getToolRegistry())
                    .isSameAs(context.getBean(ToolRegistry.class));
        });
    }

    @Test
    void offWhenTheMcpServerIsDisabled() {
        runner().withPropertyValues("spring.ai.mcp.server.enabled=false").run(context -> {
            // fluxnovaMcpServerPlugin's @Bean method needs the McpSyncServer bean spring-ai no longer supplies:
            // the context fails to refresh at all (so no bean of any kind exists), failing loudly rather than
            // silently never registering the plugin
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasMessageContaining("McpSyncServer");
        });
    }
}
