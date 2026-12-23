/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import java.time.Duration;

/** Account configurations of the tests, built from the ports that {@link StripeStubs} publishes; see operaton.cfg.xml. */
public final class TestAccounts {

    public static final String API_KEY = "sk_test_enginetest123";

    private TestAccounts() {}

    /** The account whose base URL is the WireMock server. Short retry waits so the tests do not sleep. */
    public static StripeAccountConfig wiremock() {
        return config(System.getProperty("stripe.test.wiremock"));
    }

    /** The account whose base URL is the stripe-mock container. */
    public static StripeAccountConfig stripeMock() {
        return config(System.getProperty("stripe.test.stripemock"));
    }

    static StripeAccountConfig config(String baseUrl) {
        if (baseUrl == null) {
            throw new IllegalStateException("the stubs are not started: touch StripeStubs before the engine is built");
        }
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey(API_KEY);
        config.setBaseUrl(baseUrl);
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(1));
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setPayoutsEnabled(true); // the payout tests run on these accounts; the switch has its own tests
        return config;
    }
}
