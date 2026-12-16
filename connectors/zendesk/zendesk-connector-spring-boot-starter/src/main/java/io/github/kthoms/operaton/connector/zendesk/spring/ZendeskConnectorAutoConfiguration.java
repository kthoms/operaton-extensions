/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.spring;

import io.github.kthoms.operaton.connector.zendesk.ZendeskConnectorPlugin;
import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.delegate.AddCommentDelegate;
import io.github.kthoms.operaton.connector.zendesk.delegate.CreateTicketDelegate;
import io.github.kthoms.operaton.connector.zendesk.delegate.GetTicketDelegate;
import io.github.kthoms.operaton.connector.zendesk.delegate.SearchTicketsDelegate;
import io.github.kthoms.operaton.connector.zendesk.delegate.UpdateTicketDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Zendesk instances from {@code operaton.extensions.connector.zendesk.*}, the engine
 * plugin that hands them to the {@code zendesk-*} connectors, and one delegate bean per operation
 * ({@code zendeskCreateTicketDelegate}, {@code zendeskGetTicketDelegate}, {@code zendeskUpdateTicketDelegate},
 * {@code zendeskSearchTicketsDelegate}, {@code zendeskAddCommentDelegate}). Active unless
 * {@code enabled=false}; an application without a configured instance, or with an invalid one,
 * refuses to start.
 */
@AutoConfiguration
@ConditionalOnClass(ZendeskConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.zendesk", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ZendeskConnectorProperties.class)
public class ZendeskConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public ZendeskInstanceRegistry zendeskInstanceRegistry(ZendeskConnectorProperties properties) {
        return new ZendeskInstanceRegistry(
                properties.getInstances(), properties.getDefaultInstance(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public ZendeskConnectorPlugin zendeskConnectorPlugin(ZendeskInstanceRegistry registry) {
        return new ZendeskConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CreateTicketDelegate zendeskCreateTicketDelegate(ZendeskInstanceRegistry registry) {
        return new CreateTicketDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GetTicketDelegate zendeskGetTicketDelegate(ZendeskInstanceRegistry registry) {
        return new GetTicketDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UpdateTicketDelegate zendeskUpdateTicketDelegate(ZendeskInstanceRegistry registry) {
        return new UpdateTicketDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SearchTicketsDelegate zendeskSearchTicketsDelegate(ZendeskInstanceRegistry registry) {
        return new SearchTicketsDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AddCommentDelegate zendeskAddCommentDelegate(ZendeskInstanceRegistry registry) {
        return new AddCommentDelegate(registry);
    }
}
