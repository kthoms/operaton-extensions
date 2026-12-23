/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import java.time.Duration;
import java.util.List;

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
        // the redirect URLs the fixtures and contract tests send
        config.setAllowedRedirectUrls(List.of("https://shop.example/", "https://example.com/ok"));
        return config;
    }
}
