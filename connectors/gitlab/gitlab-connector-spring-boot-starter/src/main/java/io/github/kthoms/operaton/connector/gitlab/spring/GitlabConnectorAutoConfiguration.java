/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.spring;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.GitlabConnectorPlugin;
import io.github.kthoms.operaton.connector.gitlab.delegate.CommentCreateDelegate;
import io.github.kthoms.operaton.connector.gitlab.delegate.IssueCreateDelegate;
import io.github.kthoms.operaton.connector.gitlab.delegate.IssueUpdateDelegate;
import io.github.kthoms.operaton.connector.gitlab.delegate.MrCreateDelegate;
import io.github.kthoms.operaton.connector.gitlab.delegate.PipelineGetDelegate;
import io.github.kthoms.operaton.connector.gitlab.delegate.PipelineRunDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the GitLab accounts from {@code operaton.extensions.connector.gitlab.*}, the engine plugin that
 * hands them to the connectors, and the delegate beans {@code issueCreateDelegate}, {@code issueUpdateDelegate}, {@code commentCreateDelegate}, {@code mrCreateDelegate}, {@code pipelineRunDelegate}, {@code pipelineGetDelegate}. Active unless {@code enabled=false}; a missing account or an invalid
 * configuration stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(GitlabConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.gitlab", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GitlabConnectorProperties.class)
public class GitlabConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public GitlabAccountRegistry gitlabAccountRegistry(GitlabConnectorProperties properties) {
        return new GitlabAccountRegistry(
                properties.getAccounts(), properties.getDefaultAccount(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public GitlabConnectorPlugin gitlabConnectorPlugin(GitlabAccountRegistry registry) {
        return new GitlabConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public IssueCreateDelegate issueCreateDelegate(GitlabAccountRegistry registry) {
        return new IssueCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public IssueUpdateDelegate issueUpdateDelegate(GitlabAccountRegistry registry) {
        return new IssueUpdateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CommentCreateDelegate commentCreateDelegate(GitlabAccountRegistry registry) {
        return new CommentCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public MrCreateDelegate mrCreateDelegate(GitlabAccountRegistry registry) {
        return new MrCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PipelineRunDelegate pipelineRunDelegate(GitlabAccountRegistry registry) {
        return new PipelineRunDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PipelineGetDelegate pipelineGetDelegate(GitlabAccountRegistry registry) {
        return new PipelineGetDelegate(registry);
    }
}
