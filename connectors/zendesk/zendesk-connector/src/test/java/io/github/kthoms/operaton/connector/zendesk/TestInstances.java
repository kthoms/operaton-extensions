/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Instance configurations for the tests, built from the WireMock port that {@link WireMockSupport} publishes. */
public final class TestInstances {

    public static final String EMAIL = "bot@example.test";
    public static final String API_TOKEN = "test-api-token-123";
    /** {@code base64(EMAIL "/token:" API_TOKEN)}. */
    public static final String BASIC = "Basic Ym90QGV4YW1wbGUudGVzdC90b2tlbjp0ZXN0LWFwaS10b2tlbi0xMjM=";

    public static final String OAUTH = "test-oauth-456";

    private TestInstances() {}

    static String base() {
        return System.getProperty("zendesk.test.wiremock");
    }

    /** API token authentication; the base URL is the WireMock server. */
    public static ZendeskInstanceConfig token() {
        ZendeskInstanceConfig config = new ZendeskInstanceConfig();
        config.setBaseUrl(base());
        config.setEmail(EMAIL);
        config.setApiToken(API_TOKEN);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ZERO);
        return config;
    }

    /** OAuth access token (bearer), with a base URL that carries a path prefix to cover the base URL handling. */
    public static ZendeskInstanceConfig oauth() {
        ZendeskInstanceConfig config = new ZendeskInstanceConfig();
        config.setBaseUrl(base() + "/proxy/");
        config.setOauthAccessToken(OAUTH);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ZERO);
        return config;
    }

    /** Token authentication with a single retry and a short accepted wait, to cover the rate limit handling. */
    public static ZendeskInstanceConfig limited() {
        ZendeskInstanceConfig config = token();
        config.setMaxRetries(1);
        config.setMaxRetryWait(Duration.ofSeconds(2));
        return config;
    }

    public static Map<String, ZendeskInstanceConfig> all() {
        Map<String, ZendeskInstanceConfig> instances = new LinkedHashMap<>();
        instances.put("token", token());
        instances.put("oauth", oauth());
        instances.put("limited", limited());
        return instances;
    }
}
