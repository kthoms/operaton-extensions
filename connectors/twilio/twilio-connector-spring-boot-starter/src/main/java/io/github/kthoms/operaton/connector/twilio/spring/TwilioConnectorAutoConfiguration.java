/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.spring;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import io.github.kthoms.operaton.connector.twilio.TwilioConnectorPlugin;
import io.github.kthoms.operaton.connector.twilio.delegate.FetchMessageDelegate;
import io.github.kthoms.operaton.connector.twilio.delegate.SendMessageDelegate;
import io.github.kthoms.operaton.connector.twilio.delegate.VerifyCheckDelegate;
import io.github.kthoms.operaton.connector.twilio.delegate.VerifyStartDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Twilio accounts, the engine plugin and the four delegates ({@code sendMessageDelegate},
 * {@code fetchMessageDelegate}, {@code verifyStartDelegate}, {@code verifyCheckDelegate}). The connectors need no
 * bean: they come through the Connect SPI. Switch it off with {@code operaton.extensions.connector.twilio.enabled=false}.
 */
@AutoConfiguration
@ConditionalOnClass(TwilioConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.twilio", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(TwilioConnectorProperties.class)
public class TwilioConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public TwilioAccountRegistry twilioAccountRegistry(TwilioConnectorProperties properties) {
        return new TwilioAccountRegistry(
                properties.getAccounts(), properties.getDefaultAccount(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public TwilioConnectorPlugin twilioConnectorPlugin(TwilioAccountRegistry registry) {
        return new TwilioConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SendMessageDelegate sendMessageDelegate(TwilioAccountRegistry registry) {
        return new SendMessageDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FetchMessageDelegate fetchMessageDelegate(TwilioAccountRegistry registry) {
        return new FetchMessageDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public VerifyStartDelegate verifyStartDelegate(TwilioAccountRegistry registry) {
        return new VerifyStartDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public VerifyCheckDelegate verifyCheckDelegate(TwilioAccountRegistry registry) {
        return new VerifyCheckDelegate(registry);
    }
}
