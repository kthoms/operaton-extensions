/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Instance configurations for the tests, built from the WireMock port that {@link WireMockSupport} publishes. */
public final class TestInstances {

    public static final String EMAIL = "bot@example.test";
    public static final String API_TOKEN = "test-api-token-123";
    /** {@code base64(EMAIL ":" API_TOKEN)}. */
    public static final String BASIC = "Basic Ym90QGV4YW1wbGUudGVzdDp0ZXN0LWFwaS10b2tlbi0xMjM=";

    public static final String PAT = "test-pat-456";

    private TestInstances() {}

    static String base() {
        return System.getProperty("jira.test.wiremock");
    }

    public static JiraInstanceConfig cloud() {
        JiraInstanceConfig config = new JiraInstanceConfig();
        config.setDeployment("cloud");
        config.setBaseUrl(base());
        config.setEmail(EMAIL);
        config.setApiToken(API_TOKEN);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ZERO);
        return config;
    }

    /** A Data Center with a context path, to cover the base URL handling. */
    public static JiraInstanceConfig dataCenter() {
        JiraInstanceConfig config = new JiraInstanceConfig();
        config.setDeployment("data-center");
        config.setBaseUrl(base() + "/jira/");
        config.setPersonalAccessToken(PAT);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ZERO);
        return config;
    }

    /** Cloud with a single retry and a short accepted wait, to cover the rate limit handling. */
    public static JiraInstanceConfig limited() {
        JiraInstanceConfig config = cloud();
        config.setMaxRetries(1);
        config.setMaxRetryWait(Duration.ofSeconds(2));
        return config;
    }

    public static Map<String, JiraInstanceConfig> all() {
        Map<String, JiraInstanceConfig> instances = new LinkedHashMap<>();
        instances.put("cloud", cloud());
        instances.put("dc", dataCenter());
        instances.put("limited", limited());
        return instances;
    }
}
