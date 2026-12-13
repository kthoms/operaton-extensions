/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.spring;

import io.github.kthoms.operaton.connector.pagerduty.PagerDutyConfig;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.pagerduty.*}; they only map onto the plugin's
 * configuration, which validates them at startup. The defaults are those of {@link
 * PagerDutyConfig}.
 */
@ConfigurationProperties("operaton.extensions.connector.pagerduty")
public class PagerDutyProperties {

    private static final PagerDutyConfig DEFAULTS = new PagerDutyConfig();

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The integration (routing) key of the PagerDuty service; required. */
    private String routingKey;

    /** The Events API base URL. */
    private String baseUrl = DEFAULTS.getBaseUrl();

    /** The connect timeout. */
    private Duration connectTimeout = DEFAULTS.getConnectTimeout();

    /** The timeout of one HTTP request. */
    private Duration requestTimeout = DEFAULTS.getRequestTimeout();

    /** The retries after a retryable failure, 0 to 10. */
    private int maxRetries = DEFAULTS.getMaxRetries();

    /** The base delay between retries. */
    private Duration retryDelay = DEFAULTS.getRetryDelay();

    /** The longest Retry-After or backoff wait; a longer one fails the call at once. */
    private Duration maxRetryWait = DEFAULTS.getMaxRetryWait();

    /** The bound of a whole operation including retries and waits; at least the request timeout. */
    private Duration maxCallDuration = DEFAULTS.getMaxCallDuration();

    /** The longest string stored as a process variable, 1 to 4000. */
    private int stringVariableLimit = DEFAULTS.getStringVariableLimit();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getRoutingKey() {
        return routingKey;
    }

    public void setRoutingKey(String routingKey) {
        this.routingKey = routingKey;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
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

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * Maps the properties onto a plugin configuration; the values are only copied, validation is
     * the registry's.
     *
     * @return the configuration
     */
    public PagerDutyConfig toConfig() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey(routingKey);
        config.setBaseUrl(baseUrl);
        config.setConnectTimeout(connectTimeout);
        config.setRequestTimeout(requestTimeout);
        config.setMaxRetries(maxRetries);
        config.setRetryDelay(retryDelay);
        config.setMaxRetryWait(maxRetryWait);
        config.setMaxCallDuration(maxCallDuration);
        config.setStringVariableLimit(stringVariableLimit);
        return config;
    }
}
