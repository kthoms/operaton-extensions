/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling.spring;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class StripeBillingAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.stripe-billing.";
    private static final String[] ACCOUNT = {P + "accounts.shop.api-key=sk_test_abc123"};

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(StripeBillingAutoConfiguration.class));

    @Test
    void bindsAccountsAndRegistersPluginAndEveryDelegate() {
        runner.withPropertyValues(
                        P + "default-account=shop",
                        P + "accounts.shop.api-key=sk_test_abc123",
                        P + "accounts.shop.base-url=http://localhost:12111",
                        P + "accounts.shop.api-version=2025-06-30.basil",
                        P + "accounts.shop.request-timeout=PT10S",
                        P + "accounts.shop.max-retries=4",
                        P + "accounts.shop.max-response-bytes=2048",
                        P + "accounts.platform.api-key=rk_live_abc123",
                        P + "accounts.platform.stripe-account=acct_1Abc23")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(StripeBillingPlugin.class)
                            .hasSingleBean(SubscriptionCreateDelegate.class)
                            .hasSingleBean(SubscriptionUpdateDelegate.class)
                            .hasSingleBean(SubscriptionCancelDelegate.class)
                            .hasSingleBean(SubscriptionCancelAtPeriodEndDelegate.class)
                            .hasSingleBean(SubscriptionRetrieveDelegate.class)
                            .hasSingleBean(PaymentIntentCaptureDelegate.class)
                            .hasSingleBean(PaymentIntentCancelDelegate.class)
                            .hasSingleBean(PayoutCreateDelegate.class)
                            .hasSingleBean(PayoutRetrieveDelegate.class);
                    StripeAccountRegistry registry = context.getBean(StripeAccountRegistry.class);
                    assertThat(registry.account(null).account()).isEqualTo("shop");
                    assertThat(registry.account("shop").config().getBaseUrl()).isEqualTo("http://localhost:12111");
                    assertThat(registry.account("shop").config().getApiVersion())
                            .isEqualTo("2025-06-30.basil");
                    assertThat(registry.account("shop").config().getRequestTimeout())
                            .isEqualTo(Duration.ofSeconds(10));
                    assertThat(registry.account("shop").config().getMaxRetries())
                            .isEqualTo(4);
                    assertThat(registry.account("shop").config().getMaxResponseBytes())
                            .isEqualTo(2048);
                    assertThat(registry.account("platform").config().getStripeAccount())
                            .isEqualTo("acct_1Abc23");
                    assertThat(registry.account("platform").config().getBaseUrl())
                            .isEqualTo("https://api.stripe.com");
                });
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndCanBeRaisedTo4000() {
        runner.withPropertyValues(ACCOUNT)
                .run(context -> assertThat(
                                context.getBean(StripeAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(StripeAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void refusesToStartWithAStringVariableLimitOutsideOneTo4000(int limit) {
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(P + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void refusesToStartWithoutAnAccount() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Stripe account configured"));
    }

    @Test
    void refusesToStartWithAnInvalidKeyWithoutQuotingIt() {
        runner.withPropertyValues(P + "accounts.shop.api-key=pk_test_publishable1")
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable failure = context.getStartupFailure();
                    assertThat(failure)
                            .hasStackTraceContaining(
                                    "Stripe account 'shop': api-key is not a secret or restricted key");
                    assertThat(failure.toString()).doesNotContain("pk_test_publishable1");
                });
    }

    @Test
    void refusesToStartWithCleartextHttpToARemoteHost() {
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(P + "accounts.shop.base-url=http://stripe-proxy.internal:8080")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("uses plain http"));
    }

    @Test
    void bindsTheMoneyMovementSettingsAndDefaultsThemToOff() {
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(P + "accounts.payouts.api-key=rk_live_abc123")
                .withPropertyValues(
                        P + "default-account=payouts",
                        P + "accounts.payouts.payouts-enabled=true",
                        P + "accounts.payouts.max-payout-amount=500000",
                        P + "accounts.payouts.allowed-routing-parameters=destination,transfer_data")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    StripeAccountRegistry registry = context.getBean(StripeAccountRegistry.class);
                    assertThat(registry.account("shop").config().isPayoutsEnabled())
                            .isFalse();
                    assertThat(registry.account("shop").config().getMaxPayoutAmount())
                            .isNull();
                    assertThat(registry.account("shop").config().getAllowedRoutingParameters())
                            .isEmpty();
                    assertThat(registry.account("payouts").config().isPayoutsEnabled())
                            .isTrue();
                    assertThat(registry.account("payouts").config().getMaxPayoutAmount())
                            .isEqualTo(500000L);
                    assertThat(registry.account("payouts").config().getAllowedRoutingParameters())
                            .containsExactly("destination", "transfer_data");
                });
    }

    @Test
    void refusesToStartWhenAnAccountThatAllowsRoutingIsNotTheDefaultAccount() {
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(
                        P + "accounts.payouts.api-key=rk_live_abc123",
                        P + "default-account=shop",
                        P + "accounts.payouts.allowed-routing-parameters=transfer_data")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("'payouts' sets allowed-routing-parameters")
                        .hasStackTraceContaining("must be the default-account"));
    }

    @Test
    void refusesToStartWithAnUnknownRoutingParameterWithoutQuotingIt() {
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(P + "accounts.shop.allowed-routing-parameters=destination,sk_live_misplaced9")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("allowed-routing-parameters lists a name that is not one of");
                    assertThat(context.getStartupFailure().toString()).doesNotContain("sk_live_misplaced9");
                });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(StripeBillingPlugin.class));
    }
}
