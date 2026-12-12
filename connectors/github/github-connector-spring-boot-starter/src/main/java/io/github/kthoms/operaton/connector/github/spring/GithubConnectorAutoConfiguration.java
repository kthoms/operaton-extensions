/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.spring;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.GithubConnectorPlugin;
import io.github.kthoms.operaton.connector.github.delegate.CommitStatusDelegate;
import io.github.kthoms.operaton.connector.github.delegate.IssueCloseDelegate;
import io.github.kthoms.operaton.connector.github.delegate.IssueCommentDelegate;
import io.github.kthoms.operaton.connector.github.delegate.IssueCreateDelegate;
import io.github.kthoms.operaton.connector.github.delegate.IssueLabelsAddDelegate;
import io.github.kthoms.operaton.connector.github.delegate.IssueUpdateDelegate;
import io.github.kthoms.operaton.connector.github.delegate.PrCreateDelegate;
import io.github.kthoms.operaton.connector.github.delegate.PrGetDelegate;
import io.github.kthoms.operaton.connector.github.delegate.ReleaseCreateDelegate;
import io.github.kthoms.operaton.connector.github.delegate.WorkflowDispatchDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the GitHub accounts from {@code operaton.extensions.connector.github.*}, the engine plugin that
 * hands them to the connectors, and the delegate beans {@code issueCreateDelegate}, {@code issueUpdateDelegate}, {@code issueCloseDelegate}, {@code issueCommentDelegate}, {@code issueLabelsAddDelegate}, {@code prCreateDelegate}, {@code prGetDelegate}, {@code commitStatusDelegate}, {@code workflowDispatchDelegate}, {@code releaseCreateDelegate}. Active as soon as at least one account is
 * configured; invalid configuration stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(GithubConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.github", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GithubConnectorProperties.class)
public class GithubConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public GithubAccountRegistry githubAccountRegistry(GithubConnectorProperties properties) {
        return new GithubAccountRegistry(
                properties.getAccounts(), properties.getDefaultAccount(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public GithubConnectorPlugin githubConnectorPlugin(GithubAccountRegistry registry) {
        return new GithubConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public IssueCreateDelegate issueCreateDelegate(GithubAccountRegistry registry) {
        return new IssueCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public IssueUpdateDelegate issueUpdateDelegate(GithubAccountRegistry registry) {
        return new IssueUpdateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public IssueCloseDelegate issueCloseDelegate(GithubAccountRegistry registry) {
        return new IssueCloseDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public IssueCommentDelegate issueCommentDelegate(GithubAccountRegistry registry) {
        return new IssueCommentDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public IssueLabelsAddDelegate issueLabelsAddDelegate(GithubAccountRegistry registry) {
        return new IssueLabelsAddDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PrCreateDelegate prCreateDelegate(GithubAccountRegistry registry) {
        return new PrCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PrGetDelegate prGetDelegate(GithubAccountRegistry registry) {
        return new PrGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CommitStatusDelegate commitStatusDelegate(GithubAccountRegistry registry) {
        return new CommitStatusDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowDispatchDelegate workflowDispatchDelegate(GithubAccountRegistry registry) {
        return new WorkflowDispatchDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ReleaseCreateDelegate releaseCreateDelegate(GithubAccountRegistry registry) {
        return new ReleaseCreateDelegate(registry);
    }
}
