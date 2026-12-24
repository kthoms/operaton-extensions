/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.spring;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingPlugin;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.delegate.AccountsListDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.BalancesReadDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentCreateDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentExpiryDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentRenewDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentStatusDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.InstitutionsListDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.TransactionsReadDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the connections from {@code operaton.extensions.connector.open-banking.*}, the engine plugin that hands
 * them to the connectors, and the delegate beans {@code institutionsListDelegate}, {@code consentCreateDelegate}, {@code consentStatusDelegate}, {@code accountsListDelegate}, {@code balancesReadDelegate}, {@code transactionsReadDelegate}, {@code consentExpiryDelegate}, {@code consentRenewDelegate}. Active on the class path unless {@code enabled} is
 * {@code false}; without a connection, or with invalid configuration, the application does not start.
 */
@AutoConfiguration
@ConditionalOnClass(OpenBankingPlugin.class)
@ConditionalOnProperty(prefix = OpenBankingProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(OpenBankingProperties.class)
public class OpenBankingAutoConfiguration {

    /**
     * The registry of the configured connections; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the registry
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenBankingRegistry openBankingRegistry(OpenBankingProperties properties) {
        return properties.toRegistry();
    }

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param registry the registry
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenBankingPlugin openBankingPlugin(OpenBankingRegistry registry) {
        return new OpenBankingPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public InstitutionsListDelegate institutionsListDelegate(OpenBankingRegistry registry) {
        return new InstitutionsListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ConsentCreateDelegate consentCreateDelegate(OpenBankingRegistry registry) {
        return new ConsentCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ConsentStatusDelegate consentStatusDelegate(OpenBankingRegistry registry) {
        return new ConsentStatusDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AccountsListDelegate accountsListDelegate(OpenBankingRegistry registry) {
        return new AccountsListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public BalancesReadDelegate balancesReadDelegate(OpenBankingRegistry registry) {
        return new BalancesReadDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public TransactionsReadDelegate transactionsReadDelegate(OpenBankingRegistry registry) {
        return new TransactionsReadDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ConsentExpiryDelegate consentExpiryDelegate(OpenBankingRegistry registry) {
        return new ConsentExpiryDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ConsentRenewDelegate consentRenewDelegate(OpenBankingRegistry registry) {
        return new ConsentRenewDelegate(registry);
    }
}
