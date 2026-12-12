/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.spring;

import io.github.kthoms.operaton.connector.jira.JiraConnectorPlugin;
import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.delegate.AddCommentDelegate;
import io.github.kthoms.operaton.connector.jira.delegate.AssignIssueDelegate;
import io.github.kthoms.operaton.connector.jira.delegate.CreateIssueDelegate;
import io.github.kthoms.operaton.connector.jira.delegate.GetIssueDelegate;
import io.github.kthoms.operaton.connector.jira.delegate.SearchIssuesDelegate;
import io.github.kthoms.operaton.connector.jira.delegate.TransitionIssueDelegate;
import io.github.kthoms.operaton.connector.jira.delegate.UpdateIssueDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Jira instances from {@code operaton.extensions.connector.jira.*}, the engine
 * plugin that hands them to the {@code jira-*} connectors, and one delegate bean per operation
 * ({@code jiraCreateIssueDelegate}, {@code jiraGetIssueDelegate}, {@code jiraUpdateIssueDelegate},
 * {@code jiraSearchIssuesDelegate}, {@code jiraTransitionIssueDelegate}, {@code
 * jiraAddCommentDelegate}, {@code jiraAssignIssueDelegate}). Active unless
 * {@code enabled=false}; an application without a configured instance, or with an invalid one,
 * refuses to start.
 */
@AutoConfiguration
@ConditionalOnClass(JiraConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.jira", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(JiraConnectorProperties.class)
public class JiraConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public JiraInstanceRegistry jiraInstanceRegistry(JiraConnectorProperties properties) {
        return new JiraInstanceRegistry(
                properties.getInstances(), properties.getDefaultInstance(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public JiraConnectorPlugin jiraConnectorPlugin(JiraInstanceRegistry registry) {
        return new JiraConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CreateIssueDelegate jiraCreateIssueDelegate(JiraInstanceRegistry registry) {
        return new CreateIssueDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GetIssueDelegate jiraGetIssueDelegate(JiraInstanceRegistry registry) {
        return new GetIssueDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UpdateIssueDelegate jiraUpdateIssueDelegate(JiraInstanceRegistry registry) {
        return new UpdateIssueDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SearchIssuesDelegate jiraSearchIssuesDelegate(JiraInstanceRegistry registry) {
        return new SearchIssuesDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public TransitionIssueDelegate jiraTransitionIssueDelegate(JiraInstanceRegistry registry) {
        return new TransitionIssueDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AddCommentDelegate jiraAddCommentDelegate(JiraInstanceRegistry registry) {
        return new AddCommentDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AssignIssueDelegate jiraAssignIssueDelegate(JiraInstanceRegistry registry) {
        return new AssignIssueDelegate(registry);
    }
}
