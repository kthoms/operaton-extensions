/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Configuration of one named Salesforce org: the OAuth 2.0 flow and its credentials, the REST API
 * version and the transport settings. A plain mutable bean so it binds from Spring Boot properties,
 * XML or code; {@link SalesforceRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Two server-to-server flows are supported:
 *
 * <ul>
 *   <li>{@code client-credentials}: the connected (or external client) app's consumer key and secret;
 *       Salesforce runs the calls as the app's configured run-as user. {@code login-url} must be the
 *       org's My Domain URL; see
 *       <a href="https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_client_credentials_flow.htm">OAuth
 *       2.0 Client Credentials Flow for Server-to-Server Integration</a>.
 *   <li>{@code jwt-bearer}: a JWT signed with the private key whose certificate is uploaded to the app,
 *       issued for a pre-authorized {@code username}; see
 *       <a href="https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_jwt_flow.htm">OAuth
 *       2.0 JWT Bearer Flow for Server-to-Server Integration</a>.
 * </ul>
 *
 * <p>The secret and the private key are only ever read from configuration, never from a process
 * variable, and they do not appear in {@link #toString()}, logs or exception messages.
 */
public class SalesforceOrgConfig {

    /** Value of {@link #getAuthFlow()} for the client credentials flow. */
    public static final String FLOW_CLIENT_CREDENTIALS = "client-credentials";
    /** Value of {@link #getAuthFlow()} for the JWT bearer flow. */
    public static final String FLOW_JWT_BEARER = "jwt-bearer";
    /** Default for {@link #getApiVersion()}. */
    public static final String DEFAULT_API_VERSION = "62.0";
    /** Default for {@link #getStringVariableLimit()}: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted {@link #getStringVariableLimit()}: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;
    /** Upsert answers with {@code created} from this API version on; older versions are refused. */
    static final int MIN_API_MAJOR = 46;

    /** Operaton's {@code JobExecutor.lockTimeInMillis} default (300000 ms). */
    static final Duration DEFAULT_JOB_LOCK_TIME = Duration.ofMinutes(5);
    /** The largest accepted {@code job-lock-time}; keeps every deadline calculation far from overflow. */
    static final Duration MAX_JOB_LOCK_TIME = Duration.ofDays(7);

    static final String PRODUCTION_AUDIENCE = "https://login.salesforce.com";
    static final String SANDBOX_AUDIENCE = "https://test.salesforce.com";

    private static final Pattern API_VERSION = Pattern.compile("([1-9][0-9]{1,2})\\.0");

    private String authFlow;
    private String loginUrl;
    private String clientId;
    private String clientSecret;
    private String username;
    private String privateKeyPath;
    private String privateKey;
    private String audience;
    private String instanceUrl;
    private String apiVersion = DEFAULT_API_VERSION;
    private Duration tokenMaxAge = Duration.ofHours(1);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(5);
    private Duration maxCallDuration = Duration.ofSeconds(240);
    private Duration jobLockTime = DEFAULT_JOB_LOCK_TIME;
    private boolean retryUnsafeOperations;
    private int maxQueryRecords = 10_000;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    /** {@code client-credentials} or {@code jwt-bearer}; required. */
    public String getAuthFlow() {
        return authFlow;
    }

    public void setAuthFlow(String authFlow) {
        this.authFlow = blankToNull(authFlow) == null ? null : authFlow.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * The authorization server: the org's My Domain URL ({@code https://acme.my.salesforce.com}), or
     * for the JWT bearer flow also {@code https://login.salesforce.com} / {@code
     * https://test.salesforce.com}; required. The token endpoint is {@code <login-url>/services/oauth2/token}.
     */
    public String getLoginUrl() {
        return loginUrl;
    }

    public void setLoginUrl(String loginUrl) {
        this.loginUrl = trimSlash(loginUrl);
    }

    /** The consumer key of the connected app; required. */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = blankToNull(clientId);
    }

    /** The consumer secret (client credentials flow only); a secret. */
    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = blankToNull(clientSecret);
    }

    /** The Salesforce username the JWT is issued for ({@code sub}; JWT bearer flow only). */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** Path of the PKCS#8 PEM private key (JWT bearer flow); exactly one of path and inline key. */
    public String getPrivateKeyPath() {
        return privateKeyPath;
    }

    public void setPrivateKeyPath(String privateKeyPath) {
        this.privateKeyPath = blankToNull(privateKeyPath);
    }

    /** The PKCS#8 PEM private key itself (JWT bearer flow); a secret. */
    public String getPrivateKey() {
        return privateKey;
    }

    public void setPrivateKey(String privateKey) {
        this.privateKey = blankToNull(privateKey);
    }

    /**
     * The JWT {@code aud} claim (JWT bearer flow). Default {@code https://test.salesforce.com} when
     * {@link #getLoginUrl() login-url} is a sandbox host ({@code test.salesforce.com} or {@code
     * *.sandbox.my.salesforce.com}), otherwise {@code https://login.salesforce.com}, whatever My
     * Domain URL login-url names: Salesforce expects the audience to be the authorization server
     * ({@code login} or {@code test}); set it for an Experience Cloud site.
     */
    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = trimSlash(audience);
    }

    /**
     * Overrides the instance URL the REST calls go to; default the {@code instance_url} of the token
     * answer.
     */
    public String getInstanceUrl() {
        return instanceUrl;
    }

    public void setInstanceUrl(String instanceUrl) {
        this.instanceUrl = trimSlash(instanceUrl);
    }

    /** The pinned REST API version ({@code 62.0}); at least {@code 46.0}. */
    public String getApiVersion() {
        return apiVersion;
    }

    public void setApiVersion(String apiVersion) {
        String text = blankToNull(apiVersion);
        this.apiVersion = text != null && text.startsWith("v") ? text.substring(1) : text;
    }

    /**
     * How long an access token is used before a new one is requested; default 1 h. Salesforce's
     * token answer has no lifetime (it depends on the org's session settings), so the connector also
     * requests a new token once when a call answers HTTP 401.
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
     * Whether {@code create} is retried after HTTP 502, 503 or 504 too: Salesforce may have created
     * the record before the answer failed, so a retry can create a duplicate. Default {@code false}.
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
     * {@code query} that follows {@code nextRecordsUrl} over several pages fails once the whole
     * operation would exceed it.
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

    boolean isJwtBearer() {
        return FLOW_JWT_BEARER.equals(authFlow);
    }

    /** The effective JWT audience: {@link #getAudience()}, else the login or sandbox authorization server. */
    String effectiveAudience() {
        if (audience != null) {
            return audience;
        }
        return isSandboxHost(loginUrl) ? SANDBOX_AUDIENCE : PRODUCTION_AUDIENCE;
    }

    private static boolean isSandboxHost(String url) {
        if (url == null) {
            return false;
        }
        String host;
        try {
            host = URI.create(url).getHost();
        } catch (IllegalArgumentException e) {
            // validate() reports the malformed login-url itself
            return false;
        }
        if (host == null) {
            return false;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("test.salesforce.com") || lower.endsWith(".sandbox.my.salesforce.com");
    }

    /**
     * The longest one REST request can take: at most two token requests (one at the start, one after
     * an HTTP 401), each with {@code 1 + max-retries} attempts of up to {@code request-timeout} and
     * {@code max-retries} waits of up to {@code max-retry-wait}, plus the request itself with {@code
     * 2 + max-retries} attempts (the one repeat after HTTP 401 included) and {@code max-retries} waits.
     *
     * @throws ArithmeticException when the settings are too large to add up
     */
    Duration worstCaseRequestDuration() {
        Duration waits = maxRetryWait.multipliedBy(maxRetries);
        Duration token = requestTimeout.multipliedBy(1L + maxRetries).plus(waits);
        Duration request = requestTimeout.multipliedBy(2L + maxRetries).plus(waits);
        return token.multipliedBy(2).plus(request);
    }

    /**
     * A copy of every setting. {@link SalesforceRegistry} validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    SalesforceOrgConfig copy() {
        SalesforceOrgConfig copy = new SalesforceOrgConfig();
        copy.authFlow = authFlow;
        copy.loginUrl = loginUrl;
        copy.clientId = clientId;
        copy.clientSecret = clientSecret;
        copy.username = username;
        copy.privateKeyPath = privateKeyPath;
        copy.privateKey = privateKey;
        copy.audience = audience;
        copy.instanceUrl = instanceUrl;
        copy.apiVersion = apiVersion;
        copy.tokenMaxAge = tokenMaxAge;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.jobLockTime = jobLockTime;
        copy.retryUnsafeOperations = retryUnsafeOperations;
        copy.maxQueryRecords = maxQueryRecords;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /** Checks the configuration; throws {@link SalesforceException} naming the org and the problem. */
    void validate(String name) {
        String where = "Salesforce org '" + name + "': ";
        if (authFlow == null) {
            throw new SalesforceException(
                    where + "auth-flow is required: " + FLOW_CLIENT_CREDENTIALS + " or " + FLOW_JWT_BEARER);
        }
        if (!FLOW_CLIENT_CREDENTIALS.equals(authFlow) && !FLOW_JWT_BEARER.equals(authFlow)) {
            throw new SalesforceException(
                    where + "auth-flow must be " + FLOW_CLIENT_CREDENTIALS + " or " + FLOW_JWT_BEARER);
        }
        checkSecureUrl(where, "login-url", loginUrl);
        if (clientId == null) {
            throw new SalesforceException(where + "client-id (the consumer key of the connected app) is required");
        }
        if (isJwtBearer()) {
            if (username == null) {
                throw new SalesforceException(where + "the jwt-bearer flow needs 'username'");
            }
            if ((privateKeyPath == null) == (privateKey == null)) {
                throw new SalesforceException(
                        where + "the jwt-bearer flow needs exactly one of private-key-path and private-key");
            }
            if (clientSecret != null) {
                throw new SalesforceException(
                        where + "client-secret belongs to the client-credentials flow;" + " remove it for jwt-bearer");
            }
            checkSecureUrl(where, "audience", effectiveAudience());
        } else {
            if (clientSecret == null) {
                throw new SalesforceException(where + "the client-credentials flow needs 'client-secret'");
            }
            if (privateKeyPath != null || privateKey != null || username != null || audience != null) {
                throw new SalesforceException(where + "username, private-key-path, private-key and audience belong"
                        + " to the jwt-bearer flow; remove them for client-credentials");
            }
            String host = URI.create(loginUrl).getHost();
            if ("login.salesforce.com".equalsIgnoreCase(host) || "test.salesforce.com".equalsIgnoreCase(host)) {
                throw new SalesforceException(where + "the client-credentials flow needs the org's My Domain URL as"
                        + " login-url (https://<my-domain>.my.salesforce.com), not " + host);
            }
        }
        if (instanceUrl != null) {
            checkSecureUrl(where, "instance-url", instanceUrl);
        }
        if (apiVersion == null) {
            throw new SalesforceException(where + "api-version must not be blank");
        }
        var matcher = API_VERSION.matcher(apiVersion);
        if (!matcher.matches() || Integer.parseInt(matcher.group(1)) < MIN_API_MAJOR) {
            throw new SalesforceException(where + "api-version must look like 62.0 and be at least " + MIN_API_MAJOR
                    + ".0, was '" + apiVersion + "'");
        }
        checkPositive(where, "token-max-age", tokenMaxAge);
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new SalesforceException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        checkPositive(where, "max-call-duration", maxCallDuration);
        checkPositive(where, "job-lock-time", jobLockTime);
        if (jobLockTime.compareTo(MAX_JOB_LOCK_TIME) > 0) {
            throw new SalesforceException(
                    where + "job-lock-time must be at most " + MAX_JOB_LOCK_TIME + ", was " + jobLockTime);
        }
        if (maxCallDuration.compareTo(jobLockTime) > 0) {
            throw new SalesforceException(where + "max-call-duration " + maxCallDuration
                    + " is longer than the job lock time " + jobLockTime + " (job-lock-time, default "
                    + DEFAULT_JOB_LOCK_TIME + "): a job still running when its lock expires is executed a second"
                    + " time; lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                    + " longer lock time");
        }
        checkBudget(where);
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new SalesforceException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, 4000 on the other databases), was "
                    + stringVariableLimit);
        }
        if (maxQueryRecords < 1 || maxQueryRecords > 1_000_000) {
            throw new SalesforceException(
                    where + "max-query-records must be between 1 and 1000000, was " + maxQueryRecords);
        }
    }

    /** The worst case of one request must fit into {@code max-call-duration}, and a token must outlive it. */
    private void checkBudget(String where) {
        Duration worst;
        try {
            worst = worstCaseRequestDuration();
        } catch (ArithmeticException e) {
            throw new SalesforceException(
                    where + "request-timeout, max-retries and max-retry-wait are too large to"
                            + " fit into max-call-duration " + maxCallDuration,
                    e);
        }
        if (worst.compareTo(maxCallDuration) >= 0) {
            long r = maxRetries;
            throw new SalesforceException(
                    where + "one request can take up to " + worst + ", not below max-call-duration "
                            + maxCallDuration + ": 2 token requests x ((1 + max-retries " + r + ") x request-timeout "
                            + requestTimeout + " + " + r + " x max-retry-wait " + maxRetryWait + ") + ((2 + " + r
                            + ") x request-timeout + " + r + " x max-retry-wait); lower request-timeout, max-retries or"
                            + " max-retry-wait, or raise max-call-duration while keeping it below the job lock time"
                            + " (Operaton default 300000 ms)");
        }
        if (tokenMaxAge.compareTo(maxCallDuration) <= 0) {
            throw new SalesforceException(where + "token-max-age " + tokenMaxAge + " must be longer than"
                    + " max-call-duration " + maxCallDuration);
        }
    }

    /**
     * Credentials and tokens travel to this URL: an absolute {@code https} URL, {@code http} only for
     * a loopback host (tests, local fakes).
     */
    static void checkSecureUrl(String where, String property, String value) {
        if (value == null) {
            throw new SalesforceException(where + property + " is required");
        }
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            boolean https = "https".equals(uri.getScheme());
            boolean loopbackHttp = "http".equals(uri.getScheme())
                    && host != null
                    && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
            if (host == null || !(https || loopbackHttp) || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException("an absolute https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new SalesforceException(
                    where + property + " is not a valid absolute https URL without query (http is accepted only"
                            + " for localhost, 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new SalesforceException(where + property + " must be a positive duration, was " + value);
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
        return "SalesforceOrgConfig[authFlow=" + authFlow + ", loginUrl=" + loginUrl + ", apiVersion=" + apiVersion
                + ", credentials hidden]";
    }
}
