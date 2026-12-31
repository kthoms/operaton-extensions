/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Configuration of one named Airtable account: the personal access token, the base it works on, the
 * API base URL and the transport settings. A plain mutable bean so it binds from Spring Boot
 * properties, XML or code; {@link AirtableRegistry} validates it at startup and never mutates it
 * afterwards.
 *
 * <p>Authentication is a personal access token sent as {@code Authorization: Bearer <token>}
 * (<a href="https://airtable.com/developers/web/api/authentication">authentication</a>). The token and
 * the base id are only ever read from configuration, never from a process variable, and the token does
 * not appear in {@link #toString()}, logs or exception messages.
 */
public class AirtableAccountConfig {

    /** Default for {@link #getBaseUrl()}. */
    public static final String DEFAULT_BASE_URL = "https://api.airtable.com";
    /** Default for {@link #getStringVariableLimit()}: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted {@link #getStringVariableLimit()}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;
    /** Default for {@link #getMaxListRecords()}. */
    public static final int DEFAULT_MAX_LIST_RECORDS = 1000;
    /** Largest accepted {@link #getMaxListRecords()}: 1000 pages of 100 records, far beyond what fits a call budget. */
    public static final int MAX_LIST_RECORDS = 100_000;
    /** Default for {@link #getMaxResultBytes()}: 8 MiB. */
    public static final long DEFAULT_MAX_RESULT_BYTES = 8L * 1024 * 1024;
    /** Smallest accepted {@link #getMaxResultBytes()}: 64 KiB, room for any error answer and a page of short records. */
    public static final long MIN_RESULT_BYTES = 64L * 1024;
    /** Largest accepted {@link #getMaxResultBytes()}: 256 MiB. */
    public static final long MAX_RESULT_BYTES = 256L * 1024 * 1024;
    /** Airtable's documented wait after an HTTP 429: "wait 30 seconds before subsequent requests will succeed". */
    public static final Duration DEFAULT_RATE_LIMIT_PENALTY = Duration.ofSeconds(30);

    /** Operaton's {@code JobExecutor.lockTimeInMillis} default (300000 ms). */
    static final Duration DEFAULT_JOB_LOCK_TIME = Duration.ofMinutes(5);
    /** The largest accepted {@code job-lock-time}; keeps every deadline calculation far from overflow. */
    static final Duration MAX_JOB_LOCK_TIME = Duration.ofDays(7);
    /** An Airtable base id: {@code app} and 14 letters or digits. */
    static final Pattern BASE_ID = Pattern.compile("app[A-Za-z0-9]{14}");

    private String baseUrl = DEFAULT_BASE_URL;
    private String accessToken;
    private String baseId;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration rateLimitPenalty = DEFAULT_RATE_LIMIT_PENALTY;
    private Duration maxCallDuration = Duration.ofSeconds(240);
    private Duration jobLockTime = DEFAULT_JOB_LOCK_TIME;
    private boolean retryUnsafeOperations;
    private int maxListRecords = DEFAULT_MAX_LIST_RECORDS;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private long maxResultBytes = DEFAULT_MAX_RESULT_BYTES;

    /** The API host; default {@value #DEFAULT_BASE_URL}. Must be {@code https} ({@code http} only for loopback). */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = trimSlash(baseUrl);
    }

    /** The personal access token (scopes {@code data.records:read} and {@code data.records:write}); required; a secret. */
    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = blankToNull(accessToken);
    }

    /** The id of the base the account works on ({@code app} and 14 letters or digits); required. */
    public String getBaseId() {
        return baseId;
    }

    public void setBaseId(String baseId) {
        this.baseId = blankToNull(baseId);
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

    /** How often a retryable answer (HTTP 429, 500, 502, 503, 504) is retried; default 2, 0 disables retries. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The first backoff after a server error; doubles with each retry up to {@link #getMaxRetryWait()}. Default 500 ms. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The longest single wait inside a task; a longer wait (a {@code Retry-After}, or the {@code
     * rate-limit-penalty} after HTTP 429) fails the call at once (an incident, retried later by the
     * engine). Default 30 s, so that Airtable's documented 30 s penalty is waited for inside the task.
     */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The wait before retrying after HTTP 429 when the answer carries no {@code Retry-After}; default 30
     * s, Airtable's documented penalty. A shorter wait only hits the limit again.
     */
    public Duration getRateLimitPenalty() {
        return rateLimitPenalty;
    }

    public void setRateLimitPenalty(Duration rateLimitPenalty) {
        this.rateLimitPenalty = rateLimitPenalty;
    }

    /**
     * The longest one operation may take, all its requests, retries and waits included; default 240 s.
     * The calls run inside the engine transaction, so this must stay below the job executor's lock
     * time (Operaton's default {@code lockTimeInMillis} is 300000): a job still running when its lock
     * expires is executed a second time. At startup the worst case of one request must fit; a {@code
     * list} over several pages fails once the whole operation would exceed it.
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
     * Whether {@code create} and {@code delete} are retried after HTTP 500, 502, 503 or 504 too: Airtable
     * may have applied the request before the answer failed, so a retry can create duplicates or fail
     * on records already deleted. Default {@code false}. HTTP 429 is always retried: Airtable did not run
     * the request.
     */
    public boolean isRetryUnsafeOperations() {
        return retryUnsafeOperations;
    }

    public void setRetryUnsafeOperations(boolean retryUnsafeOperations) {
        this.retryUnsafeOperations = retryUnsafeOperations;
    }

    /** The largest {@code maxRecords} a {@code list} may ask for; default 1000, at most 100000. */
    public int getMaxListRecords() {
        return maxListRecords;
    }

    public void setMaxListRecords(int maxListRecords) {
        this.maxListRecords = maxListRecords;
    }

    /**
     * The most bytes of Airtable answers one operation reads: each answer (a page of a {@code list})
     * and the sum of all pages of a {@code list}; more fails the call. Default 8 MiB, 64 KiB to 256
     * MiB. A single answer is never read beyond 32 MiB, whatever this value.
     */
    public long getMaxResultBytes() {
        return maxResultBytes;
    }

    public void setMaxResultBytes(long maxResultBytes) {
        this.maxResultBytes = maxResultBytes;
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
     * A copy of every setting. {@link AirtableRegistry} validates and keeps a copy, so a later change of
     * the bound bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    AirtableAccountConfig copy() {
        AirtableAccountConfig copy = new AirtableAccountConfig();
        copy.baseUrl = baseUrl;
        copy.accessToken = accessToken;
        copy.baseId = baseId;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.rateLimitPenalty = rateLimitPenalty;
        copy.maxCallDuration = maxCallDuration;
        copy.jobLockTime = jobLockTime;
        copy.retryUnsafeOperations = retryUnsafeOperations;
        copy.maxListRecords = maxListRecords;
        copy.stringVariableLimit = stringVariableLimit;
        copy.maxResultBytes = maxResultBytes;
        return copy;
    }

    /** Checks the configuration; throws {@link AirtableException} naming the account and the problem. */
    void validate(String name) {
        String where = "Airtable account '" + name + "': ";
        checkSecureUrl(where, "base-url", baseUrl);
        if (accessToken == null) {
            throw new AirtableException(where + "access-token (the personal access token) is required");
        }
        if (!accessToken.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            // the value is a secret: the message names the property, never the value
            throw new AirtableException(where + "access-token must consist of visible ASCII characters only"
                    + " (no spaces, control or non-ASCII characters)");
        }
        if (baseId == null) {
            throw new AirtableException(where + "base-id (the id of the base, appXXXXXXXXXXXXXX) is required");
        }
        if (!BASE_ID.matcher(baseId).matches()) {
            throw new AirtableException(
                    where + "base-id must be an Airtable base id: 'app' followed by 14 letters or digits");
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new AirtableException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        checkPositive(where, "rate-limit-penalty", rateLimitPenalty);
        checkPositive(where, "max-call-duration", maxCallDuration);
        checkPositive(where, "job-lock-time", jobLockTime);
        if (jobLockTime.compareTo(MAX_JOB_LOCK_TIME) > 0) {
            throw new AirtableException(
                    where + "job-lock-time must be at most " + MAX_JOB_LOCK_TIME + ", was " + jobLockTime);
        }
        if (maxCallDuration.compareTo(jobLockTime) > 0) {
            throw new AirtableException(where + "max-call-duration " + maxCallDuration
                    + " is longer than the job lock time " + jobLockTime + " (job-lock-time, default "
                    + DEFAULT_JOB_LOCK_TIME + "): a job still running when its lock expires is executed a second"
                    + " time; lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                    + " longer lock time");
        }
        checkBudget(where);
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new AirtableException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, 4000 on the other databases), was "
                    + stringVariableLimit);
        }
        if (maxListRecords < 1 || maxListRecords > MAX_LIST_RECORDS) {
            throw new AirtableException(
                    where + "max-list-records must be between 1 and " + MAX_LIST_RECORDS + ", was " + maxListRecords);
        }
        if (maxResultBytes < MIN_RESULT_BYTES || maxResultBytes > MAX_RESULT_BYTES) {
            throw new AirtableException(where + "max-result-bytes must be between " + MIN_RESULT_BYTES + " and "
                    + MAX_RESULT_BYTES + ", was " + maxResultBytes);
        }
    }

    /** The worst case of one request must fit into {@code max-call-duration}. */
    private void checkBudget(String where) {
        Duration worst;
        try {
            worst = worstCaseRequestDuration();
        } catch (ArithmeticException e) {
            throw new AirtableException(
                    where + "request-timeout, max-retries and max-retry-wait are too large to"
                            + " fit into max-call-duration " + maxCallDuration,
                    e);
        }
        if (worst.compareTo(maxCallDuration) >= 0) {
            long r = maxRetries;
            throw new AirtableException(where + "one request can take up to " + worst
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
            throw new AirtableException(where + property + " is required");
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
            throw new AirtableException(
                    where + property + " is not a valid absolute https URL without query or user info (http is"
                            + " accepted only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new AirtableException(where + property + " must be a positive duration, was " + value);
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
        return "AirtableAccountConfig[baseUrl=" + baseUrl + ", baseId=" + baseId + ", access token hidden]";
    }
}
