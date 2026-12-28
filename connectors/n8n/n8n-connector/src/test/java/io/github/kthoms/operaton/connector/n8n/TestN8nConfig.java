/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import java.time.Duration;
import java.util.Map;

/** The configuration of the engine tests: throwaway secrets, two named webhooks and the WireMock base URL. */
public final class TestN8nConfig {

    public static final String API_KEY = "test-api-key-0123456789";
    public static final String WEBHOOK_HEADER = "X-Webhook-Token";
    public static final String WEBHOOK_TOKEN = "test-webhook-token-0123456789";

    private TestN8nConfig() {}

    public static N8nConfig config() {
        N8nConfig config = new N8nConfig();
        // engine tests that start no WireMock never call n8n; the port 1 URL still passes the validation
        config.setBaseUrl(System.getProperty("n8n.test.wiremock", "http://localhost:1"));
        config.setWebhooks(Map.of("onboarding", "onboarding-abc", "audit", "team/audit"));
        config.setWebhookHeaderName(WEBHOOK_HEADER);
        config.setWebhookHeaderValue(WEBHOOK_TOKEN);
        config.setApiKey(API_KEY);
        config.setMaxRetries(1);
        config.setRetryDelay(Duration.ofMillis(10));
        return config;
    }
}
