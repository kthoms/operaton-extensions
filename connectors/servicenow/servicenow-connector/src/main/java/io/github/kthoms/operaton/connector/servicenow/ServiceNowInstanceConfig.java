/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Configuration of one named ServiceNow instance: where it lives, how the connector authenticates,
 * and the transport settings. A plain mutable bean so it binds from Spring Boot properties, XML or
 * code; {@link ServiceNowRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Three authentication modes ({@link #getAuth()}):
 *
 * <ul>
 *   <li>{@code basic}: {@code username} and {@code password} of an integration user, sent as HTTP basic
 *       authentication with every call;
 *   <li>{@code oauth-password}: OAuth 2.0 resource owner password grant at {@code
 *       <instance-url>/oauth_token.do} with {@code client-id}, {@code client-secret}, {@code username}
 *       and {@code password} (an Application Registry "OAuth API endpoint for external clients"
 *       record);
 *   <li>{@code oauth-client-credentials}: OAuth 2.0 client credentials grant at the same endpoint with
 *       {@code client-id} and {@code client-secret} (the grant must be enabled in the instance and the
 *       Application Registry record needs an OAuth application user).
 * </ul>
 *
 * <p>Passwords and secrets are only ever read from configuration, never from a process variable, and
 * they do not appear in {@link #toString()}, logs or exception messages.
 */
public class ServiceNowInstanceConfig {

    /** Value of {@link #getAuth()}: HTTP basic authentication. */
    public static final String AUTH_BASIC = "basic";
    /** Value of {@link #getAuth()}: OAuth 2.0 resource owner password grant. */
    public static final String AUTH_OAUTH_PASSWORD = "oauth-password";
    /** Value of {@link #getAuth()}: OAuth 2.0 client credentials grant. */
    public static final String AUTH_OAUTH_CLIENT_CREDENTIALS = "oauth-client-credentials";
    /** Default for {@link #getStringVariableLimit()}: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted {@link #getStringVariableLimit()}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;
    /** Largest accepted {@link #getPageSize()}: the Table API's practical page limit. */
    public static final int MAX_PAGE_SIZE = 1000;

    /** Operaton's {@code JobExecutor.lockTimeInMillis} default (300000 ms). */
    static final Duration DEFAULT_JOB_LOCK_TIME = Duration.ofMinutes(5);
    /** The largest accepted {@code job-lock-time}; keeps every deadline calculation far from overflow. */
    static final Duration MAX_JOB_LOCK_TIME = Duration.ofDays(7);

    private static final Pattern TABLE = Pattern.compile("[a-z][a-z0-9_]{0,79}");

    private String auth;
    private String instanceUrl;
    private String username;
    private String password;
    private String clientId;
    private String clientSecret;
    private List<String> allowedTables = new ArrayList<>();
    private Duration tokenMaxAge = Duration.ofMinutes(25);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(5);
    private Duration maxCallDuration = Duration.ofSeconds(240);
    private Duration jobLockTime = DEFAULT_JOB_LOCK_TIME;
    private boolean retryUnsafeOperations;
    private int pageSize = 100;
    /** The highest {@code max-query-records}: all records of a query are held in memory, twice (maps and JSON text). */
    public static final int MAX_MAX_QUERY_RECORDS = 100_000;

    private int maxQueryRecords = 10_000;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    /** {@code basic}, {@code oauth-password} or {@code oauth-client-credentials}; required. */
    public String getAuth() {
        return auth;
    }

    public void setAuth(String auth) {
        this.auth = blankToNull(auth) == null ? null : auth.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * The base URL of the instance, for example {@code https://acme.service-now.com}; required. Must be
     * https, or http to a loopback host (local fakes and tests). The Table API is {@code
     * <instance-url>/api/now/table}, the token endpoint {@code <instance-url>/oauth_token.do}.
     */
    public String getInstanceUrl() {
        return instanceUrl;
    }

    public void setInstanceUrl(String instanceUrl) {
        String text = blankToNull(instanceUrl);
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        this.instanceUrl = text;
    }

    /** The integration user (modes {@code basic} and {@code oauth-password}). */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** The integration user's password (modes {@code basic} and {@code oauth-password}); a secret. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password == null || password.isEmpty() ? null : password;
    }

    /** The Client ID of the Application Registry record (OAuth modes). */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = blankToNull(clientId);
    }

    /** The Client Secret of the Application Registry record (OAuth modes); a secret. */
    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret == null || clientSecret.isEmpty() ? null : clientSecret;
    }

    /**
     * The tables a call may address (for example {@code incident, sc_request, change_request});
     * empty (the default) allows every table the integration user can reach. A call to another table
     * fails before any request is made.
     */
    public List<String> getAllowedTables() {
        return allowedTables;
    }

    public void setAllowedTables(List<String> allowedTables) {
        List<String> copy = new ArrayList<>();
        if (allowedTables != null) {
            for (String table : allowedTables) {
                if (table != null && !table.isBlank()) {
                    copy.add(table.trim());
                }
            }
        }
        this.allowedTables = copy;
    }

    /**
     * The longest an OAuth access token is used before a new one is requested; the token answer's
     * {@code expires_in} (less a safety margin) applies when it is shorter. Default 25 minutes
     * (ServiceNow's default token lifespan is 30 minutes). A call that answers HTTP 401 requests a new
     * token once.
     */
    public Duration getTokenMaxAge() {
        return tokenMaxAge;
    }

    public void setTokenMaxAge(Duration tokenMaxAge) {
        this.tokenMaxAge = tokenMaxAge;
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

    /** The longest single wait; a longer {@code Retry-After} fails the call at once. Default 5 s. */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * Whether {@code create} and {@code update} are retried after HTTP 502, 503 or 504 too: ServiceNow
     * may have written the record before the answer failed, so a retry can create a duplicate record
     * or append a journal entry (such as {@code work_notes}) twice. Default {@code false}.
     */
    public boolean isRetryUnsafeOperations() {
        return retryUnsafeOperations;
    }

    public void setRetryUnsafeOperations(boolean retryUnsafeOperations) {
        this.retryUnsafeOperations = retryUnsafeOperations;
    }

    /**
     * The longest one operation may take, all its requests, retries, waits and token requests
     * included; default 240 s. The calls run inside the engine transaction, so this must stay below
     * the job executor's lock time (Operaton's default {@code lockTimeInMillis} is 300000): a job
     * still running when its lock expires is executed a second time. At startup the worst case of one
     * request (two token requests and the request, each with all retries and waits) must fit; a
     * {@code query} that reads several pages fails once the whole operation would exceed it.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * The lock time of the engine's job executor ({@code lockTimeInMillis}); default 5 minutes, like
     * Operaton's. {@code max-call-duration} may not exceed it. Set it when the engine's job executor
     * uses another lock time.
     */
    public Duration getJobLockTime() {
        return jobLockTime;
    }

    public void setJobLockTime(Duration jobLockTime) {
        this.jobLockTime = jobLockTime;
    }

    /** Records requested per page ({@code sysparm_limit}) by a {@code query}; default 100, 1 to 1000. */
    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    /** The largest {@code maxRecords} a {@code query} may ask for; default 10000. */
    public int getMaxQueryRecords() {
        return maxQueryRecords;
    }

    public void setMaxQueryRecords(int maxQueryRecords) {
        this.maxQueryRecords = maxQueryRecords;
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

    boolean isBasic() {
        return AUTH_BASIC.equals(auth);
    }

    boolean isOAuth() {
        return !isBasic();
    }

    /** Whether {@code table} may be addressed: it is allowed, or no allow-list is configured. */
    boolean allows(String table) {
        return allowedTables.isEmpty() || allowedTables.contains(table);
    }

    /**
     * The longest one REST request can take: for the OAuth modes at most two token requests (one at
     * the start, one after an HTTP 401), each with {@code 1 + max-retries} attempts of up to {@code
     * request-timeout} and {@code max-retries} waits of up to {@code max-retry-wait}, plus the request
     * itself with {@code 2 + max-retries} attempts (the one repeat after HTTP 401 included) and {@code
     * max-retries} waits.
     *
     * @throws ArithmeticException when the settings are too large to add up
     */
    Duration worstCaseRequestDuration() {
        Duration waits = maxRetryWait.multipliedBy(maxRetries);
        Duration request = requestTimeout.multipliedBy(2L + maxRetries).plus(waits);
        if (!isOAuth()) {
            return request;
        }
        Duration token = requestTimeout.multipliedBy(1L + maxRetries).plus(waits);
        return token.multipliedBy(2).plus(request);
    }

    /**
     * A copy of every setting. {@link ServiceNowRegistry} validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    ServiceNowInstanceConfig copy() {
        ServiceNowInstanceConfig copy = new ServiceNowInstanceConfig();
        copy.auth = auth;
        copy.instanceUrl = instanceUrl;
        copy.username = username;
        copy.password = password;
        copy.clientId = clientId;
        copy.clientSecret = clientSecret;
        copy.tokenMaxAge = tokenMaxAge;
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
        copy.allowedTables = new ArrayList<>(allowedTables);
        return copy;
    }

    /** Checks the configuration; throws {@link ServiceNowException} naming the instance and the problem. */
    void validate(String name) {
        String where = "ServiceNow instance '" + name + "': ";
        if (auth == null) {
            throw new ServiceNowException(where + "auth is required: " + AUTH_BASIC + ", " + AUTH_OAUTH_PASSWORD
                    + " or " + AUTH_OAUTH_CLIENT_CREDENTIALS);
        }
        if (!Set.of(AUTH_BASIC, AUTH_OAUTH_PASSWORD, AUTH_OAUTH_CLIENT_CREDENTIALS)
                .contains(auth)) {
            throw new ServiceNowException(where + "auth must be " + AUTH_BASIC + ", " + AUTH_OAUTH_PASSWORD + " or "
                    + AUTH_OAUTH_CLIENT_CREDENTIALS);
        }
        checkSecureUrl(where, "instance-url", instanceUrl);
        switch (auth) {
            case AUTH_BASIC -> {
                require(where, "username", username, auth);
                require(where, "password", password, auth);
                forbid(where, "client-id", clientId, auth);
                forbid(where, "client-secret", clientSecret, auth);
                if (username.indexOf(':') >= 0) {
                    throw new ServiceNowException(where + "username must not contain ':' (basic authentication)");
                }
            }
            case AUTH_OAUTH_PASSWORD -> {
                require(where, "client-id", clientId, auth);
                require(where, "client-secret", clientSecret, auth);
                require(where, "username", username, auth);
                require(where, "password", password, auth);
            }
            default -> {
                require(where, "client-id", clientId, auth);
                require(where, "client-secret", clientSecret, auth);
                forbid(where, "username", username, auth);
                forbid(where, "password", password, auth);
            }
        }
        for (String table : allowedTables) {
            if (!TABLE.matcher(table).matches()) {
                throw new ServiceNowException(where + "allowed-tables must hold table names (lower-case letters,"
                        + " digits and '_', starting with a letter)");
            }
        }
        checkPositive(where, "token-max-age", tokenMaxAge);
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new ServiceNowException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        checkPositive(where, "max-call-duration", maxCallDuration);
        checkPositive(where, "job-lock-time", jobLockTime);
        if (jobLockTime.compareTo(MAX_JOB_LOCK_TIME) > 0) {
            throw new ServiceNowException(
                    where + "job-lock-time must be at most " + MAX_JOB_LOCK_TIME + ", was " + jobLockTime);
        }
        if (maxCallDuration.compareTo(jobLockTime) > 0) {
            throw new ServiceNowException(where + "max-call-duration " + maxCallDuration
                    + " is longer than the job lock time " + jobLockTime + " (job-lock-time, default "
                    + DEFAULT_JOB_LOCK_TIME + "): a job still running when its lock expires is executed a second"
                    + " time; lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                    + " longer lock time");
        }
        checkBudget(where);
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new ServiceNowException(
                    where + "page-size must be between 1 and " + MAX_PAGE_SIZE + ", was " + pageSize);
        }
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new ServiceNowException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, 4000 on the other databases), was "
                    + stringVariableLimit);
        }
        if (maxQueryRecords < 1 || maxQueryRecords > MAX_MAX_QUERY_RECORDS) {
            throw new ServiceNowException(where + "max-query-records must be between 1 and " + MAX_MAX_QUERY_RECORDS
                    + ", was " + maxQueryRecords);
        }
    }

    /** The worst case of one request must fit into {@code max-call-duration}, and a token must outlive it. */
    private void checkBudget(String where) {
        Duration worst;
        try {
            worst = worstCaseRequestDuration();
        } catch (ArithmeticException e) {
            throw new ServiceNowException(
                    where + "request-timeout, max-retries and max-retry-wait are too large to"
                            + " fit into max-call-duration " + maxCallDuration,
                    e);
        }
        if (worst.compareTo(maxCallDuration) >= 0) {
            throw new ServiceNowException(where + "one request can take up to " + worst
                    + ", not below max-call-duration " + maxCallDuration + " (request-timeout " + requestTimeout
                    + ", max-retries " + maxRetries + ", max-retry-wait " + maxRetryWait
                    + "); lower request-timeout, max-retries or max-retry-wait, or raise max-call-duration while"
                    + " keeping it below the job lock time (Operaton default 300000 ms)");
        }
        if (isOAuth() && tokenMaxAge.compareTo(maxCallDuration) <= 0) {
            throw new ServiceNowException(where + "token-max-age " + tokenMaxAge + " must be longer than"
                    + " max-call-duration " + maxCallDuration);
        }
    }

    private static void require(String where, String property, String value, String mode) {
        if (value == null) {
            throw new ServiceNowException(where + property + " is required for auth " + mode);
        }
    }

    private static void forbid(String where, String property, String value, String mode) {
        if (value != null) {
            throw new ServiceNowException(where + property + " is not used by auth " + mode + "; remove it");
        }
    }

    /**
     * Credentials and tokens travel to this URL: an absolute {@code https} URL, {@code http} only for
     * a loopback host (tests, local fakes).
     */
    static void checkSecureUrl(String where, String property, String value) {
        if (value == null) {
            throw new ServiceNowException(where + property + " is required");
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
            throw new ServiceNowException(
                    where + property + " is not a valid absolute https URL without user info or query (http is"
                            + " accepted only for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new ServiceNowException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "ServiceNowInstanceConfig[auth=" + auth + ", instanceUrl=" + instanceUrl + ", credentials hidden]";
    }
}
