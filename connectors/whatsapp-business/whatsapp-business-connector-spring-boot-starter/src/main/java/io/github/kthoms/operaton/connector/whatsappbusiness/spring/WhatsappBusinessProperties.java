/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.spring;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessConfig;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessPlugin;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.whatsapp-business.*}; they only map onto the connector's
 * configuration, which validates them (CFG-2).
 */
@ConfigurationProperties(prefix = WhatsappBusinessProperties.PREFIX)
public class WhatsappBusinessProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.whatsapp-business";

    private static final WhatsappBusinessConfig DEFAULTS = new WhatsappBusinessConfig();

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The access token of the WhatsApp Business account (required). */
    private String accessToken;

    /** The id of the business phone number messages are sent from (required, digits). */
    private String phoneNumberId;

    /** The id of the WhatsApp Business account (optional, digits). */
    private String businessAccountId;

    /** The Graph API version. */
    private String apiVersion = DEFAULTS.getApiVersion();

    /** The Graph API base URL. */
    private String baseUrl = DEFAULTS.getBaseUrl();

    /** Allows plain http to a host that is not a loopback address. */
    private boolean allowInsecureHttp = DEFAULTS.isAllowInsecureHttp();

    /** The time to open a connection. */
    private Duration connectTimeout = DEFAULTS.getConnectTimeout();

    /** The time one attempt may take until the answer is read completely. */
    private Duration requestTimeout = DEFAULTS.getRequestTimeout();

    /** The time a whole call may take including retries and waits. */
    private Duration maxCallDuration = DEFAULTS.getMaxCallDuration();

    /** How often a throttled call (HTTP 429 or a throttling error code) is repeated. */
    private int maxRetries = DEFAULTS.getMaxRetries();

    /** The wait before a retry when the answer has no Retry-After. */
    private Duration retryDelay = DEFAULTS.getRetryDelay();

    /** The longest Retry-After that is waited for. */
    private Duration maxRetryWait = DEFAULTS.getMaxRetryWait();

    /** The longest text stored in a string variable, 1 to 4000. */
    private int stringVariableLimit = DEFAULTS.getStringVariableLimit();

    /** The app secret of the Meta app (key of the webhook signature); required with the webhook. */
    private String appSecret;

    /** The verify token of the webhook handshake; required with the webhook. */
    private String webhookVerifyToken;

    /** The message name a customer reply is correlated with. */
    private String replyMessageName = DEFAULTS.getReplyMessageName();

    /** The message name a delivery status update is correlated with. */
    private String statusMessageName = DEFAULTS.getStatusMessageName();

    /** The process variable that holds the contact's phone number. */
    private String contactVariable = DEFAULTS.getContactVariable();

    /** The process variable that holds the id of a sent message. */
    private String messageIdVariable = DEFAULTS.getMessageIdVariable();

    /** Events older than this are ignored; zero turns the check off. */
    private Duration maxEventAge = DEFAULTS.getMaxEventAge();

    /** How many event ids are remembered to drop duplicate deliveries. */
    private int rememberedEvents = DEFAULTS.getRememberedEvents();

    /** The webhook endpoint. */
    private final Webhook webhook = new Webhook();

    /** The webhook endpoint of the starter. */
    public static class Webhook {

        /** Whether the webhook endpoint is exposed (off by default: it needs a public URL and the app secret). */
        private boolean enabled;

        /** The path of the endpoint. */
        private String path = "/operaton-whatsapp-business/webhook";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public String getPhoneNumberId() {
        return phoneNumberId;
    }

    public void setPhoneNumberId(String phoneNumberId) {
        this.phoneNumberId = phoneNumberId;
    }

    public String getBusinessAccountId() {
        return businessAccountId;
    }

    public void setBusinessAccountId(String businessAccountId) {
        this.businessAccountId = businessAccountId;
    }

    public String getApiVersion() {
        return apiVersion;
    }

    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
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

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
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

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public String getAppSecret() {
        return appSecret;
    }

    public void setAppSecret(String appSecret) {
        this.appSecret = appSecret;
    }

    public String getWebhookVerifyToken() {
        return webhookVerifyToken;
    }

    public void setWebhookVerifyToken(String webhookVerifyToken) {
        this.webhookVerifyToken = webhookVerifyToken;
    }

    public String getReplyMessageName() {
        return replyMessageName;
    }

    public void setReplyMessageName(String replyMessageName) {
        this.replyMessageName = replyMessageName;
    }

    public String getStatusMessageName() {
        return statusMessageName;
    }

    public void setStatusMessageName(String statusMessageName) {
        this.statusMessageName = statusMessageName;
    }

    public String getContactVariable() {
        return contactVariable;
    }

    public void setContactVariable(String contactVariable) {
        this.contactVariable = contactVariable;
    }

    public String getMessageIdVariable() {
        return messageIdVariable;
    }

    public void setMessageIdVariable(String messageIdVariable) {
        this.messageIdVariable = messageIdVariable;
    }

    public Duration getMaxEventAge() {
        return maxEventAge;
    }

    public void setMaxEventAge(Duration maxEventAge) {
        this.maxEventAge = maxEventAge;
    }

    public int getRememberedEvents() {
        return rememberedEvents;
    }

    public void setRememberedEvents(int rememberedEvents) {
        this.rememberedEvents = rememberedEvents;
    }

    public Webhook getWebhook() {
        return webhook;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the connector's.
     *
     * @return the plugin
     */
    public WhatsappBusinessPlugin toPlugin() {
        WhatsappBusinessConfig config = new WhatsappBusinessConfig();
        config.setAccessToken(accessToken);
        config.setPhoneNumberId(phoneNumberId);
        config.setBusinessAccountId(businessAccountId);
        config.setApiVersion(apiVersion);
        config.setBaseUrl(baseUrl);
        config.setAllowInsecureHttp(allowInsecureHttp);
        config.setConnectTimeout(connectTimeout);
        config.setRequestTimeout(requestTimeout);
        config.setMaxCallDuration(maxCallDuration);
        config.setMaxRetries(maxRetries);
        config.setRetryDelay(retryDelay);
        config.setMaxRetryWait(maxRetryWait);
        config.setStringVariableLimit(stringVariableLimit);
        config.setAppSecret(appSecret);
        config.setWebhookVerifyToken(webhookVerifyToken);
        config.setReplyMessageName(replyMessageName);
        config.setStatusMessageName(statusMessageName);
        config.setContactVariable(contactVariable);
        config.setMessageIdVariable(messageIdVariable);
        config.setMaxEventAge(maxEventAge);
        config.setRememberedEvents(rememberedEvents);
        WhatsappBusinessPlugin plugin = new WhatsappBusinessPlugin();
        plugin.setConfig(config);
        return plugin;
    }
}
