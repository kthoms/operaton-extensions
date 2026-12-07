/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.spring;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.GraphConnectorPlugin;
import io.github.kthoms.operaton.connector.msgraph.InMemoryRefreshTokenStore;
import io.github.kthoms.operaton.connector.msgraph.RefreshTokenStore;
import io.github.kthoms.operaton.connector.msgraph.delegate.DriveDownloadDelegate;
import io.github.kthoms.operaton.connector.msgraph.delegate.DriveListDelegate;
import io.github.kthoms.operaton.connector.msgraph.delegate.DriveUploadDelegate;
import io.github.kthoms.operaton.connector.msgraph.delegate.MailSendDelegate;
import io.github.kthoms.operaton.connector.msgraph.delegate.PlannerCreateTaskDelegate;
import io.github.kthoms.operaton.connector.msgraph.delegate.TeamsPostMessageDelegate;
import io.github.kthoms.operaton.connector.msgraph.delegate.TodoCreateTaskDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Microsoft Graph accounts from {@code operaton.extensions.connector.msgraph.*}, the engine
 * plugin that hands them to the connectors, and the delegate beans {@code mailSendDelegate}, {@code
 * driveUploadDelegate}, {@code driveDownloadDelegate}, {@code driveListDelegate}, {@code
 * teamsPostMessageDelegate}, {@code plannerCreateTaskDelegate} and {@code todoCreateTaskDelegate}. Active as
 * soon as at least one account is configured; invalid configuration stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(GraphConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.msgraph", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GraphConnectorProperties.class)
public class GraphConnectorAutoConfiguration {

    /** Keeps rotated refresh tokens in memory; define a {@link RefreshTokenStore} bean to persist them. */
    @Bean
    @ConditionalOnMissingBean
    public RefreshTokenStore graphRefreshTokenStore() {
        return new InMemoryRefreshTokenStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public GraphAccountRegistry graphAccountRegistry(GraphConnectorProperties properties, RefreshTokenStore store) {
        return new GraphAccountRegistry(
                properties.getAccounts(), properties.getDefaultAccount(), store, properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public GraphConnectorPlugin graphConnectorPlugin(GraphAccountRegistry registry) {
        return new GraphConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public MailSendDelegate mailSendDelegate(GraphAccountRegistry registry) {
        return new MailSendDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DriveUploadDelegate driveUploadDelegate(GraphAccountRegistry registry) {
        return new DriveUploadDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DriveDownloadDelegate driveDownloadDelegate(GraphAccountRegistry registry) {
        return new DriveDownloadDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DriveListDelegate driveListDelegate(GraphAccountRegistry registry) {
        return new DriveListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public TeamsPostMessageDelegate teamsPostMessageDelegate(GraphAccountRegistry registry) {
        return new TeamsPostMessageDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PlannerCreateTaskDelegate plannerCreateTaskDelegate(GraphAccountRegistry registry) {
        return new PlannerCreateTaskDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public TodoCreateTaskDelegate todoCreateTaskDelegate(GraphAccountRegistry registry) {
        return new TodoCreateTaskDelegate(registry);
    }
}
