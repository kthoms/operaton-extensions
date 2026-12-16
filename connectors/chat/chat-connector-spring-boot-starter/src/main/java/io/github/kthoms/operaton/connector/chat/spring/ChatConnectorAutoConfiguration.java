/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.spring;

import io.github.kthoms.operaton.connector.chat.ChatChannelRegistry;
import io.github.kthoms.operaton.connector.chat.ChatConnectorPlugin;
import io.github.kthoms.operaton.connector.chat.delegate.ChatSendDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the chat channels from {@code operaton.extensions.connector.chat.*}, the engine plugin
 * that hands them to the {@code chat-send} connector, and the delegate bean {@code
 * chatSendDelegate}. Active as soon as at least one channel is configured; invalid configuration
 * stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(ChatConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.chat", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(ChatConnectorProperties.class)
public class ChatConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public ChatChannelRegistry chatChannelRegistry(ChatConnectorProperties properties) {
        return new ChatChannelRegistry(
                properties.getChannels(), properties.getDefaultConfig(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public ChatConnectorPlugin chatConnectorPlugin(ChatChannelRegistry registry) {
        return new ChatConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ChatSendDelegate chatSendDelegate(ChatChannelRegistry registry) {
        return new ChatSendDelegate(registry);
    }
}
