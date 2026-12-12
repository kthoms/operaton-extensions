/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import java.net.URI;
import java.time.Duration;

/**
 * Configuration of the PagerDuty connector: the routing (integration) key, the Events API base URL
 * and the transport settings. A plain mutable bean so it binds from Spring Boot properties, XML or
 * code; {@link PagerDutyRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>The routing key is the integration key of a PagerDuty service. It is only ever read from
 * configuration, never from a process variable, and it does not appear in {@link #toString()}, logs
 * or exception messages.
 */
public class PagerDutyConfig {

    /** The default Events API base URL. */
    public static final String DEFAULT_BASE_URL = "https://events.pagerduty.com";

    private String routingKey;
    private String baseUrl = DEFAULT_BASE_URL;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);

    public String getRoutingKey() {
        return routingKey;
    }

    public void setRoutingKey(String routingKey) {
        this.routingKey = routingKey == null || routingKey.isBlank() ? null : routingKey.trim();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        String text = baseUrl == null || baseUrl.isBlank() ? null : baseUrl.trim();
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        this.baseUrl = text;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** A field-wise copy; every field is an immutable value. */
    PagerDutyConfig copy() {
        PagerDutyConfig copy = new PagerDutyConfig();
        copy.routingKey = routingKey;
        copy.baseUrl = baseUrl;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        return copy;
    }

    /**
     * Checks the configuration.
     *
     * @throws PagerDutyException naming the property that is missing or invalid
     */
    void validate() {
        if (routingKey == null) {
            throw new PagerDutyException("routing-key is required (the integration key of a PagerDuty service)");
        }
        for (int i = 0; i < routingKey.length(); i++) {
            char c = routingKey.charAt(i);
            if (c <= ' ' || c > '~') {
                throw new PagerDutyException(
                        "routing-key must consist of printable ASCII characters without spaces, was invalid");
            }
        }
        checkSecureUrl("base-url", baseUrl);
        checkPositive("connect-timeout", connectTimeout);
        checkPositive("request-timeout", requestTimeout);
        checkPositive("retry-delay", retryDelay);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new PagerDutyException("max-retries must be between 0 and 10, was " + maxRetries);
        }
    }

    private static void checkSecureUrl(String property, String value) {
        if (value == null) {
            throw new PagerDutyException(property + " is required");
        }
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            boolean https = "https".equals(uri.getScheme());
            boolean loopbackHttp = "http".equals(uri.getScheme())
                    && host != null
                    && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
            if (host == null
                    || !(https || loopbackHttp)
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException("an absolute https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new PagerDutyException(
                    property + " is not a valid absolute https URL without user info or query (http is accepted"
                            + " only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkPositive(String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new PagerDutyException(property + " must be a positive duration, was " + value);
        }
    }

    @Override
    public String toString() {
        return "PagerDutyConfig[baseUrl=" + baseUrl + ", connectTimeout=" + connectTimeout + ", requestTimeout="
                + requestTimeout + ", maxRetries=" + maxRetries + ", retryDelay=" + retryDelay
                + ", routingKey hidden]";
    }
}
