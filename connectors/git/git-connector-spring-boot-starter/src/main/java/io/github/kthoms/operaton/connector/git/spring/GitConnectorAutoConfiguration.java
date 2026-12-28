/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.spring;

import io.github.kthoms.operaton.connector.git.GitConnectorPlugin;
import io.github.kthoms.operaton.connector.git.GitRepositories;
import io.github.kthoms.operaton.connector.git.delegate.GitDelegate;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** Registers the repositories, the engine plugin that installs the connector, and the delegate bean {@code gitDelegate}. */
@AutoConfiguration
@ConditionalOnClass(GitConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.git", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GitConnectorProperties.class)
public class GitConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public GitRepositories gitRepositories(GitConnectorProperties properties) {
        String directory = properties.getWorkspaceDirectory();
        return new GitRepositories(
                properties.getRepositories(),
                properties.getDefaultRepository(),
                directory == null || directory.isBlank() ? null : Path.of(directory),
                properties.getMaxWorkspaces(),
                properties.getWorkspaceMaxAge(),
                properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public GitConnectorPlugin gitConnectorPlugin(GitRepositories registry) {
        return new GitConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GitDelegate gitDelegate(GitRepositories registry) {
        return new GitDelegate(registry);
    }
}
