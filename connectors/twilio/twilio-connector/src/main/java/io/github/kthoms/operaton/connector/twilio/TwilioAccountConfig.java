/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import io.github.kthoms.operaton.connector.twilio.internal.Phones;
import io.github.kthoms.operaton.connector.twilio.internal.Urls;
import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * The configuration of one Twilio account, a plain bean so that a plain engine can build it by hand and the
 * Spring Boot starter can bind it. Validated by {@link #validate(String)} when the registry is built. Secrets
 * are never part of {@link #toString()}.
 *
 * <p>Authentication, exactly one of:
 *
 * <ul>
 *   <li>{@code authToken}: the account SID and its auth token;
 *   <li>{@code apiKeySid} and {@code apiKeySecret}: an API key (preferred; it can be revoked without touching
 *       the account). The calls still run in the account named by {@code accountSid}.
 * </ul>
 *
 * <p>Not thread-safe while being configured; treat it as immutable once handed to a registry.
 */
public class TwilioAccountConfig {

    private static final Pattern ACCOUNT_SID = Pattern.compile("AC[0-9a-fA-F]{32}");
    private static final Pattern API_KEY_SID = Pattern.compile("SK[0-9a-fA-F]{32}");
    private static final Pattern MESSAGING_SERVICE_SID = Pattern.compile("MG[0-9a-fA-F]{32}");
    private static final Pattern VERIFY_SERVICE_SID = Pattern.compile("VA[0-9a-fA-F]{32}");
    private static final Duration MAX_DURATION = Duration.ofHours(1);

    private String accountSid;
    private String authToken;
    private String apiKeySid;
    private String apiKeySecret;
    private String baseUrl = "https://api.twilio.com/2010-04-01";
    private String verifyBaseUrl = "https://verify.twilio.com/v2";
    private String defaultFrom;
    private String defaultMessagingServiceSid;
    private String defaultVerifyServiceSid;
    private String defaultStatusCallback;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(20);
    private Duration maxCallDuration = Duration.ofMinutes(3);
    private boolean frozen;

    /** A validated, frozen snapshot: the registry's copy cannot change after the engine started. */
    TwilioAccountConfig snapshot(String name) {
        validate(name);
        TwilioAccountConfig copy = new TwilioAccountConfig();
        copy.accountSid = accountSid;
        copy.authToken = authToken;
        copy.apiKeySid = apiKeySid;
        copy.apiKeySecret = apiKeySecret;
        copy.baseUrl = baseUrl;
        copy.verifyBaseUrl = verifyBaseUrl;
        copy.defaultFrom = defaultFrom;
        copy.defaultMessagingServiceSid = defaultMessagingServiceSid;
        copy.defaultVerifyServiceSid = defaultVerifyServiceSid;
        copy.defaultStatusCallback = defaultStatusCallback;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.frozen = true;
        return copy;
    }

    private void mutable() {
        if (frozen) {
            throw new TwilioException(
                    "This Twilio account configuration belongs to a started engine and cannot be changed");
        }
    }

    public String getAccountSid() {
        return accountSid;
    }

    /** The account SID ({@code AC} plus 32 hex digits). Required; it is part of every request path. */
    public void setAccountSid(String accountSid) {
        mutable();
        this.accountSid = accountSid;
    }

    public String getAuthToken() {
        return authToken;
    }

    /** The auth token of the account. Use this or an API key. */
    public void setAuthToken(String authToken) {
        mutable();
        this.authToken = authToken;
    }

    public String getApiKeySid() {
        return apiKeySid;
    }

    /** The SID of an API key ({@code SK} plus 32 hex digits). */
    public void setApiKeySid(String apiKeySid) {
        mutable();
        this.apiKeySid = apiKeySid;
    }

    public String getApiKeySecret() {
        return apiKeySecret;
    }

    /** The secret of the API key; Twilio shows it once, when the key is created. */
    public void setApiKeySecret(String apiKeySecret) {
        mutable();
        this.apiKeySecret = apiKeySecret;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * The Messaging API endpoint including the version, default {@code https://api.twilio.com/2010-04-01}. Must
     * be HTTPS, except for a loopback host (a local stub), because every call carries the credentials.
     */
    public void setBaseUrl(String baseUrl) {
        mutable();
        this.baseUrl = baseUrl;
    }

    public String getVerifyBaseUrl() {
        return verifyBaseUrl;
    }

    /** The Verify API endpoint including the version, default {@code https://verify.twilio.com/v2}; HTTPS rule as for the base URL. */
    public void setVerifyBaseUrl(String verifyBaseUrl) {
        mutable();
        this.verifyBaseUrl = verifyBaseUrl;
    }

    public String getDefaultFrom() {
        return defaultFrom;
    }

    /** Sender (E.164 number, {@code whatsapp:+...} or alphanumeric id) used when a call names no {@code from} or {@code messagingServiceSid}. */
    public void setDefaultFrom(String defaultFrom) {
        mutable();
        this.defaultFrom = defaultFrom;
    }

    public String getDefaultMessagingServiceSid() {
        return defaultMessagingServiceSid;
    }

    /** Messaging Service ({@code MG...}) used when a call names no {@code from} or {@code messagingServiceSid}; excludes {@code defaultFrom}. */
    public void setDefaultMessagingServiceSid(String defaultMessagingServiceSid) {
        mutable();
        this.defaultMessagingServiceSid = defaultMessagingServiceSid;
    }

    public String getDefaultVerifyServiceSid() {
        return defaultVerifyServiceSid;
    }

    /** Verify Service ({@code VA...}) used when a call names no {@code verifyServiceSid}. */
    public void setDefaultVerifyServiceSid(String defaultVerifyServiceSid) {
        mutable();
        this.defaultVerifyServiceSid = defaultVerifyServiceSid;
    }

    public String getDefaultStatusCallback() {
        return defaultStatusCallback;
    }

    /**
     * URL that receives the delivery status of every message sent by this account, unless a call names its own {@code
     * statusCallback}. HTTPS (plain http for localhost only). If the URL carries a secret (Basic credentials as user
     * information), configure it here and not per call: a per-call value is a process variable and ends up in history.
     */
    public void setDefaultStatusCallback(String defaultStatusCallback) {
        mutable();
        this.defaultStatusCallback = defaultStatusCallback;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        mutable();
        this.connectTimeout = connectTimeout;
    }

    /** Deadline for one whole exchange: request, response headers and the complete body. Default 30 seconds. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        mutable();
        this.requestTimeout = requestTimeout;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    /** How often a call is repeated after HTTP 429 (Twilio code 20429), and a read after a server error; 0 to 10, default 2. A send is never repeated after a server error or a lost answer. */
    public void setMaxRetries(int maxRetries) {
        mutable();
        this.maxRetries = maxRetries;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    /** The wait between retries when Twilio names none ({@code Retry-After}). */
    public void setRetryDelay(Duration retryDelay) {
        mutable();
        this.retryDelay = retryDelay;
    }

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    /** The longest wait the connector accepts before a retry; a longer {@code Retry-After} fails the call. */
    public void setMaxRetryWait(Duration maxRetryWait) {
        mutable();
        this.maxRetryWait = maxRetryWait;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    /**
     * The longest one call may take across all its attempts, including the waits between them: no retry starts
     * when it could not finish inside it (the wait plus one {@code request-timeout} must still fit). At least
     * {@code request-timeout}, at most 1 hour; default 3 minutes, above the worst case of the default retry settings (130 seconds).
     */
    public void setMaxCallDuration(Duration maxCallDuration) {
        mutable();
        this.maxCallDuration = maxCallDuration;
    }

    /** The secrets of this account, for scrubbing them from text. */
    public java.util.List<String> secrets() {
        java.util.List<String> secrets = new java.util.ArrayList<>();
        for (String secret : new String[] {authToken, apiKeySecret}) {
            if (secret != null && !secret.isBlank()) {
                secrets.add(secret);
            }
        }
        return secrets;
    }

    /**
     * The longest time one call can take: every attempt's timeout plus the longest wait before each retry, at most
     * {@code max-call-duration}.
     */
    public Duration worstCaseCall() {
        Duration formula = requestTimeout.multipliedBy(maxRetries + 1L).plus(maxRetryWait.multipliedBy(maxRetries));
        return formula.compareTo(maxCallDuration) < 0 ? formula : maxCallDuration;
    }

    /**
     * Checks the configuration.
     *
     * @param name the account's name, for the messages
     * @throws TwilioException for the first problem found; the message never contains a credential
     */
    public void validate(String name) {
        String where = "Twilio account '" + name + "': ";
        if (accountSid == null || !ACCOUNT_SID.matcher(accountSid).matches()) {
            throw new TwilioException(where + "account-sid is required and must be 'AC' plus 32 hex digits");
        }
        boolean token = authToken != null && !authToken.isBlank();
        boolean key = apiKeySid != null && !apiKeySid.isBlank();
        boolean secret = apiKeySecret != null && !apiKeySecret.isBlank();
        if (!token && !key && !secret) {
            throw new TwilioException(where + "no credential: set auth-token, or api-key-sid and api-key-secret");
        }
        if (token && (key || secret)) {
            throw new TwilioException(
                    where + "set either auth-token or an API key (api-key-sid and api-key-secret), not both");
        }
        if (!token && (!key || !secret)) {
            throw new TwilioException(where + "an API key needs both api-key-sid and api-key-secret");
        }
        if (key && !API_KEY_SID.matcher(apiKeySid).matches()) {
            throw new TwilioException(where + "api-key-sid must be 'SK' plus 32 hex digits");
        }
        if (frozen) {
            return;
        }
        baseUrl = checkUrl(where, "base-url", baseUrl);
        verifyBaseUrl = checkUrl(where, "verify-base-url", verifyBaseUrl);
        boolean from = defaultFrom != null && !defaultFrom.isBlank();
        boolean service = defaultMessagingServiceSid != null && !defaultMessagingServiceSid.isBlank();
        if (from && service) {
            throw new TwilioException(where + "set either default-from or default-messaging-service-sid, not both");
        }
        if (from && !Phones.isAddress(defaultFrom) && !Phones.isAlphanumericSender(defaultFrom)) {
            throw new TwilioException(
                    where + "default-from must be an E.164 number, a whatsapp: number or an alphanumeric sender id");
        }
        if (service
                && !MESSAGING_SERVICE_SID.matcher(defaultMessagingServiceSid).matches()) {
            throw new TwilioException(where + "default-messaging-service-sid must be 'MG' plus 32 hex digits");
        }
        if (defaultVerifyServiceSid != null
                && !defaultVerifyServiceSid.isBlank()
                && !VERIFY_SERVICE_SID.matcher(defaultVerifyServiceSid).matches()) {
            throw new TwilioException(where + "default-verify-service-sid must be 'VA' plus 32 hex digits");
        }
        if (defaultStatusCallback != null && !defaultStatusCallback.isBlank()) {
            defaultStatusCallback = Urls.checkCallback(where, "default-status-callback", defaultStatusCallback);
        }
        positive(where, "connect-timeout", connectTimeout);
        positive(where, "request-timeout", requestTimeout);
        if (requestTimeout.compareTo(MAX_DURATION) > 0 || connectTimeout.compareTo(MAX_DURATION) > 0) {
            throw new TwilioException(where + "connect-timeout and request-timeout must not exceed " + MAX_DURATION);
        }
        if (retryDelay == null || retryDelay.isNegative()) {
            throw new TwilioException(where + "retry-delay must not be negative");
        }
        if (maxRetryWait == null || maxRetryWait.isNegative()) {
            throw new TwilioException(where + "max-retry-wait must not be negative");
        }
        if (retryDelay.compareTo(MAX_DURATION) > 0 || maxRetryWait.compareTo(MAX_DURATION) > 0) {
            throw new TwilioException(where + "retry-delay and max-retry-wait must not exceed " + MAX_DURATION);
        }
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new TwilioException(
                    where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new TwilioException(where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new TwilioException(where + "max-retries must be between 0 and 10");
        }
    }

    private static void positive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new TwilioException(where + property + " must be a positive duration");
        }
    }

    private static String checkUrl(String where, String property, String value) {
        if (value == null || value.isBlank()) {
            throw new TwilioException(where + property + " is required");
        }
        URI uri = Urls.checkAbsoluteHttp(where, property, value);
        Urls.requireHttpsOrLoopback(
                where, property, uri, "every call carries the credentials (plain http is allowed for localhost only)");
        if (uri.getRawUserInfo() != null) {
            throw new TwilioException(where + property + " must not contain user information");
        }
        String stripped = value.strip();
        return stripped.endsWith("/") ? stripped.substring(0, stripped.length() - 1) : stripped;
    }

    @Override
    public String toString() {
        return "TwilioAccountConfig[accountSid=" + accountSid + ", credential="
                + (authToken != null && !authToken.isBlank() ? "auth-token" : "api-key") + ", baseUrl=" + baseUrl
                + ", verifyBaseUrl=" + verifyBaseUrl + ", defaultFrom=" + Phones.mask(defaultFrom)
                + ", defaultMessagingServiceSid=" + defaultMessagingServiceSid + ", defaultVerifyServiceSid="
                + defaultVerifyServiceSid + "]";
    }
}
