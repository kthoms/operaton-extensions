/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import java.net.URI;
import java.time.Duration;

/**
 * Configuration of one named HubSpot account (a portal): the private-app access token, the API base
 * URL and the transport settings. A plain mutable bean so it binds from Spring Boot properties, XML or
 * code; {@link HubSpotRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Authentication is the private app's access token sent as {@code Authorization: Bearer <token>}
 * (<a href="https://developers.hubspot.com/docs/apps/legacy-apps/private-apps/overview">private apps</a>).
 * The token is only ever read from configuration, never from a process variable, and it does not
 * appear in {@link #toString()}, logs or exception messages.
 */
public class HubSpotAccountConfig {

    /** Default for {@link #getBaseUrl()}. */
    public static final String DEFAULT_BASE_URL = "https://api.hubapi.com";
    /** Default for {@link #getStringVariableLimit()}: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted {@link #getStringVariableLimit()}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;
    /** HubSpot returns at most 10000 results of one search; paging beyond that answers HTTP 400. */
    public static final int MAX_SEARCH_RECORDS = 10_000;

    /** Operaton's {@code JobExecutor.lockTimeInMillis} default (300000 ms). */
    static final Duration DEFAULT_JOB_LOCK_TIME = Duration.ofMinutes(5);
    /** The largest accepted {@code job-lock-time}; keeps every deadline calculation far from overflow. */
    static final Duration MAX_JOB_LOCK_TIME = Duration.ofDays(7);

    private String baseUrl = DEFAULT_BASE_URL;
    private String accessToken;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(5);
    private Duration maxCallDuration = Duration.ofSeconds(240);
    private Duration jobLockTime = DEFAULT_JOB_LOCK_TIME;
    private boolean retryUnsafeOperations;
    private int maxSearchRecords = MAX_SEARCH_RECORDS;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    /** The API host; default {@value #DEFAULT_BASE_URL}. Must be {@code https} ({@code http} only for loopback). */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = trimSlash(baseUrl);
    }

    /** The private app's access token; required; a secret. */
    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = blankToNull(accessToken);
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

    /** How often a retryable answer (HTTP 429, 502, 503, 504) is retried; default 2, 0 disables retries. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The first backoff; doubles with each retry up to {@link #getMaxRetryWait()}. Default 500 ms. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The longest single wait; a longer {@code Retry-After} fails the call at once (an incident, retried
     * later by the engine). Default 5 s.
     */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest one operation may take, all its requests, retries and waits included; default 240 s.
     * The calls run inside the engine transaction, so this must stay below the job executor's lock
     * time (Operaton's default {@code lockTimeInMillis} is 300000): a job still running when its lock
     * expires is executed a second time. At startup the worst case of one request must fit; a
     * {@code search} over several pages fails once the whole operation would exceed it.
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
     * Whether {@code create} is retried after HTTP 502, 503 or 504 too: HubSpot may have created the
     * record before the answer failed, so a retry can create a duplicate. Default {@code false}.
     */
    public boolean isRetryUnsafeOperations() {
        return retryUnsafeOperations;
    }

    public void setRetryUnsafeOperations(boolean retryUnsafeOperations) {
        this.retryUnsafeOperations = retryUnsafeOperations;
    }

    /** The largest {@code maxRecords} a {@code search} may ask for; default and maximum 10000 (HubSpot's cap). */
    public int getMaxSearchRecords() {
        return maxSearchRecords;
    }

    public void setMaxSearchRecords(int maxSearchRecords) {
        this.maxSearchRecords = maxSearchRecords;
    }

    /**
     * The longest text the delegate stores as a string variable; a longer result text is stored as a
     * JSON object value (needs Spin JSON). Default 2000, the column width of Operaton's Oracle schema
     * (NVARCHAR2(2000)); 1 to 4000, where 4000 is the width on the other databases.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * The longest one request can take: {@code 1 + max-retries} attempts of up to {@code
     * request-timeout} and {@code max-retries} waits of up to {@code max-retry-wait}.
     *
     * @throws ArithmeticException when the settings are too large to add up
     */
    Duration worstCaseRequestDuration() {
        return requestTimeout.multipliedBy(1L + maxRetries).plus(maxRetryWait.multipliedBy(maxRetries));
    }

    /**
     * A copy of every setting. {@link HubSpotRegistry} validates and keeps a copy, so a later change of
     * the bound bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    HubSpotAccountConfig copy() {
        HubSpotAccountConfig copy = new HubSpotAccountConfig();
        copy.baseUrl = baseUrl;
        copy.accessToken = accessToken;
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

    /** Checks the configuration; throws {@link HubSpotException} naming the account and the problem. */
    void validate(String name) {
        String where = "HubSpot account '" + name + "': ";
        checkSecureUrl(where, "base-url", baseUrl);
        if (accessToken == null) {
            throw new HubSpotException(where + "access-token (the private app's access token) is required");
        }
        if (!accessToken.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            // the value is a secret: the message names the property, never the value
            throw new HubSpotException(where + "access-token must consist of visible ASCII characters only"
                    + " (no spaces, control or non-ASCII characters)");
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new HubSpotException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        checkPositive(where, "max-call-duration", maxCallDuration);
        checkPositive(where, "job-lock-time", jobLockTime);
        if (jobLockTime.compareTo(MAX_JOB_LOCK_TIME) > 0) {
            throw new HubSpotException(
                    where + "job-lock-time must be at most " + MAX_JOB_LOCK_TIME + ", was " + jobLockTime);
        }
        if (maxCallDuration.compareTo(jobLockTime) > 0) {
            throw new HubSpotException(where + "max-call-duration " + maxCallDuration
                    + " is longer than the job lock time " + jobLockTime + " (job-lock-time, default "
                    + DEFAULT_JOB_LOCK_TIME + "): a job still running when its lock expires is executed a second"
                    + " time; lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                    + " longer lock time");
        }
        checkBudget(where);
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new HubSpotException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, 4000 on the other databases), was "
                    + stringVariableLimit);
        }
        if (maxSearchRecords < 1 || maxSearchRecords > MAX_SEARCH_RECORDS) {
            throw new HubSpotException(where + "max-search-records must be between 1 and " + MAX_SEARCH_RECORDS
                    + " (HubSpot returns at most that many results of one search), was " + maxSearchRecords);
        }
    }

    /** The worst case of one request must fit into {@code max-call-duration}. */
    private void checkBudget(String where) {
        Duration worst;
        try {
            worst = worstCaseRequestDuration();
        } catch (ArithmeticException e) {
            throw new HubSpotException(
                    where + "request-timeout, max-retries and max-retry-wait are too large to"
                            + " fit into max-call-duration " + maxCallDuration,
                    e);
        }
        if (worst.compareTo(maxCallDuration) >= 0) {
            long r = maxRetries;
            throw new HubSpotException(where + "one request can take up to " + worst
                    + ", not below max-call-duration " + maxCallDuration + ": (1 + max-retries " + r
                    + ") x request-timeout " + requestTimeout + " + " + r + " x max-retry-wait " + maxRetryWait
                    + "; lower request-timeout, max-retries or max-retry-wait, or raise max-call-duration while"
                    + " keeping it below the job lock time (Operaton default 300000 ms)");
        }
    }

    /**
     * The token travels to this URL: an absolute {@code https} URL, {@code http} only for a loopback
     * host (tests, local fakes).
     */
    static void checkSecureUrl(String where, String property, String value) {
        if (value == null) {
            throw new HubSpotException(where + property + " is required");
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
                    || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("an absolute https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new HubSpotException(
                    where + property + " is not a valid absolute https URL without query or user info (http is"
                            + " accepted only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new HubSpotException(where + property + " must be a positive duration, was " + value);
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
        return "HubSpotAccountConfig[baseUrl=" + baseUrl + ", access token hidden]";
    }
}
