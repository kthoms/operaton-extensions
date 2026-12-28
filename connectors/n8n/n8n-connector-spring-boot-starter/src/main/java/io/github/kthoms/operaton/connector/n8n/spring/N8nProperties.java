/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Structure copied from connectors/pagerduty (PagerDutyProperties.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n.spring;

import io.github.kthoms.operaton.connector.n8n.CallbackConfig;
import io.github.kthoms.operaton.connector.n8n.N8nConfig;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.n8n.*}; they only map onto the plugin's
 * configuration, which validates them at startup. The defaults are those of {@link N8nConfig}.
 */
@ConfigurationProperties(N8nProperties.PREFIX)
public class N8nProperties {

    /** The prefix of every property. */
    public static final String PREFIX = "operaton.extensions.connector.n8n";

    private static final N8nConfig DEFAULTS = new N8nConfig();
    private static final CallbackConfig CALLBACK_DEFAULTS = new CallbackConfig();

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The root URL of the n8n instance; required. */
    private String baseUrl;

    /** Accept a plain http base URL for a host other than localhost. */
    private boolean allowInsecureHttp;

    /** The named webhooks: name to the path of the Webhook node (without /webhook/). */
    private Map<String, String> webhooks = new LinkedHashMap<>();

    /** The name of a header every webhook call carries (n8n's Header Auth), with webhook-header-value. */
    private String webhookHeaderName;

    /** The value of that header; a secret. */
    private String webhookHeaderValue;

    /** The n8n public API key (X-N8N-API-KEY); needed by get-execution only. */
    private String apiKey;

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

    /** The signed callback endpoint; off unless callback.enabled is true. */
    private final Callback callback = new Callback();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public Map<String, String> getWebhooks() {
        return webhooks;
    }

    public void setWebhooks(Map<String, String> webhooks) {
        this.webhooks = webhooks;
    }

    public String getWebhookHeaderName() {
        return webhookHeaderName;
    }

    public void setWebhookHeaderName(String webhookHeaderName) {
        this.webhookHeaderName = webhookHeaderName;
    }

    public String getWebhookHeaderValue() {
        return webhookHeaderValue;
    }

    public void setWebhookHeaderValue(String webhookHeaderValue) {
        this.webhookHeaderValue = webhookHeaderValue;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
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

    public Callback getCallback() {
        return callback;
    }

    /**
     * Maps the properties onto a plugin configuration; the values are only copied, validation is the
     * registry's.
     *
     * @return the configuration
     */
    public N8nConfig toConfig() {
        N8nConfig config = new N8nConfig();
        config.setBaseUrl(baseUrl);
        config.setAllowInsecureHttp(allowInsecureHttp);
        config.setWebhooks(webhooks);
        config.setWebhookHeaderName(webhookHeaderName);
        config.setWebhookHeaderValue(webhookHeaderValue);
        config.setApiKey(apiKey);
        config.setConnectTimeout(connectTimeout);
        config.setRequestTimeout(requestTimeout);
        config.setMaxRetries(maxRetries);
        config.setRetryDelay(retryDelay);
        config.setMaxRetryWait(maxRetryWait);
        config.setMaxCallDuration(maxCallDuration);
        config.setStringVariableLimit(stringVariableLimit);
        return config;
    }

    /** Properties {@code operaton.extensions.connector.n8n.callback.*}. */
    public static class Callback {

        /** Whether the signed callback endpoint is registered; off by default. */
        private boolean enabled;

        /** The URL path of the endpoint; starts with '/', does not end with '/'. */
        private String path = "/operaton-n8n/callback";

        /** The shared secret n8n signs callbacks with; at least 32 characters. */
        private String secret;

        /** The accepted difference between the callback timestamp and the server clock. */
        private Duration timestampTolerance = CALLBACK_DEFAULTS.getTimestampTolerance();

        /** How many accepted signatures are remembered to answer a repeat as a duplicate. */
        private int rememberedSignatures = CALLBACK_DEFAULTS.getRememberedSignatures();

        /** The longest string a callback may set as a variable, 1 to 4000. */
        private int stringVariableLimit = CALLBACK_DEFAULTS.getStringVariableLimit();

        /** The message names a callback may correlate. */
        private Set<String> allowedMessages = new LinkedHashSet<>();

        /** The process definition keys a callback may start. */
        private Set<String> allowedProcessDefinitions = new LinkedHashSet<>();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public Duration getTimestampTolerance() {
            return timestampTolerance;
        }

        public void setTimestampTolerance(Duration timestampTolerance) {
            this.timestampTolerance = timestampTolerance;
        }

        public int getRememberedSignatures() {
            return rememberedSignatures;
        }

        public void setRememberedSignatures(int rememberedSignatures) {
            this.rememberedSignatures = rememberedSignatures;
        }

        public int getStringVariableLimit() {
            return stringVariableLimit;
        }

        public void setStringVariableLimit(int stringVariableLimit) {
            this.stringVariableLimit = stringVariableLimit;
        }

        public Set<String> getAllowedMessages() {
            return allowedMessages;
        }

        public void setAllowedMessages(Set<String> allowedMessages) {
            this.allowedMessages = allowedMessages;
        }

        public Set<String> getAllowedProcessDefinitions() {
            return allowedProcessDefinitions;
        }

        public void setAllowedProcessDefinitions(Set<String> allowedProcessDefinitions) {
            this.allowedProcessDefinitions = allowedProcessDefinitions;
        }

        /** Maps the properties onto the handler configuration; validation is the handler's. */
        public CallbackConfig toConfig() {
            CallbackConfig config = new CallbackConfig();
            config.setSecret(secret);
            config.setTimestampTolerance(timestampTolerance);
            config.setRememberedSignatures(rememberedSignatures);
            config.setStringVariableLimit(stringVariableLimit);
            config.setAllowedMessages(allowedMessages);
            config.setAllowedProcessDefinitions(allowedProcessDefinitions);
            return config;
        }
    }
}
