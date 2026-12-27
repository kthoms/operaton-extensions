/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import io.github.kthoms.operaton.connector.docusign.internal.LongText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The settings of one DocuSign account: identity (account id, integration key, impersonated user, RSA private key),
 * environment, network limits and the Connect webhook. {@link #validate()} (called by {@link DocusignPlugin}) rejects
 * a missing or invalid value so that the engine does not start with a half-working connector. Secrets (private key,
 * Connect HMAC keys) are write-only: {@link #toString()} and exception messages never show them. Not thread-safe
 * while being configured; treat it as immutable once handed to the plugin.
 */
public class DocusignConfig {

    /** The default allowed hosts for the account's {@code base_uri}. */
    public static final List<String> DEFAULT_ALLOWED_HOSTS = List.of("*.docusign.net", "*.docusign.com");

    /** The variable the delegates write the polled status to (default result prefix); not allowed as the status variable. */
    static final String DELEGATE_STATUS_VARIABLE = "docusignStatus";

    /** The largest {@code max-document-bytes} accepted: 100 MiB (the download is held in memory, 2-3 copies). */
    public static final long MAX_MAX_DOCUMENT_BYTES = 100L * 1024 * 1024;

    /** The default longest signed document the connector downloads: 25 MiB. */
    public static final long DEFAULT_MAX_DOCUMENT_BYTES = 25L * 1024 * 1024;

    /** The default largest Connect request body: 1 MiB. */
    public static final int DEFAULT_CONNECT_MAX_BODY_BYTES = 1024 * 1024;

    /** The upper bound of {@code connect.max-body-bytes}: 16 MiB (the controller reads one byte more than the cap). */
    public static final int MAX_CONNECT_MAX_BODY_BYTES = 16 * 1024 * 1024;

    /** The upper bound of {@code max-call-duration}: one hour. */
    public static final Duration MAX_CALL_DURATION_LIMIT = Duration.ofHours(1);

    /**
     * The upper bound of {@code connect.tolerance}: 72 hours, three times the default, so a captured delivery cannot be
     * replayed for days by a mistyped value.
     */
    public static final Duration MAX_CONNECT_TOLERANCE = Duration.ofHours(72);

    /** The default {@code string-variable-limit}: 2000, the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The upper bound of {@code string-variable-limit}: 4000, the text column on the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = LongText.MAX_STRING_VARIABLE_LIMIT;

    /** DocuSign environment: the host of the OAuth server. */
    public enum Environment {
        /** The developer sandbox, {@code account-d.docusign.com}. */
        DEMO("account-d.docusign.com"),
        /** Production, {@code account.docusign.com}. */
        PRODUCTION("account.docusign.com");

        private final String authHost;

        Environment(String authHost) {
            this.authHost = authHost;
        }

        public String authHost() {
            return authHost;
        }
    }

    private String accountId;
    private String integrationKey;
    private String userId;
    private String privateKey;
    private Environment environment = Environment.DEMO;
    private String authHost;
    private String baseUri;
    private List<String> allowedHosts = new ArrayList<>(DEFAULT_ALLOWED_HOSTS);
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(15);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private int maxRetries = 2;
    private Duration maxRetryWait = Duration.ofSeconds(10);
    private Duration retryDelay = Duration.ofMillis(500);
    private long maxDocumentBytes = DEFAULT_MAX_DOCUMENT_BYTES;
    private List<String> connectHmacKeys = new ArrayList<>();
    private Duration connectTolerance = Duration.ofHours(24);
    private boolean connectAllowReplay;
    private int connectMaxBodyBytes = DEFAULT_CONNECT_MAX_BODY_BYTES;
    private String messagePrefix = "docusign-envelope-";
    private String envelopeIdVariable = "docusignEnvelopeId";
    private String statusVariable = "docusignEnvelopeStatus";
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    /** The account id (GUID) that envelopes are created in. Required. */
    public void setAccountId(String accountId) {
        this.accountId = accountId;
    }

    public String getAccountId() {
        return accountId;
    }

    /** The integration key (client id) of the app. Required. */
    public void setIntegrationKey(String integrationKey) {
        this.integrationKey = integrationKey;
    }

    public String getIntegrationKey() {
        return integrationKey;
    }

    /** The GUID of the user the integration impersonates (JWT {@code sub}). Required. */
    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getUserId() {
        return userId;
    }

    /**
     * The RSA private key of the integration key, PEM text: PKCS#8 ({@code BEGIN PRIVATE KEY}) or PKCS#1 ({@code
     * BEGIN RSA PRIVATE KEY}, what the DocuSign admin console generates). The two characters {@code \n} stand for a
     * line break, so the key can be kept in a one-line environment variable. Required; never logged.
     */
    public void setPrivateKey(String privateKey) {
        this.privateKey = privateKey;
    }

    String privateKey() {
        return privateKey;
    }

    /** {@link Environment#DEMO} (default) or {@link Environment#PRODUCTION}: selects the OAuth host. */
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    public Environment getEnvironment() {
        return environment;
    }

    /** Overrides the OAuth host of the environment ({@code host[:port]}, no scheme); it must be on the allow-list. */
    public void setAuthHost(String authHost) {
        this.authHost = authHost;
    }

    public String getAuthHost() {
        return authHost;
    }

    /**
     * Overrides the account's {@code base_uri} of the userinfo answer (for example {@code https://demo.docusign.net}).
     * Optional; either way the host must be on the allow-list.
     */
    public void setBaseUri(String baseUri) {
        this.baseUri = baseUri;
    }

    public String getBaseUri() {
        return baseUri;
    }

    /** Hosts the connector may call: exact names or {@code *.suffix}; default {@link #DEFAULT_ALLOWED_HOSTS}. */
    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts == null ? null : new ArrayList<>(allowedHosts);
    }

    public List<String> getAllowedHosts() {
        return allowedHosts == null ? null : List.copyOf(allowedHosts);
    }

    /** Accepts {@code http} URLs and talks plain HTTP to the OAuth host. Only for tests and stand-ins; default false. */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    /** TCP connect timeout, default 5 s. */
    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    /**
     * The longest one attempt (one HTTP request, response body included) may take, default 15 s. What is left of
     * {@code max-call-duration} caps it further.
     */
    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    /**
     * The longest a whole connector call may take: every request of it (token, userinfo, lookup, the operation, the
     * repeat after a 401) and the waits between attempts. At least {@code request-timeout}, at most one hour; the
     * default of 2 minutes stays below the job executor's default lock time of 5 minutes.
     */
    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    /** How often an operation is repeated after a timeout, 429 or 5xx, default 2; 0 turns the retries off. */
    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    /**
     * The longest the connector waits before a retry, default 10 s. A {@code Retry-After} that asks for more fails the
     * call at once (the job's own retry takes over); it is never shortened.
     */
    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    /** The first wait before a repeat when DocuSign sends no {@code Retry-After}, doubled per retry; default 500 ms. */
    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    /**
     * The largest document the download operation accepts, in bytes. Default 25 MiB (26214400); 1 to {@link
     * #MAX_MAX_DOCUMENT_BYTES} (100 MiB), any other value stops the engine. The download is held in memory two to three
     * times and stored in the engine's database: keep it small.
     */
    public void setMaxDocumentBytes(long maxDocumentBytes) {
        this.maxDocumentBytes = maxDocumentBytes;
    }

    public long getMaxDocumentBytes() {
        return maxDocumentBytes;
    }

    /**
     * The Connect HMAC keys; a Connect delivery is accepted when its signature matches any of them (several keys
     * allow a rotation). Required to receive Connect callbacks; never logged.
     */
    public void setConnectHmacKeys(List<String> connectHmacKeys) {
        this.connectHmacKeys = connectHmacKeys == null ? null : new ArrayList<>(connectHmacKeys);
    }

    List<String> connectHmacKeys() {
        return connectHmacKeys == null ? List.of() : List.copyOf(connectHmacKeys);
    }

    /** How many HMAC keys are configured (the keys themselves are not readable). */
    public int getConnectHmacKeyCount() {
        return connectHmacKeys == null ? 0 : connectHmacKeys.size();
    }

    /**
     * Replay window: a Connect delivery whose {@code generatedDateTime} is further from the clock is refused (403).
     * A delivery dated more than 5 minutes in the future (clock skew) is refused as well. Default 24 h, long enough for
     * DocuSign's own redelivery after an outage; positive and at most {@link #MAX_CONNECT_TOLERANCE} ({@code PT72H}). {@link Duration#ZERO} turns the check off, and is accepted only together with {@link
     * #setConnectAllowReplay connect.allow-replay=true}.
     */
    public void setConnectTolerance(Duration connectTolerance) {
        this.connectTolerance = connectTolerance;
    }

    public Duration getConnectTolerance() {
        return connectTolerance;
    }

    /**
     * The explicit opt-in to turn the replay check off: {@code true} requires {@code connect.tolerance=PT0S}, and only
     * then is a captured, validly signed delivery accepted at any time. Default false.
     */
    public void setConnectAllowReplay(boolean connectAllowReplay) {
        this.connectAllowReplay = connectAllowReplay;
    }

    public boolean isConnectAllowReplay() {
        return connectAllowReplay;
    }

    /**
     * The largest Connect request body accepted, in bytes, default 1 MiB, at most 16 MiB; a larger one is answered
     * with 413.
     */
    public void setConnectMaxBodyBytes(int connectMaxBodyBytes) {
        this.connectMaxBodyBytes = connectMaxBodyBytes;
    }

    public int getConnectMaxBodyBytes() {
        return connectMaxBodyBytes;
    }

    /** Prefix of the message names: {@code <prefix>completed}, {@code <prefix>declined}, {@code <prefix>voided}. */
    public void setMessagePrefix(String messagePrefix) {
        this.messagePrefix = messagePrefix;
    }

    public String getMessagePrefix() {
        return messagePrefix;
    }

    /** The process variable that holds the envelope id and is matched on correlation, default docusignEnvelopeId. */
    public void setEnvelopeIdVariable(String envelopeIdVariable) {
        this.envelopeIdVariable = envelopeIdVariable;
    }

    public String getEnvelopeIdVariable() {
        return envelopeIdVariable;
    }

    /** The process variable that receives the final status on correlation, default docusignEnvelopeStatus. */
    public void setStatusVariable(String statusVariable) {
        this.statusVariable = statusVariable;
    }

    public String getStatusVariable() {
        return statusVariable;
    }

    /**
     * The longest DocuSign text the delegates store as a string variable, default 2000 (the text column on Oracle),
     * 1 to 4000 (the column on the other databases). A longer text is stored as a JSON object value, which needs Spin
     * JSON in the engine.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /** The OAuth host in effect. */
    String effectiveAuthHost() {
        if (authHost != null && !authHost.isBlank()) {
            return authHost.trim();
        }
        return environment == null ? null : environment.authHost();
    }

    /**
     * Checks the configuration.
     *
     * @return this
     * @throws DocusignException listing every problem
     */
    public DocusignConfig validate() {
        List<String> problems = new ArrayList<>();
        require(problems, accountId, "account-id");
        require(problems, integrationKey, "integration-key");
        require(problems, userId, "user-id");
        require(problems, privateKey, "private-key");
        if (environment == null) {
            problems.add("environment must be DEMO or PRODUCTION");
        }
        if (allowedHosts == null || allowedHosts.isEmpty()) {
            problems.add("allowed-hosts must list at least one host pattern");
        }
        positive(problems, connectTimeout, "connect-timeout");
        positive(problems, requestTimeout, "request-timeout");
        positive(problems, maxCallDuration, "max-call-duration");
        if (maxCallDuration != null
                && requestTimeout != null
                && !maxCallDuration.isNegative()
                && !requestTimeout.isNegative()
                && maxCallDuration.compareTo(requestTimeout) < 0) {
            problems.add("max-call-duration must be at least request-timeout, was " + maxCallDuration
                    + " against request-timeout " + requestTimeout);
        }
        if (maxCallDuration != null && maxCallDuration.compareTo(MAX_CALL_DURATION_LIMIT) > 0) {
            problems.add("max-call-duration must be at most " + MAX_CALL_DURATION_LIMIT + ", was " + maxCallDuration);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            problems.add("max-retries must be 0 to 10");
        }
        positive(problems, maxRetryWait, "max-retry-wait");
        positive(problems, retryDelay, "retry-delay");
        if (maxDocumentBytes < 1 || maxDocumentBytes > MAX_MAX_DOCUMENT_BYTES) {
            problems.add("max-document-bytes must be 1 to " + MAX_MAX_DOCUMENT_BYTES);
        }
        if (connectTolerance == null || connectTolerance.isNegative()) {
            problems.add("connect.tolerance must be a positive duration");
        } else if (connectTolerance.isZero() && !connectAllowReplay) {
            problems.add("connect.tolerance PT0S turns the replay check off, so that a captured delivery is accepted"
                    + " at any time: set connect.allow-replay=true to accept that, or give a positive window");
        } else if (!connectTolerance.isZero() && connectAllowReplay) {
            problems.add("connect.allow-replay=true needs connect.tolerance=PT0S, was " + connectTolerance);
        } else if (connectTolerance.compareTo(MAX_CONNECT_TOLERANCE) > 0) {
            problems.add("connect.tolerance must be at most " + MAX_CONNECT_TOLERANCE + ", was " + connectTolerance);
        }
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            problems.add("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + " (2000 on Oracle," + " 4000 on the other databases), was " + stringVariableLimit);
        }
        if (connectMaxBodyBytes < 1 || connectMaxBodyBytes > MAX_CONNECT_MAX_BODY_BYTES) {
            problems.add("connect.max-body-bytes must be 1 to " + MAX_CONNECT_MAX_BODY_BYTES);
        }
        if (connectHmacKeys != null) {
            for (String key : connectHmacKeys) {
                if (key == null || key.isBlank()) {
                    problems.add("connect.hmac-keys must not contain an empty key");
                }
            }
        }
        require(problems, messagePrefix, "connect.message-prefix");
        require(problems, envelopeIdVariable, "connect.envelope-id-variable");
        require(problems, statusVariable, "connect.status-variable");
        if (DELEGATE_STATUS_VARIABLE.equals(statusVariable)) {
            problems.add("connect.status-variable must not be '" + DELEGATE_STATUS_VARIABLE
                    + "': the delegates write the polled envelope status there, and the duplicate check of the Connect"
                    + " handler would read it as an event that was correlated before");
        }
        if (!problems.isEmpty()) {
            throw new DocusignException("Invalid DocuSign connector configuration: " + String.join("; ", problems));
        }
        return this;
    }

    private static void require(List<String> problems, String value, String name) {
        if (value == null || value.isBlank()) {
            problems.add(name + " is required");
        }
    }

    private static void positive(List<String> problems, Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            problems.add(name + " must be a positive duration");
        }
    }

    @Override
    public String toString() {
        return "DocusignConfig[accountId=%s, environment=%s, authHost=%s, baseUri=%s, allowedHosts=%s, privateKey=%s, connectHmacKeys=%d]"
                .formatted(
                        accountId,
                        environment == null ? null : environment.name().toLowerCase(Locale.ROOT),
                        effectiveAuthHost(),
                        baseUri,
                        allowedHosts,
                        privateKey == null ? "unset" : "***",
                        getConnectHmacKeyCount());
    }
}
