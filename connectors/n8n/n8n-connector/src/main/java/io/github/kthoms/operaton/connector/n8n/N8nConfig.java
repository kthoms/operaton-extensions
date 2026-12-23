/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Structure copied from connectors/pagerduty (PagerDutyConfig.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Configuration of the n8n connector: the base URL of the n8n instance, the named webhook paths, the
 * API key and the transport settings. A plain mutable bean so it binds from Spring Boot properties,
 * XML or code; {@link N8nRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>The base URL and the webhook paths are configuration, never call input: a process variable
 * names a webhook (a key of {@link #getWebhooks()}), never a host or a path. The API key and the
 * webhook header value are only ever read from configuration; neither appears in {@link
 * #toString()}, logs or exception messages.
 */
public class N8nConfig {

    /** The default {@code string-variable-limit}: the NVARCHAR2(2000) string column of Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** The largest allowed {@code string-variable-limit}: the VARCHAR(4000) string column of most databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /** What a webhook name and a webhook path may consist of. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9._~-]+(/[A-Za-z0-9._~-]+)*");

    private String baseUrl;
    private boolean allowInsecureHttp;
    private Map<String, String> webhooks = new LinkedHashMap<>();
    private String webhookHeaderName;
    private String webhookHeaderValue;
    private String apiKey;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(60);
    private Duration maxCallDuration = Duration.ofSeconds(240);
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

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

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** The named webhooks: name to the path of the n8n Webhook node (without {@code /webhook/}). */
    public Map<String, String> getWebhooks() {
        return webhooks;
    }

    public void setWebhooks(Map<String, String> webhooks) {
        this.webhooks = webhooks == null ? new LinkedHashMap<>() : new LinkedHashMap<>(webhooks);
    }

    public String getWebhookHeaderName() {
        return webhookHeaderName;
    }

    public void setWebhookHeaderName(String webhookHeaderName) {
        this.webhookHeaderName =
                webhookHeaderName == null || webhookHeaderName.isBlank() ? null : webhookHeaderName.trim();
    }

    public String getWebhookHeaderValue() {
        return webhookHeaderValue;
    }

    public void setWebhookHeaderValue(String webhookHeaderValue) {
        this.webhookHeaderValue =
                webhookHeaderValue == null || webhookHeaderValue.isBlank() ? null : webhookHeaderValue.trim();
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.trim();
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

    /** A field-wise copy. */
    N8nConfig copy() {
        N8nConfig copy = new N8nConfig();
        copy.baseUrl = baseUrl;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.webhooks = new LinkedHashMap<>(webhooks);
        copy.webhookHeaderName = webhookHeaderName;
        copy.webhookHeaderValue = webhookHeaderValue;
        copy.apiKey = apiKey;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /**
     * Checks the configuration.
     *
     * @throws N8nException naming the property that is missing or invalid
     */
    void validate() {
        checkBaseUrl();
        for (Map.Entry<String, String> webhook : webhooks.entrySet()) {
            String name = webhook.getKey();
            String path = webhook.getValue();
            if (name == null || !NAME.matcher(name).matches()) {
                throw new N8nException("webhooks: the name '" + name
                        + "' is invalid; use letters, digits, '.', '_' and '-' (at most 64 characters)");
            }
            String trimmed = path == null ? null : path.trim();
            if (trimmed == null || trimmed.isEmpty()) {
                throw new N8nException("webhooks." + name + " must be the path of the n8n Webhook node");
            }
            if (trimmed.startsWith("/")) {
                trimmed = trimmed.substring(1);
            }
            if (!PATH.matcher(trimmed).matches() || trimmed.contains("..")) {
                throw new N8nException("webhooks." + name
                        + " must be a path of letters, digits, '.', '_', '~' and '-' separated by '/', without"
                        + " '..', query or fragment; n8n adds /webhook/ or /webhook-test/ itself");
            }
            webhook.setValue(trimmed);
        }
        if ((webhookHeaderName == null) != (webhookHeaderValue == null)) {
            throw new N8nException("webhook-header-name and webhook-header-value must be set together");
        }
        if (webhookHeaderName != null) {
            checkHeaderName("webhook-header-name", webhookHeaderName);
            checkHeaderValue("webhook-header-value", webhookHeaderValue);
        }
        if (apiKey != null) {
            checkHeaderValue("api-key", apiKey);
        }
        checkPositive("connect-timeout", connectTimeout);
        checkPositive("request-timeout", requestTimeout);
        checkPositive("retry-delay", retryDelay);
        checkPositive("max-retry-wait", maxRetryWait);
        checkPositive("max-call-duration", maxCallDuration);
        if (maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new N8nException("max-call-duration must be at least request-timeout (" + requestTimeout
                    + "), was " + maxCallDuration + "; it bounds the whole operation and must stay below the job"
                    + " lock time (Operaton default 300000 ms)");
        }
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new N8nException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + " (2000 on Oracle, 4000 on the other databases), was " + stringVariableLimit);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new N8nException("max-retries must be between 0 and 10, was " + maxRetries);
        }
    }

    private void checkBaseUrl() {
        if (baseUrl == null) {
            throw new N8nException("base-url is required (the root URL of the n8n instance)");
        }
        try {
            URI uri = URI.create(baseUrl);
            String host = uri.getHost();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            boolean https = "https".equals(scheme);
            boolean http = "http".equals(scheme);
            boolean loopback = isLoopback(host);
            if (host == null
                    || !(https || (http && (loopback || allowInsecureHttp)))
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException("an absolute https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new N8nException(
                    "base-url is not a valid absolute https URL without user info or query (http is accepted only"
                            + " for localhost, 127.0.0.1 and [::1], or with allow-insecure-http=true)",
                    e);
        }
    }

    private static boolean isLoopback(String host) {
        return host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
    }

    /**
     * Whether a validated configuration sends calls in plain http to a host that is not a loopback address (only
     * possible with {@code allow-insecure-http=true}).
     */
    boolean isInsecureRemote() {
        URI uri = URI.create(baseUrl);
        return "http".equalsIgnoreCase(uri.getScheme()) && !isLoopback(uri.getHost());
    }

    private static void checkHeaderName(String property, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(Character.isLetterOrDigit(c) && c < 0x7F) && "-_".indexOf(c) < 0) {
                throw new N8nException(property + " must consist of ASCII letters, digits, '-' and '_'");
            }
        }
    }

    private static void checkHeaderValue(String property, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < ' ' || c > '~') {
                throw new N8nException(property + " must consist of printable ASCII characters, was invalid");
            }
        }
    }

    private static void checkPositive(String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new N8nException(property + " must be a positive duration, was " + value);
        }
    }

    @Override
    public String toString() {
        return "N8nConfig[baseUrl=" + baseUrl + ", webhooks=" + webhooks.keySet() + ", connectTimeout="
                + connectTimeout + ", requestTimeout=" + requestTimeout + ", maxRetries=" + maxRetries
                + ", retryDelay=" + retryDelay + ", maxRetryWait=" + maxRetryWait + ", maxCallDuration="
                + maxCallDuration + ", stringVariableLimit=" + stringVariableLimit + ", secrets hidden]";
    }
}
