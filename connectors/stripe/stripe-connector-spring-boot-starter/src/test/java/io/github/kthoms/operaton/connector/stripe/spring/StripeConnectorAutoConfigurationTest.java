/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.spring;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class StripeConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.stripe.";
    private static final String[] ACCOUNT = {P + "accounts.shop.api-key=sk_test_abc123"};

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(StripeConnectorAutoConfiguration.class));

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
                        P + "accounts.shop.allowed-routing-parameters=transfer_data,on_behalf_of",
                        P + "accounts.shop.allowed-redirect-urls[0]=https://shop.example.com/checkout",
                        P + "accounts.platform.api-key=rk_live_abc123",
                        P + "accounts.platform.stripe-account=acct_1Abc23")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(StripeConnectorPlugin.class)
                            .hasSingleBean(CustomerCreateDelegate.class)
                            .hasSingleBean(CustomerRetrieveDelegate.class)
                            .hasSingleBean(PaymentIntentCreateDelegate.class)
                            .hasSingleBean(PaymentIntentRetrieveDelegate.class)
                            .hasSingleBean(RefundCreateDelegate.class)
                            .hasSingleBean(ChargeRetrieveDelegate.class)
                            .hasSingleBean(InvoiceRetrieveDelegate.class)
                            .hasSingleBean(CheckoutSessionCreateDelegate.class);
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
                    assertThat(registry.account("shop").config().getAllowedRoutingParameters())
                            .containsExactly("transfer_data", "on_behalf_of");
                    assertThat(registry.account("shop").config().getAllowedRedirectUrls())
                            .containsExactly("https://shop.example.com/checkout");
                    assertThat(registry.account("platform").config().getAllowedRoutingParameters())
                            .isEmpty();
                    assertThat(registry.account("platform").config().getAllowedRedirectUrls())
                            .isEmpty();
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
    void canBeSwitchedOff() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(StripeConnectorPlugin.class));
    }
}
