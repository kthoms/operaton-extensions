/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Configuration of one named Shopify shop: the shop's {@code myshopify.com} domain, the pinned Admin
 * API version, the Admin API access token, the app's webhook secret and the transport settings. A plain
 * mutable bean so it binds from Spring Boot properties, XML or code; {@link ShopifyRegistry} validates a
 * copy at startup and never mutates it afterwards.
 *
 * <p>Authentication is the Admin API access token of a custom app sent as {@code X-Shopify-Access-Token}
 * (<a href="https://shopify.dev/docs/api/admin-graphql">Admin GraphQL API</a>). The token and the webhook
 * secrets are only ever read from configuration, never from a process variable, and they do not appear in
 * {@link #toString()}, logs or exception messages.
 */
public class ShopifyShopConfig {

    /**
     * Default for {@link #getApiVersion()}: the newest stable Admin API version when the connector was
     * written (released 2026-10-01, supported until 2027-10).
     */
    public static final String DEFAULT_API_VERSION = "2026-10";
    /** Default for {@link #getStringVariableLimit()}: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted {@link #getStringVariableLimit()}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;
    /** Default for {@link #getMaxSearchRecords()}. */
    public static final int DEFAULT_MAX_SEARCH_RECORDS = 1000;
    /** Largest accepted {@link #getMaxSearchRecords()}. */
    public static final int MAX_SEARCH_RECORDS = 10_000;

    /** Operaton's {@code JobExecutor.lockTimeInMillis} default (300000 ms). */
    static final Duration DEFAULT_JOB_LOCK_TIME = Duration.ofMinutes(5);
    /** The largest accepted {@code job-lock-time}; keeps every deadline calculation far from overflow. */
    static final Duration MAX_JOB_LOCK_TIME = Duration.ofDays(7);

    private static final Pattern SHOP_DOMAIN = Pattern.compile("[a-z0-9][a-z0-9-]{0,99}\\.myshopify\\.com");
    private static final Pattern API_VERSION = Pattern.compile("(2026-(04|07|10)|20(2[7-9]|[3-9][0-9])-(01|04|07|10))");

    private String shopDomain;
    private String apiVersion = DEFAULT_API_VERSION;
    private String accessToken;
    private String webhookSecret;
    private String previousWebhookSecret;
    private String baseUrl;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(10);
    private Duration maxCallDuration = Duration.ofSeconds(240);
    private Duration jobLockTime = DEFAULT_JOB_LOCK_TIME;
    private boolean retryUnsafeOperations;
    private int maxSearchRecords = DEFAULT_MAX_SEARCH_RECORDS;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    /** The shop's permanent domain {@code <shop>.myshopify.com}; required. */
    public String getShopDomain() {
        return shopDomain;
    }

    public void setShopDomain(String shopDomain) {
        this.shopDomain = blankToNull(shopDomain);
    }

    /**
     * The Admin API version every call names in its URL ({@code /admin/api/<version>/graphql.json}), a
     * stable quarterly release {@code YYYY-01|04|07|10}; default {@value #DEFAULT_API_VERSION}.
     */
    public String getApiVersion() {
        return apiVersion;
    }

    public void setApiVersion(String apiVersion) {
        this.apiVersion = blankToNull(apiVersion);
    }

    /** The Admin API access token of the custom app ({@code shpat_...}); required; a secret. */
    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = blankToNull(accessToken);
    }

    /** The app's client secret that signs the webhooks; needed by {@code verifyWebhook} only; a secret. */
    public String getWebhookSecret() {
        return webhookSecret;
    }

    public void setWebhookSecret(String webhookSecret) {
        this.webhookSecret = blankToNull(webhookSecret);
    }

    /**
     * The client secret before a rotation; {@code verifyWebhook} also accepts signatures made with it
     * (Shopify may sign with the old secret for up to an hour after a rotation). Optional; a secret.
     */
    public String getPreviousWebhookSecret() {
        return previousWebhookSecret;
    }

    public void setPreviousWebhookSecret(String previousWebhookSecret) {
        this.previousWebhookSecret = blankToNull(previousWebhookSecret);
    }

    /**
     * Replaces {@code https://<shop-domain>} as the API host, for a proxy or a local fake. Must be {@code
     * https} ({@code http} only for loopback). Default: none, the calls go to the shop domain.
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = trimSlash(baseUrl);
    }

    /** Time allowed to connect; default 10 s. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed per request, the complete answer included; default 20 s. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** How often a retryable answer (THROTTLED, HTTP 429, 5xx) is retried; default 2, 0 disables retries. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /**
     * The first backoff when the answer says nothing about the wait; doubles with each retry up to {@link
     * #getMaxRetryWait()}. Default 1 s, Shopify's recommended backoff.
     */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The longest single wait; a longer wait the answer asks for (the query cost over the restore rate, or
     * {@code Retry-After}) fails the call at once (an incident, retried later by the engine). Default 10 s.
     */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest one operation may take, all its requests, retries and waits included; default 240 s.
     * The calls run inside the engine transaction, so this must stay below the job executor's lock time
     * (Operaton's default {@code lockTimeInMillis} is 300000): a job still running when its lock expires
     * is executed a second time.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * The lock time of the engine's job executor ({@code lockTimeInMillis}); default 5 minutes, like
     * Operaton's. {@code max-call-duration} may not exceed it.
     */
    public Duration getJobLockTime() {
        return jobLockTime;
    }

    public void setJobLockTime(Duration jobLockTime) {
        this.jobLockTime = jobLockTime;
    }

    /**
     * Whether {@code createFulfillment} is retried after HTTP 5xx or {@code INTERNAL_SERVER_ERROR} too:
     * Shopify may have created the fulfillment before the answer failed, so a retry can fulfil twice.
     * Default {@code false}.
     */
    public boolean isRetryUnsafeOperations() {
        return retryUnsafeOperations;
    }

    public void setRetryUnsafeOperations(boolean retryUnsafeOperations) {
        this.retryUnsafeOperations = retryUnsafeOperations;
    }

    /** The largest {@code maxRecords} a {@code searchOrders} may ask for; default 1000, at most 10000. */
    public int getMaxSearchRecords() {
        return maxSearchRecords;
    }

    public void setMaxSearchRecords(int maxSearchRecords) {
        this.maxSearchRecords = maxSearchRecords;
    }

    /**
     * The longest text the delegate stores as a string variable; a longer result text is stored as a JSON
     * object value (needs Spin JSON). Default 2000, the column width of Operaton's Oracle schema
     * (NVARCHAR2(2000)); 1 to 4000, where 4000 is the width on the other databases.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /** The GraphQL endpoint of the shop at the pinned version. */
    String endpoint() {
        String host = baseUrl != null ? baseUrl : "https://" + shopDomain;
        return host + "/admin/api/" + apiVersion + "/graphql.json";
    }

    /**
     * The longest one request can take: {@code 1 + max-retries} attempts of up to {@code request-timeout}
     * and {@code max-retries} waits of up to {@code max-retry-wait}.
     *
     * @throws ArithmeticException when the settings are too large to add up
     */
    Duration worstCaseRequestDuration() {
        return requestTimeout.multipliedBy(1L + maxRetries).plus(maxRetryWait.multipliedBy(maxRetries));
    }

    /**
     * A copy of every setting. {@link ShopifyRegistry} validates and keeps a copy, so a later change of the
     * bound bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    ShopifyShopConfig copy() {
        ShopifyShopConfig copy = new ShopifyShopConfig();
        copy.shopDomain = shopDomain;
        copy.apiVersion = apiVersion;
        copy.accessToken = accessToken;
        copy.webhookSecret = webhookSecret;
        copy.previousWebhookSecret = previousWebhookSecret;
        copy.baseUrl = baseUrl;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.jobLockTime = jobLockTime;
        copy.retryUnsafeOperations = retryUnsafeOperations;
        copy.maxSearchRecords = maxSearchRecords;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /** Checks the configuration; throws {@link ShopifyException} naming the shop and the problem. */
    void validate(String name) {
        String where = "Shopify shop '" + name + "': ";
        if (shopDomain == null) {
            throw new ShopifyException(where + "shop-domain (<shop>.myshopify.com) is required");
        }
        if (!SHOP_DOMAIN.matcher(shopDomain).matches()) {
            throw new ShopifyException(where
                    + "shop-domain must be the shop's permanent domain <shop>.myshopify.com (lower case letters,"
                    + " digits and '-'), not a custom domain or a URL");
        }
        if (apiVersion == null || !API_VERSION.matcher(apiVersion).matches()) {
            throw new ShopifyException(
                    where + "api-version must be a stable Admin API version from 2026-04 on (YYYY-01, YYYY-04,"
                            + " YYYY-07 or YYYY-10; older versions lack the fields and the @idempotent directive the documents use; default "
                            + DEFAULT_API_VERSION + "), was " + apiVersion);
        }
        if (baseUrl != null) {
            checkSecureUrl(where, "base-url", baseUrl);
        }
        if (accessToken == null) {
            throw new ShopifyException(where + "access-token (the Admin API access token of the app) is required");
        }
        checkSecretCharacters(where, "access-token", accessToken);
        if (webhookSecret != null) {
            checkSecretCharacters(where, "webhook-secret", webhookSecret);
        }
        if (previousWebhookSecret != null) {
            if (webhookSecret == null) {
                throw new ShopifyException(
                        where + "previous-webhook-secret is set without webhook-secret; set the current secret too");
            }
            checkSecretCharacters(where, "previous-webhook-secret", previousWebhookSecret);
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new ShopifyException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        checkPositive(where, "max-call-duration", maxCallDuration);
        checkPositive(where, "job-lock-time", jobLockTime);
        if (jobLockTime.compareTo(MAX_JOB_LOCK_TIME) > 0) {
            throw new ShopifyException(
                    where + "job-lock-time must be at most " + MAX_JOB_LOCK_TIME + ", was " + jobLockTime);
        }
        if (maxCallDuration.compareTo(jobLockTime) > 0) {
            throw new ShopifyException(where + "max-call-duration " + maxCallDuration
                    + " is longer than the job lock time " + jobLockTime + " (job-lock-time, default "
                    + DEFAULT_JOB_LOCK_TIME + "): a job still running when its lock expires is executed a second"
                    + " time; lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                    + " longer lock time");
        }
        checkBudget(where);
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new ShopifyException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, 4000 on the other databases), was "
                    + stringVariableLimit);
        }
        if (maxSearchRecords < 1 || maxSearchRecords > MAX_SEARCH_RECORDS) {
            throw new ShopifyException(where + "max-search-records must be between 1 and " + MAX_SEARCH_RECORDS
                    + ", was " + maxSearchRecords);
        }
    }

    /** The worst case of one request must fit into {@code max-call-duration}. */
    private void checkBudget(String where) {
        Duration worst;
        try {
            worst = worstCaseRequestDuration();
        } catch (ArithmeticException e) {
            throw new ShopifyException(
                    where + "request-timeout, max-retries and max-retry-wait are too large to"
                            + " fit into max-call-duration " + maxCallDuration,
                    e);
        }
        if (worst.compareTo(maxCallDuration) >= 0) {
            long r = maxRetries;
            throw new ShopifyException(where + "one request can take up to " + worst
                    + ", not below max-call-duration " + maxCallDuration + ": (1 + max-retries " + r
                    + ") x request-timeout " + requestTimeout + " + " + r + " x max-retry-wait " + maxRetryWait
                    + "; lower request-timeout, max-retries or max-retry-wait, or raise max-call-duration while"
                    + " keeping it below the job lock time (Operaton default 300000 ms)");
        }
    }

    /** The value is a secret: the message names the property, never the value. */
    private static void checkSecretCharacters(String where, String property, String value) {
        if (!value.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            throw new ShopifyException(where + property + " must consist of visible ASCII characters only"
                    + " (no spaces, control or non-ASCII characters)");
        }
    }

    /**
     * The token travels to this URL: an absolute {@code https} URL, {@code http} only for a loopback host
     * (tests, local fakes).
     */
    static void checkSecureUrl(String where, String property, String value) {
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
                    || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("an absolute https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new ShopifyException(
                    where + property + " is not a valid absolute https URL without query or user info (http is"
                            + " accepted only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new ShopifyException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String trimSlash(String value) {
        String text = blankToNull(value);
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "ShopifyShopConfig[shopDomain=" + shopDomain + ", apiVersion=" + apiVersion + ", baseUrl=" + baseUrl
                + ", access token and webhook secrets hidden]";
    }
}
