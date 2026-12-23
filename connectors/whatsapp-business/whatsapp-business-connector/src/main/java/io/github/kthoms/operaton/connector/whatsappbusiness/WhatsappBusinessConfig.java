/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import io.github.kthoms.operaton.connector.whatsappbusiness.internal.LongText;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The settings of the WhatsApp Business connector: the account (phone number id, access token), the Graph API endpoint,
 * the call limits and the inbound webhook (app secret, verify token, the names that route events into processes). A
 * plain bean; {@link #validate()} rejects invalid values with a message that names the setting, never its value.
 * Credentials come from configuration only, never from process variables, and {@link #toString()} hides them.
 *
 * <p>Not thread-safe while it is being filled; the plugin takes a validated {@link #copy()} and never changes it.
 */
public class WhatsappBusinessConfig {

    /** The Graph API host used unless {@code base-url} is set. */
    public static final String DEFAULT_BASE_URL = "https://graph.facebook.com";

    /** The Graph API version used unless {@code api-version} is set. */
    public static final String DEFAULT_API_VERSION = "v21.0";

    private static final Pattern API_VERSION = Pattern.compile("v\\d{1,3}\\.\\d{1,2}");
    private static final Pattern DIGITS = Pattern.compile("\\d{1,40}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]{0,99}");
    private static final Pattern MESSAGE_NAME = Pattern.compile("[^\\s]{1,100}");
    private static final Duration MAX_TIMEOUT = Duration.ofMinutes(10);

    private String accessToken;
    private String phoneNumberId;
    private String businessAccountId;
    private String apiVersion = DEFAULT_API_VERSION;
    private String baseUrl = DEFAULT_BASE_URL;
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(15);
    private Duration maxCallDuration = Duration.ofSeconds(45);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;
    private String appSecret;
    private String webhookVerifyToken;
    private String replyMessageName = "whatsappReply";
    private String statusMessageName = "whatsappStatus";
    private String contactVariable = "whatsappContact";
    private String messageIdVariable = "whatsappMessageId";
    private Duration maxEventAge = Duration.ZERO;
    private int rememberedEvents = 10_000;

    /** The permanent or system-user access token of the WhatsApp Business account; required, never logged. */
    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public String getAccessToken() {
        return accessToken;
    }

    /** The id of the business phone number messages are sent from (digits); required. */
    public void setPhoneNumberId(String phoneNumberId) {
        this.phoneNumberId = phoneNumberId;
    }

    public String getPhoneNumberId() {
        return phoneNumberId;
    }

    /** The id of the WhatsApp Business account (digits); optional, informational for the inbound side. */
    public void setBusinessAccountId(String businessAccountId) {
        this.businessAccountId = businessAccountId;
    }

    public String getBusinessAccountId() {
        return businessAccountId;
    }

    /** The Graph API version, such as {@code v21.0}; default {@value #DEFAULT_API_VERSION}. */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    public String getApiVersion() {
        return apiVersion;
    }

    /**
     * The Graph API base URL, default {@value #DEFAULT_BASE_URL}. Set from configuration only: a call never takes a
     * host from a process variable. Plain {@code http} is refused unless the host is a loopback address or {@link
     * #setAllowInsecureHttp(boolean)} is on.
     */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /** Allows plain {@code http} to a host that is not a loopback address (a proxy in a trusted network); default off. */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    /** The time to open a connection, 1 ms to 10 minutes, default 5 s. */
    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    /** The time one attempt may take until the answer is read completely, 1 ms to 10 minutes, default 15 s. */
    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    /**
     * The time a whole call may take including retries and the waits between them, at least the request timeout, at most
     * 10 minutes, default 45 s.
     */
    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    /** How often a call that Meta throttled (HTTP 429 or a throttling error code) is repeated, 0 to 10, default 2. */
    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    /** The wait before a retry when the answer has no {@code Retry-After}, up to 10 minutes, default 1 s. */
    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    /**
     * The longest {@code Retry-After} that is waited for, up to 10 minutes, default 30 s; a longer request fails the call
     * at once so that the job retry takes over.
     */
    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    /** The longest text stored in a string variable, 1 to 4000, default 2000 (the Oracle column width). */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /** The app secret of the Meta app, the key of the {@code X-Hub-Signature-256} HMAC; required for the webhook. */
    public void setAppSecret(String appSecret) {
        this.appSecret = appSecret;
    }

    public String getAppSecret() {
        return appSecret;
    }

    /** The verify token entered in the Meta app dashboard, compared in the GET handshake; required for the webhook. */
    public void setWebhookVerifyToken(String webhookVerifyToken) {
        this.webhookVerifyToken = webhookVerifyToken;
    }

    public String getWebhookVerifyToken() {
        return webhookVerifyToken;
    }

    /** The message name a customer reply is correlated with, default {@code whatsappReply}. */
    public void setReplyMessageName(String replyMessageName) {
        this.replyMessageName = replyMessageName;
    }

    public String getReplyMessageName() {
        return replyMessageName;
    }

    /** The message name a delivery status update is correlated with, default {@code whatsappStatus}. */
    public void setStatusMessageName(String statusMessageName) {
        this.statusMessageName = statusMessageName;
    }

    public String getStatusMessageName() {
        return statusMessageName;
    }

    /**
     * The process variable that holds the contact (the customer's phone number as WhatsApp reports it, digits only);
     * a reply is correlated to the process instances whose variable equals the sender. Default {@code whatsappContact}.
     */
    public void setContactVariable(String contactVariable) {
        this.contactVariable = contactVariable;
    }

    public String getContactVariable() {
        return contactVariable;
    }

    /**
     * The process variable that holds a sent message's id; a status update is correlated to the process instances
     * whose variable equals the id of the message. Default {@code whatsappMessageId}, the variable the delegate sets.
     */
    public void setMessageIdVariable(String messageIdVariable) {
        this.messageIdVariable = messageIdVariable;
    }

    public String getMessageIdVariable() {
        return messageIdVariable;
    }

    /**
     * Events older than this (by the timestamp WhatsApp reports) are acknowledged and ignored; zero (default) turns the
     * check off. The timestamp is not covered by a signature of its own, so it narrows a replay window but does not
     * replace the duplicate check.
     */
    public void setMaxEventAge(Duration maxEventAge) {
        this.maxEventAge = maxEventAge;
    }

    public Duration getMaxEventAge() {
        return maxEventAge;
    }

    /** How many event ids are remembered to drop duplicate deliveries, 1 to 1000000, default 10000. */
    public void setRememberedEvents(int rememberedEvents) {
        this.rememberedEvents = rememberedEvents;
    }

    public int getRememberedEvents() {
        return rememberedEvents;
    }

    /** Whether the inbound webhook can be served: the app secret and the verify token are both set. */
    public boolean inboundConfigured() {
        return notBlank(appSecret) && notBlank(webhookVerifyToken);
    }

    /** The secrets of this configuration, for the removal from texts. */
    List<String> secrets() {
        return List.of(accessToken, appSecret, webhookVerifyToken).stream()
                .filter(WhatsappBusinessConfig::notBlank)
                .toList();
    }

    /** A copy; the plugin works on a snapshot so a later change of the caller's bean cannot bypass validation. */
    public WhatsappBusinessConfig copy() {
        WhatsappBusinessConfig copy = new WhatsappBusinessConfig();
        copy.accessToken = accessToken;
        copy.phoneNumberId = phoneNumberId;
        copy.businessAccountId = businessAccountId;
        copy.apiVersion = apiVersion;
        copy.baseUrl = baseUrl;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.stringVariableLimit = stringVariableLimit;
        copy.appSecret = appSecret;
        copy.webhookVerifyToken = webhookVerifyToken;
        copy.replyMessageName = replyMessageName;
        copy.statusMessageName = statusMessageName;
        copy.contactVariable = contactVariable;
        copy.messageIdVariable = messageIdVariable;
        copy.maxEventAge = maxEventAge;
        copy.rememberedEvents = rememberedEvents;
        return copy;
    }

    /**
     * Checks every setting.
     *
     * @throws WhatsappBusinessException naming the first invalid setting and the expected form
     */
    public void validate() {
        if (!notBlank(accessToken)) {
            throw invalid("access-token", "is required (the access token of the WhatsApp Business account)");
        }
        checkSecretForm("access-token", accessToken);
        if (phoneNumberId == null || !DIGITS.matcher(phoneNumberId.strip()).matches()) {
            throw invalid("phone-number-id", "is required and must be digits only");
        }
        if (notBlank(businessAccountId)
                && !DIGITS.matcher(businessAccountId.strip()).matches()) {
            throw invalid("business-account-id", "must be digits only");
        }
        if (apiVersion == null || !API_VERSION.matcher(apiVersion.strip()).matches()) {
            throw invalid("api-version", "must look like v21.0");
        }
        validateBaseUrl();
        duration("connect-timeout", connectTimeout, false);
        duration("request-timeout", requestTimeout, false);
        duration("max-call-duration", maxCallDuration, false);
        duration("retry-delay", retryDelay, true);
        duration("max-retry-wait", maxRetryWait, true);
        if (maxCallDuration.compareTo(requestTimeout) < 0) {
            throw invalid("max-call-duration", "must be at least request-timeout (" + requestTimeout + ")");
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw invalid("max-retries", "must be between 0 and 10");
        }
        LongText.checkLimit(stringVariableLimit);
        if (notBlank(appSecret) != notBlank(webhookVerifyToken)) {
            throw invalid(
                    notBlank(appSecret) ? "webhook-verify-token" : "app-secret",
                    "is required when "
                            + (notBlank(appSecret) ? "app-secret" : "webhook-verify-token")
                            + " is set: the webhook needs both");
        }
        checkSecretForm("app-secret", appSecret);
        checkSecretForm("webhook-verify-token", webhookVerifyToken);
        if (inboundConfigured()) {
            messageName("reply-message-name", replyMessageName);
            messageName("status-message-name", statusMessageName);
            variableName("contact-variable", contactVariable);
            variableName("message-id-variable", messageIdVariable);
            if (maxEventAge == null || maxEventAge.isNegative() || maxEventAge.compareTo(Duration.ofDays(30)) > 0) {
                throw invalid("max-event-age", "must be between PT0S (off) and P30D");
            }
            if (rememberedEvents < 1 || rememberedEvents > 1_000_000) {
                throw invalid("remembered-events", "must be between 1 and 1000000");
            }
        }
    }

    private void validateBaseUrl() {
        if (!notBlank(baseUrl)) {
            throw invalid("base-url", "must not be blank (default " + DEFAULT_BASE_URL + ")");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.strip());
        } catch (IllegalArgumentException e) {
            throw invalid("base-url", "is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || !(scheme.equals("https") || scheme.equals("http"))) {
            throw invalid("base-url", "must be an http(s) URL with a host and without credentials, query or fragment");
        }
        if (scheme.equals("http") && !allowInsecureHttp && !isLoopback(uri.getHost())) {
            throw invalid(
                    "base-url",
                    "uses plain http to a host that is not a loopback address; use https or set allow-insecure-http");
        }
    }

    static boolean isLoopback(String host) {
        return host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
    }

    private static void duration(String name, Duration value, boolean zeroAllowed) {
        if (value == null
                || value.isNegative()
                || (value.isZero() && !zeroAllowed)
                || value.compareTo(MAX_TIMEOUT) > 0) {
            throw invalid(name, "must be a duration " + (zeroAllowed ? "from PT0S" : "above PT0S") + " up to PT10M");
        }
    }

    private static void messageName(String name, String value) {
        if (value == null || !MESSAGE_NAME.matcher(value).matches()) {
            throw invalid(name, "must be a message name without whitespace, 1 to 100 characters");
        }
    }

    private static void variableName(String name, String value) {
        if (value == null || !NAME.matcher(value).matches()) {
            throw invalid(name, "must be a variable name of letters, digits, '_', '.' or '-', 1 to 100 characters");
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * A secret with surrounding whitespace or a control character (typically a trailing newline from a secret file)
     * would be rejected by the HTTP stack on the first send, or never match; names the setting, never the value.
     */
    private static void checkSecretForm(String setting, String value) {
        if (!notBlank(value)) {
            return;
        }
        if (!value.equals(value.strip())) {
            throw invalid(setting, "has leading or trailing whitespace (for example a newline from a secret file)");
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw invalid(setting, "contains a control character");
        }
    }

    private static WhatsappBusinessException invalid(String setting, String problem) {
        return new WhatsappBusinessException("WhatsApp Business setting '" + setting + "' " + problem);
    }

    @Override
    public String toString() {
        return "WhatsappBusinessConfig{phoneNumberId=" + phoneNumberId + ", apiVersion=" + apiVersion + ", baseUrl="
                + baseUrl + ", accessToken=" + (notBlank(accessToken) ? "***" : "unset") + ", appSecret="
                + (notBlank(appSecret) ? "***" : "unset") + ", webhookVerifyToken="
                + (notBlank(webhookVerifyToken) ? "***" : "unset") + "}";
    }
}
