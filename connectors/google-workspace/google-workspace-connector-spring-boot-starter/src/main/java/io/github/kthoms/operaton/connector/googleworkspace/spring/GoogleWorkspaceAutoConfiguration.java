/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.spring;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspacePlugin;
import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceRegistry;
import io.github.kthoms.operaton.connector.googleworkspace.delegate.GoogleWorkspaceDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Google accounts from {@code operaton.extensions.connector.google-workspace.*}, the
 * engine plugin that hands them to the {@code google-workspace} connector, and the delegate bean
 * {@code googleWorkspaceDelegate}. Active as soon as the starter is on the classpath; invalid or
 * missing configuration stops the application at startup. Set {@code
 * operaton.extensions.connector.google-workspace.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(GoogleWorkspacePlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.connector.google-workspace",
        name = "enabled",
        matchIfMissing = true)
@EnableConfigurationProperties(GoogleWorkspaceProperties.class)
public class GoogleWorkspaceAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public GoogleWorkspaceRegistry googleWorkspaceRegistry(GoogleWorkspaceProperties properties) {
        return new GoogleWorkspaceRegistry(
                properties.getAccounts(), properties.getDefaultAccount(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public GoogleWorkspacePlugin googleWorkspacePlugin(GoogleWorkspaceRegistry registry) {
        return new GoogleWorkspacePlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GoogleWorkspaceDelegate googleWorkspaceDelegate(GoogleWorkspaceRegistry registry) {
        return new GoogleWorkspaceDelegate(registry);
    }
}
