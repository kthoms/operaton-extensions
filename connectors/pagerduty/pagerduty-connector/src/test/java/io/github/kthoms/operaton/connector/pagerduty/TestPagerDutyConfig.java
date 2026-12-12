/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import java.time.Duration;

/** The configuration of the engine tests: a throwaway routing key and the WireMock base URL. */
public final class TestPagerDutyConfig {

    private TestPagerDutyConfig() {}

    public static PagerDutyConfig config() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        config.setBaseUrl(System.getProperty("pagerduty.test.wiremock"));
        config.setMaxRetries(1);
        config.setRetryDelay(Duration.ofMillis(10));
        return config;
    }
}
