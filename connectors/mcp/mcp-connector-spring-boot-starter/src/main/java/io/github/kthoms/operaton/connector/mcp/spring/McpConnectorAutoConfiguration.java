/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.spring;

import io.github.kthoms.operaton.connector.mcp.McpPlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link McpPlugin} as a {@link ProcessEnginePlugin} bean, which the Operaton Spring Boot
 * starter adds to the engine. The connections come from {@link McpConnectorProperties}. The Connect
 * plugin is registered by the Operaton starter when {@code operaton-engine-plugin-connect} is on the
 * class path.
 */
@AutoConfiguration(beforeName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(ProcessEnginePlugin.class)
@ConditionalOnProperty(prefix = McpConnectorProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(McpConnectorProperties.class)
public class McpConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public McpPlugin mcpPlugin(McpConnectorProperties properties) {
        McpPlugin plugin = new McpPlugin();
        plugin.setConnections(properties.getConnections());
        plugin.setAllowedUrls(properties.getAllowedUrls());
        plugin.setDefaultRequestTimeout(properties.getDefaultRequestTimeout());
        plugin.setMaxResultChars(properties.getMaxResultChars());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        return plugin;
    }
}
