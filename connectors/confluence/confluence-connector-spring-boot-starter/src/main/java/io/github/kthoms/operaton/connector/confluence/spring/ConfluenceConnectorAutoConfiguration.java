/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.spring;

import io.github.kthoms.operaton.connector.confluence.ConfluenceConnectorPlugin;
import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.delegate.AddAttachmentDelegate;
import io.github.kthoms.operaton.connector.confluence.delegate.AddCommentDelegate;
import io.github.kthoms.operaton.connector.confluence.delegate.CreatePageDelegate;
import io.github.kthoms.operaton.connector.confluence.delegate.GetPageDelegate;
import io.github.kthoms.operaton.connector.confluence.delegate.SearchDelegate;
import io.github.kthoms.operaton.connector.confluence.delegate.UpdatePageDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Confluence instances from {@code operaton.extensions.connector.confluence.*}, the engine
 * plugin that hands them to the {@code confluence-*} connectors, and one delegate bean per operation
 * ({@code confluenceCreatePageDelegate}, {@code confluenceGetPageDelegate}, {@code confluenceUpdatePageDelegate},
 * {@code confluenceSearchDelegate}, {@code confluenceAddCommentDelegate}, {@code
 * confluenceAddAttachmentDelegate}). Active unless
 * {@code enabled=false}; an application without a configured instance, or with an invalid one,
 * refuses to start.
 */
@AutoConfiguration
@ConditionalOnClass(ConfluenceConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.confluence", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ConfluenceConnectorProperties.class)
public class ConfluenceConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public ConfluenceInstanceRegistry confluenceInstanceRegistry(ConfluenceConnectorProperties properties) {
        return new ConfluenceInstanceRegistry(
                properties.getInstances(), properties.getDefaultInstance(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public ConfluenceConnectorPlugin confluenceConnectorPlugin(ConfluenceInstanceRegistry registry) {
        return new ConfluenceConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CreatePageDelegate confluenceCreatePageDelegate(ConfluenceInstanceRegistry registry) {
        return new CreatePageDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GetPageDelegate confluenceGetPageDelegate(ConfluenceInstanceRegistry registry) {
        return new GetPageDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UpdatePageDelegate confluenceUpdatePageDelegate(ConfluenceInstanceRegistry registry) {
        return new UpdatePageDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SearchDelegate confluenceSearchDelegate(ConfluenceInstanceRegistry registry) {
        return new SearchDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AddCommentDelegate confluenceAddCommentDelegate(ConfluenceInstanceRegistry registry) {
        return new AddCommentDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AddAttachmentDelegate confluenceAddAttachmentDelegate(ConfluenceInstanceRegistry registry) {
        return new AddAttachmentDelegate(registry);
    }
}
