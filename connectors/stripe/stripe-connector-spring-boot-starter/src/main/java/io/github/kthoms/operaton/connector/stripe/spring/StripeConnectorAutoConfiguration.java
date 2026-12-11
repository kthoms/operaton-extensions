/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.spring;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.StripeConnectorPlugin;
import io.github.kthoms.operaton.connector.stripe.delegate.ChargeRetrieveDelegate;
import io.github.kthoms.operaton.connector.stripe.delegate.CheckoutSessionCreateDelegate;
import io.github.kthoms.operaton.connector.stripe.delegate.CustomerCreateDelegate;
import io.github.kthoms.operaton.connector.stripe.delegate.CustomerRetrieveDelegate;
import io.github.kthoms.operaton.connector.stripe.delegate.InvoiceRetrieveDelegate;
import io.github.kthoms.operaton.connector.stripe.delegate.PaymentIntentCreateDelegate;
import io.github.kthoms.operaton.connector.stripe.delegate.PaymentIntentRetrieveDelegate;
import io.github.kthoms.operaton.connector.stripe.delegate.RefundCreateDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Stripe accounts from {@code operaton.extensions.connector.stripe.*}, the engine plugin that hands
 * them to the connectors, and the delegate beans {@code customerCreateDelegate}, {@code customerRetrieveDelegate}, {@code paymentIntentCreateDelegate}, {@code paymentIntentRetrieveDelegate}, {@code refundCreateDelegate}, {@code chargeRetrieveDelegate}, {@code invoiceRetrieveDelegate}, {@code checkoutSessionCreateDelegate}. Active on the class path unless
 * {@code enabled} is {@code false}; without an account, or with invalid configuration, the application does not
 * start.
 */
@AutoConfiguration
@ConditionalOnClass(StripeConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.stripe", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(StripeConnectorProperties.class)
public class StripeConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public StripeAccountRegistry stripeAccountRegistry(StripeConnectorProperties properties) {
        return new StripeAccountRegistry(
                properties.getAccounts(), properties.getDefaultAccount(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public StripeConnectorPlugin stripeConnectorPlugin(StripeAccountRegistry registry) {
        return new StripeConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CustomerCreateDelegate customerCreateDelegate(StripeAccountRegistry registry) {
        return new CustomerCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CustomerRetrieveDelegate customerRetrieveDelegate(StripeAccountRegistry registry) {
        return new CustomerRetrieveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PaymentIntentCreateDelegate paymentIntentCreateDelegate(StripeAccountRegistry registry) {
        return new PaymentIntentCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PaymentIntentRetrieveDelegate paymentIntentRetrieveDelegate(StripeAccountRegistry registry) {
        return new PaymentIntentRetrieveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public RefundCreateDelegate refundCreateDelegate(StripeAccountRegistry registry) {
        return new RefundCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public ChargeRetrieveDelegate chargeRetrieveDelegate(StripeAccountRegistry registry) {
        return new ChargeRetrieveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public InvoiceRetrieveDelegate invoiceRetrieveDelegate(StripeAccountRegistry registry) {
        return new InvoiceRetrieveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CheckoutSessionCreateDelegate checkoutSessionCreateDelegate(StripeAccountRegistry registry) {
        return new CheckoutSessionCreateDelegate(registry);
    }
}
