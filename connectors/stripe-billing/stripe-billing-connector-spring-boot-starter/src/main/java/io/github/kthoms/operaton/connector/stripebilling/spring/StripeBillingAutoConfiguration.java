/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling.spring;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.StripeBillingPlugin;
import io.github.kthoms.operaton.connector.stripebilling.delegate.PaymentIntentCancelDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.PaymentIntentCaptureDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.PayoutCreateDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.PayoutRetrieveDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.SubscriptionCancelAtPeriodEndDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.SubscriptionCancelDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.SubscriptionCreateDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.SubscriptionRetrieveDelegate;
import io.github.kthoms.operaton.connector.stripebilling.delegate.SubscriptionUpdateDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Stripe Billing accounts from {@code operaton.extensions.connector.stripe-billing.*}, the engine plugin that hands
 * them to the connectors, and the delegate beans {@code subscriptionCreateDelegate}, {@code subscriptionUpdateDelegate}, {@code subscriptionCancelDelegate}, {@code subscriptionCancelAtPeriodEndDelegate}, {@code subscriptionRetrieveDelegate}, {@code paymentIntentCaptureDelegate}, {@code paymentIntentCancelDelegate}, {@code payoutCreateDelegate}, {@code payoutRetrieveDelegate}. Active on the class path unless
 * {@code enabled} is {@code false}; without an account, or with invalid configuration, the application does not
 * start.
 */
@AutoConfiguration
@ConditionalOnClass(StripeBillingPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.stripe-billing", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(StripeBillingProperties.class)
public class StripeBillingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public StripeAccountRegistry stripeBillingAccountRegistry(StripeBillingProperties properties) {
        return new StripeAccountRegistry(
                properties.getAccounts(), properties.getDefaultAccount(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public StripeBillingPlugin stripeBillingPlugin(StripeAccountRegistry registry) {
        return new StripeBillingPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SubscriptionCreateDelegate subscriptionCreateDelegate(StripeAccountRegistry registry) {
        return new SubscriptionCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SubscriptionUpdateDelegate subscriptionUpdateDelegate(StripeAccountRegistry registry) {
        return new SubscriptionUpdateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SubscriptionCancelDelegate subscriptionCancelDelegate(StripeAccountRegistry registry) {
        return new SubscriptionCancelDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SubscriptionCancelAtPeriodEndDelegate subscriptionCancelAtPeriodEndDelegate(StripeAccountRegistry registry) {
        return new SubscriptionCancelAtPeriodEndDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SubscriptionRetrieveDelegate subscriptionRetrieveDelegate(StripeAccountRegistry registry) {
        return new SubscriptionRetrieveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PaymentIntentCaptureDelegate paymentIntentCaptureDelegate(StripeAccountRegistry registry) {
        return new PaymentIntentCaptureDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PaymentIntentCancelDelegate paymentIntentCancelDelegate(StripeAccountRegistry registry) {
        return new PaymentIntentCancelDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PayoutCreateDelegate payoutCreateDelegate(StripeAccountRegistry registry) {
        return new PayoutCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public PayoutRetrieveDelegate payoutRetrieveDelegate(StripeAccountRegistry registry) {
        return new PayoutRetrieveDelegate(registry);
    }
}
