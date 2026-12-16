/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The configuration of one bot: the token and endpoint of the outbound calls, and how updates arrive. A plain bean so
 * that it binds from Spring Boot properties and from a plain engine configuration alike. Validated once by {@link
 * #validate(String)}; not changed afterwards.
 */
public class TelegramBotConfig {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramBotConfig.class);

    /** The public Bot API server. */
    public static final String DEFAULT_BASE_URL = "https://api.telegram.org";

    /** How a bot receives updates. */
    public enum InboundMode {
        /** No updates are received: the bot only sends. */
        NONE,
        /** The connector calls {@code getUpdates} (long polling). */
        POLLING,
        /** Telegram posts the updates to the application's webhook endpoint. */
        WEBHOOK
    }

    private static final Pattern SECRET_TOKEN = Pattern.compile("[A-Za-z0-9_-]{1,256}");

    private String token;
    private String baseUrl = DEFAULT_BASE_URL;
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(5);
    private String defaultChatId;
    private String defaultParseMode;
    private long maxUploadBytes = 50L * 1024 * 1024;

    private InboundMode inboundMode = InboundMode.NONE;
    private Duration pollTimeout = Duration.ofSeconds(30);
    private int pollLimit = 100;
    private Duration retryBackoff = Duration.ofSeconds(1);
    private Duration maxRetryBackoff = Duration.ofSeconds(30);
    private int maxHandlingAttempts = 3;
    private int seenUpdates = 1000;
    private String webhookSecretToken;
    private String webhookUrl;

    public String getToken() {
        return token;
    }

    /** The bot token from BotFather. Required; never logged, and never part of an error message. */
    public void setToken(String token) {
        this.token = token;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /** The Bot API server, default {@value #DEFAULT_BASE_URL}; a local Bot API server or a test stub. */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    /**
     * Accept an {@code http} base URL on a host other than loopback (a self-hosted Bot API server in a trusted network).
     * Default {@code false}: every request carries the token in its path, which plain http sends in clear text.
     */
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

    /** The time the whole answer of a call may take (default 30 s). A long poll adds {@code poll-timeout}. */
    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    /** How often a call is repeated after flood control (HTTP 429), default 2; 0 turns the retry off. */
    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    /** The wait before a retry when Telegram names none, default 1 s. */
    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    /** The longest wait the connector accepts for one retry, default 30 s; a longer request fails the call. */
    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    /**
     * The longest one call may take across all its attempts, including the waits between them: no retry starts
     * when it could not finish inside it (the wait plus one attempt must still fit; an attempt is
     * {@code request-timeout}, a long poll adds {@code poll-timeout}). At least {@code request-timeout}, and with
     * {@code inbound-mode} polling at least {@code request-timeout + poll-timeout}, so that one long poll fits; at
     * most 1 hour. Default 5 minutes, above the worst case of the default settings (240 seconds for a long poll).
     */
    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public String getDefaultChatId() {
        return defaultChatId;
    }

    /** The chat used when a call names none: a numeric id or {@code @channelusername}. Optional. */
    public void setDefaultChatId(String defaultChatId) {
        this.defaultChatId = defaultChatId;
    }

    public String getDefaultParseMode() {
        return defaultParseMode;
    }

    /** The parse mode used when a call names none: {@code HTML}, {@code MarkdownV2} or {@code Markdown}. Optional. */
    public void setDefaultParseMode(String defaultParseMode) {
        this.defaultParseMode = defaultParseMode;
    }

    public long getMaxUploadBytes() {
        return maxUploadBytes;
    }

    /** The largest file the connector uploads from memory, default 50 MiB (the Bot API's limit for documents). */
    public void setMaxUploadBytes(long maxUploadBytes) {
        this.maxUploadBytes = maxUploadBytes;
    }

    public InboundMode getInboundMode() {
        return inboundMode;
    }

    /** How updates arrive: {@code none} (default), {@code polling} or {@code webhook}. */
    public void setInboundMode(InboundMode inboundMode) {
        this.inboundMode = inboundMode;
    }

    public Duration getPollTimeout() {
        return pollTimeout;
    }

    /** The long-poll timeout sent to {@code getUpdates}, whole seconds, default 30 s. */
    public void setPollTimeout(Duration pollTimeout) {
        this.pollTimeout = pollTimeout;
    }

    public int getPollLimit() {
        return pollLimit;
    }

    /** How many updates one {@code getUpdates} call returns at most, 1 to 100, default 100. */
    public void setPollLimit(int pollLimit) {
        this.pollLimit = pollLimit;
    }

    public Duration getRetryBackoff() {
        return retryBackoff;
    }

    /** The first wait after a failed poll or a failed update, doubled up to {@code max-retry-backoff}. Default 1 s. */
    public void setRetryBackoff(Duration retryBackoff) {
        this.retryBackoff = retryBackoff;
    }

    public Duration getMaxRetryBackoff() {
        return maxRetryBackoff;
    }

    public void setMaxRetryBackoff(Duration maxRetryBackoff) {
        this.maxRetryBackoff = maxRetryBackoff;
    }

    public int getMaxHandlingAttempts() {
        return maxHandlingAttempts;
    }

    /**
     * How often an update whose handling fails for a reason other than a temporary engine problem is tried before it
     * is dropped with an ERROR log, default 3. A temporary problem (database unavailable, optimistic locking) is
     * retried until it passes.
     */
    public void setMaxHandlingAttempts(int maxHandlingAttempts) {
        this.maxHandlingAttempts = maxHandlingAttempts;
    }

    public int getSeenUpdates() {
        return seenUpdates;
    }

    /** How many handled {@code update_id}s are remembered to drop a redelivered update, default 1000. */
    public void setSeenUpdates(int seenUpdates) {
        this.seenUpdates = seenUpdates;
    }

    public String getWebhookSecretToken() {
        return webhookSecretToken;
    }

    /**
     * The secret that Telegram sends in the header {@code X-Telegram-Bot-Api-Secret-Token} (1 to 256 characters of
     * {@code A-Z a-z 0-9 _ -}). Required in webhook mode; deliveries without it are refused.
     */
    public void setWebhookSecretToken(String webhookSecretToken) {
        this.webhookSecretToken = webhookSecretToken;
    }

    public String getWebhookUrl() {
        return webhookUrl;
    }

    /**
     * The public HTTPS URL of the webhook endpoint. When set in webhook mode the connector registers it with {@code
     * setWebhook} at startup; when absent you register it yourself.
     */
    public void setWebhookUrl(String webhookUrl) {
        this.webhookUrl = webhookUrl;
    }

    /** The secrets of this bot, for removing them from text that is logged or thrown. */
    List<String> secrets() {
        List<String> secrets = new ArrayList<>();
        if (token != null && !token.isBlank()) {
            secrets.add(token);
        }
        if (webhookSecretToken != null && !webhookSecretToken.isBlank()) {
            secrets.add(webhookSecretToken);
        }
        return secrets;
    }

    /**
     * A copy of every setting. {@link TelegramBotRegistry} and {@link TelegramClient} validate and keep a copy, so a
     * later change of the caller's object (a setter call, a Spring property refresh) can never redirect the token to an
     * unchecked base URL or bypass {@link #validate(String)}. All fields are immutable values, so a field-wise copy is
     * a deep copy.
     */
    TelegramBotConfig copy() {
        TelegramBotConfig copy = new TelegramBotConfig();
        copy.token = token;
        copy.baseUrl = baseUrl;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.defaultChatId = defaultChatId;
        copy.defaultParseMode = defaultParseMode;
        copy.maxUploadBytes = maxUploadBytes;
        copy.inboundMode = inboundMode;
        copy.pollTimeout = pollTimeout;
        copy.pollLimit = pollLimit;
        copy.retryBackoff = retryBackoff;
        copy.maxRetryBackoff = maxRetryBackoff;
        copy.maxHandlingAttempts = maxHandlingAttempts;
        copy.seenUpdates = seenUpdates;
        copy.webhookSecretToken = webhookSecretToken;
        copy.webhookUrl = webhookUrl;
        return copy;
    }

    /**
     * Checks the configuration.
     *
     * @param name the bot's name, for the messages
     * @throws TelegramException for a missing token, an invalid URL or a value out of range
     */
    public void validate(String name) {
        String where = "Telegram bot '" + name + "': ";
        if (token == null || token.isBlank()) {
            throw new TelegramException(where + "token is required");
        }
        if (!token.matches("[A-Za-z0-9:_-]+")) {
            throw new TelegramException(where + "token has an invalid form (expected <id>:<secret> from BotFather)");
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new TelegramException(where + "base-url must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            throw new TelegramException(where + "base-url is not a valid URL", e);
        }
        if (uri.getHost() == null || (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme()))) {
            throw new TelegramException(where + "base-url must be an http(s) URL with a host");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new TelegramException(where + "base-url must not contain credentials, a query or a fragment");
        }
        if ("http".equals(uri.getScheme()) && !allowInsecureHttp && !isLoopback(uri.getHost())) {
            throw new TelegramException(where + "base-url must be an https URL (http only for a loopback host, or with"
                    + " allow-insecure-http), because every request carries the bot token");
        }
        if ("http".equals(uri.getScheme()) && allowInsecureHttp && !isLoopback(uri.getHost())) {
            LOG.warn(
                    "{}base-url uses plain http to a non-loopback host ({}): allow-insecure-http is set, so the bot"
                            + " token travels in clear text",
                    where,
                    uri.getHost());
        }
        positive(where, "connect-timeout", connectTimeout);
        positive(where, "request-timeout", requestTimeout);
        positive(where, "retry-delay", retryDelay);
        positive(where, "max-retry-wait", maxRetryWait);
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new TelegramException(
                    where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        }
        if (inboundMode == InboundMode.POLLING
                && pollTimeout != null
                && maxCallDuration.compareTo(requestTimeout.plus(pollTimeout)) < 0) {
            throw new TelegramException(where + "max-call-duration must be at least request-timeout + poll-timeout ("
                    + requestTimeout.plus(pollTimeout) + ") when inbound-mode is polling, so that one long poll fits;"
                    + " was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new TelegramException(where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
        positive(where, "retry-backoff", retryBackoff);
        positive(where, "max-retry-backoff", maxRetryBackoff);
        if (maxRetries < 0) {
            throw new TelegramException(where + "max-retries must not be negative");
        }
        if (maxUploadBytes < 1) {
            throw new TelegramException(where + "max-upload-bytes must be positive");
        }
        if (defaultParseMode != null && !defaultParseMode.isBlank()) {
            TelegramParams.parseMode(defaultParseMode);
        }
        if (inboundMode == null) {
            throw new TelegramException(where + "inbound-mode must be none, polling or webhook");
        }
        if (pollTimeout == null
                || pollTimeout.isNegative()
                || pollTimeout.toMillis() % 1000 != 0
                || pollTimeout.toSeconds() > 3600) {
            throw new TelegramException(where + "poll-timeout must be whole seconds, 0 to 3600");
        }
        if (pollLimit < 1 || pollLimit > 100) {
            throw new TelegramException(where + "poll-limit must be 1 to 100");
        }
        if (maxHandlingAttempts < 1) {
            throw new TelegramException(where + "max-handling-attempts must be at least 1");
        }
        if (seenUpdates < 1) {
            throw new TelegramException(where + "seen-updates must be at least 1");
        }
        if (inboundMode == InboundMode.WEBHOOK
                && (webhookSecretToken == null
                        || !SECRET_TOKEN.matcher(webhookSecretToken).matches())) {
            throw new TelegramException(where
                    + "webhook-secret-token is required in webhook mode (1 to 256 characters of A-Z a-z 0-9 _ -)");
        }
        if (inboundMode != InboundMode.WEBHOOK && (webhookUrl != null && !webhookUrl.isBlank())) {
            throw new TelegramException(where + "webhook-url only applies to inbound-mode webhook");
        }
    }

    private static boolean isLoopback(String host) {
        String h = host.toLowerCase(java.util.Locale.ROOT);
        return h.equals("localhost") || h.equals("127.0.0.1") || h.equals("[::1]") || h.equals("::1");
    }

    private static void positive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new TelegramException(where + property + " must be a positive duration");
        }
    }
}
