/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Configuration of one named Notion workspace: the integration token, the API base URL and version,
 * and the transport settings. A plain mutable bean so it binds from Spring Boot properties, XML or
 * code; {@link NotionRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>The token is the internal integration secret of a Notion integration (or an OAuth access token),
 * sent as {@code Authorization: Bearer <token>}. It is only ever read from configuration, never from
 * a process variable, and it does not appear in {@link #toString()}, logs or exception messages.
 */
public class NotionWorkspaceConfig {

    /** The default API base URL. */
    public static final String DEFAULT_BASE_URL = "https://api.notion.com";

    /**
     * The default {@code Notion-Version}: the version every operation of this connector is written and
     * tested against. Notion states no plan to stop supporting older versions.
     */
    public static final String DEFAULT_NOTION_VERSION = "2022-06-28";

    /** The default of {@code string-variable-limit}: the VARCHAR width of Oracle (2000), the narrowest database. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** The largest {@code string-variable-limit}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /** The most results Notion returns for one query request ({@code page_size}). */
    public static final int MAX_PAGE_SIZE = 100;

    /** The upper bound of {@code max-query-records}. */
    public static final int MAX_MAX_QUERY_RECORDS = 100_000;

    static final Duration DEFAULT_JOB_LOCK_TIME = Duration.ofMinutes(5);
    static final Duration MAX_JOB_LOCK_TIME = Duration.ofDays(7);

    private static final Pattern VERSION = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private String token;
    private String baseUrl = DEFAULT_BASE_URL;
    private String notionVersion = DEFAULT_NOTION_VERSION;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(60);
    private Duration maxCallDuration = Duration.ofSeconds(240);
    private Duration jobLockTime = DEFAULT_JOB_LOCK_TIME;
    private boolean retryUnsafeOperations;
    private int pageSize = MAX_PAGE_SIZE;
    private int maxQueryRecords = 1000;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token == null || token.isBlank() ? null : token.trim();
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

    public String getNotionVersion() {
        return notionVersion;
    }

    public void setNotionVersion(String notionVersion) {
        this.notionVersion = notionVersion == null || notionVersion.isBlank() ? null : notionVersion.trim();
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

    public Duration getJobLockTime() {
        return jobLockTime;
    }

    public void setJobLockTime(Duration jobLockTime) {
        this.jobLockTime = jobLockTime;
    }

    public boolean isRetryUnsafeOperations() {
        return retryUnsafeOperations;
    }

    public void setRetryUnsafeOperations(boolean retryUnsafeOperations) {
        this.retryUnsafeOperations = retryUnsafeOperations;
    }

    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    public int getMaxQueryRecords() {
        return maxQueryRecords;
    }

    public void setMaxQueryRecords(int maxQueryRecords) {
        this.maxQueryRecords = maxQueryRecords;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * A copy of every setting. {@link NotionRegistry} validates and keeps a copy, so a later change of
     * the bound bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     * All fields are immutable values, so a field-wise copy is a deep copy.
     */
    NotionWorkspaceConfig copy() {
        NotionWorkspaceConfig copy = new NotionWorkspaceConfig();
        copy.token = token;
        copy.baseUrl = baseUrl;
        copy.notionVersion = notionVersion;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.jobLockTime = jobLockTime;
        copy.retryUnsafeOperations = retryUnsafeOperations;
        copy.pageSize = pageSize;
        copy.maxQueryRecords = maxQueryRecords;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /** The time one request can take at worst: every attempt times out and every retry waits the longest. */
    Duration worstCaseRequestDuration() {
        Duration waits = maxRetryWait.multipliedBy(maxRetries);
        return requestTimeout.multipliedBy(1L + maxRetries).plus(waits);
    }

    /**
     * Checks the configuration.
     *
     * @param name the workspace name, for messages
     * @throws NotionException naming the property that is missing or invalid
     */
    void validate(String name) {
        String where = "Notion workspace '" + name + "': ";
        if (token == null) {
            throw new NotionException(where + "token is required (the secret of a Notion integration)");
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c <= ' ' || c > '~') {
                throw new NotionException(
                        where + "token must consist of printable ASCII characters without spaces (HTTP header value)");
            }
        }
        checkSecureUrl(where, "base-url", baseUrl);
        if (notionVersion == null || !VERSION.matcher(notionVersion).matches()) {
            throw new NotionException(where + "notion-version must be a date such as " + DEFAULT_NOTION_VERSION
                    + " (the Notion-Version header), was '" + notionVersion + "'");
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new NotionException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        checkPositive(where, "max-call-duration", maxCallDuration);
        checkPositive(where, "job-lock-time", jobLockTime);
        if (jobLockTime.compareTo(MAX_JOB_LOCK_TIME) > 0) {
            throw new NotionException(
                    where + "job-lock-time must be at most " + MAX_JOB_LOCK_TIME + ", was " + jobLockTime);
        }
        if (maxCallDuration.compareTo(jobLockTime) > 0) {
            throw new NotionException(where + "max-call-duration " + maxCallDuration
                    + " is longer than the job lock time " + jobLockTime + " (job-lock-time, default "
                    + DEFAULT_JOB_LOCK_TIME + "): a job still running when its lock expires is executed a second"
                    + " time; lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                    + " longer lock time");
        }
        Duration worst;
        try {
            worst = worstCaseRequestDuration();
        } catch (ArithmeticException e) {
            throw new NotionException(
                    where + "request-timeout, max-retries and max-retry-wait are too large to fit into"
                            + " max-call-duration " + maxCallDuration,
                    e);
        }
        if (worst.compareTo(maxCallDuration) >= 0) {
            throw new NotionException(where + "one request can take up to " + worst
                    + ", not below max-call-duration " + maxCallDuration + " (request-timeout " + requestTimeout
                    + ", max-retries " + maxRetries + ", max-retry-wait " + maxRetryWait
                    + "); lower request-timeout, max-retries or max-retry-wait, or raise max-call-duration while"
                    + " keeping it below the job lock time (Operaton default 300000 ms)");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new NotionException(where + "page-size must be between 1 and " + MAX_PAGE_SIZE + ", was " + pageSize);
        }
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new NotionException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, 4000 on the other databases), was "
                    + stringVariableLimit);
        }
        if (maxQueryRecords < 1 || maxQueryRecords > MAX_MAX_QUERY_RECORDS) {
            throw new NotionException(where + "max-query-records must be between 1 and " + MAX_MAX_QUERY_RECORDS
                    + ", was " + maxQueryRecords);
        }
    }

    /**
     * The token travels to this URL: an absolute {@code https} URL, {@code http} only for a loopback host
     * (tests, local fakes).
     */
    static void checkSecureUrl(String where, String property, String value) {
        if (value == null) {
            throw new NotionException(where + property + " is required");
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
            throw new NotionException(
                    where + property + " is not a valid absolute https URL without user info or query (http is"
                            + " accepted only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new NotionException(where + property + " must be a positive duration, was " + value);
        }
    }

    @Override
    public String toString() {
        return "NotionWorkspaceConfig[baseUrl=" + baseUrl + ", notionVersion=" + notionVersion + ", token hidden]";
    }
}
