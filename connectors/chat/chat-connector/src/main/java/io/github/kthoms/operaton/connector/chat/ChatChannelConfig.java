/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named chat channel: which provider, where it lives and with which
 * credentials. A plain mutable bean so it binds from Spring Boot properties, XML or code;
 * {@link ChatChannelRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Webhook URLs and tokens are secrets: they are only ever read from configuration, never from a
 * process variable, and they do not appear in {@link #toString()}, logs or exception messages.
 */
public class ChatChannelConfig {

    /** Default for {@link #getMaxRetries()}. */
    public static final int DEFAULT_MAX_RETRIES = 3;

    private static final Logger LOG = LoggerFactory.getLogger(ChatChannelConfig.class);

    private String provider;
    private boolean allowInsecureHttp;
    private String webhookUrl;
    private String token;
    private String baseUrl;
    private String defaultChannel;
    private String team;
    private String username;
    private String iconEmoji;
    private String iconUrl;
    private Map<String, String> headers = new LinkedHashMap<>();
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = DEFAULT_MAX_RETRIES;
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxCallDuration = Duration.ofMinutes(4);

    /** The provider id: {@code slack-webhook}, {@code slack-api}, {@code teams-webhook}, {@code mattermost-webhook}, {@code mattermost-api} or {@code generic-webhook}. */
    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = blankToNull(provider);
    }

    /** The complete webhook URL of the webhook providers; a secret. */
    public String getWebhookUrl() {
        return webhookUrl;
    }

    public void setWebhookUrl(String webhookUrl) {
        this.webhookUrl = blankToNull(webhookUrl);
    }

    /** The bearer token of the API providers (Slack bot token, Mattermost access token); a secret. */
    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = blankToNull(token);
    }

    /** Base URL of the server: required for {@code mattermost-api}, optional for {@code slack-api} (default {@code https://slack.com}). */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        String value = blankToNull(baseUrl);
        this.baseUrl = value != null && value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    /** The channel used when a call names none. */
    public String getDefaultChannel() {
        return defaultChannel;
    }

    public void setDefaultChannel(String defaultChannel) {
        this.defaultChannel = blankToNull(defaultChannel);
    }

    /** Mattermost team name; lets {@code mattermost-api} calls name a channel by its URL name instead of its id. */
    public String getTeam() {
        return team;
    }

    public void setTeam(String team) {
        this.team = blankToNull(team);
    }

    /** Display name of the sender (Slack, Mattermost webhook), where the integration allows overriding it. */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** Emoji icon of the sender, for example {@code :bell:}. */
    public String getIconEmoji() {
        return iconEmoji;
    }

    public void setIconEmoji(String iconEmoji) {
        this.iconEmoji = blankToNull(iconEmoji);
    }

    /** Icon image URL of the sender. */
    public String getIconUrl() {
        return iconUrl;
    }

    public void setIconUrl(String iconUrl) {
        this.iconUrl = blankToNull(iconUrl);
    }

    /** Extra request headers of {@code generic-webhook}, for example an API key; secrets. */
    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = headers == null ? new LinkedHashMap<>() : new LinkedHashMap<>(headers);
    }

    /** Time allowed to connect; default 10 s. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed per request, answer included; default 30 s. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** How often an HTTP 429 answer is retried before the call fails; default 3, {@code 0} disables retries. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The longest {@code Retry-After} that is waited for; a longer request fails the call at once. Default 30 s. */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /** The wait after an HTTP 429 that carries no {@code Retry-After}; default 1 s. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The longest one call may take across all its attempts, including the waits between them: no retry starts
     * when it could not finish inside it (the wait plus one {@code request-timeout} must still fit). At least
     * {@code request-timeout}, at most 1 hour; default 4 minutes, above the worst case of the default retry settings (210 seconds).
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /** The provider, parsed from {@link #getProvider()}. */
    ChatProvider providerType() {
        if (provider == null) {
            throw new ChatException("provider is required; valid providers: "
                    + Arrays.stream(ChatProvider.values()).map(ChatProvider::id).toList());
        }
        return ChatProvider.byId(provider);
    }

    /** Every secret value of this configuration, for redacting them from messages. */
    List<String> secrets() {
        List<String> secrets = new ArrayList<>();
        if (webhookUrl != null) {
            secrets.add(webhookUrl);
            String path = URI.create(webhookUrl).getRawPath();
            if (path != null && path.length() > 4) {
                secrets.add(path);
            }
        }
        if (token != null) {
            secrets.add(token);
        }
        headers.values().stream().filter(v -> v != null && !v.isBlank()).forEach(secrets::add);
        return secrets;
    }

    /** Checks the configuration; throws {@link ChatException} naming the channel and the problem. */
    void validate(String name) {
        String where = "Chat channel '" + name + "': ";
        ChatProvider type;
        try {
            type = providerType();
        } catch (ChatException e) {
            throw new ChatException(where + e.getMessage(), e);
        }
        if (type.isWebhook()) {
            require(where, "webhook-url", webhookUrl, type);
            checkUrl(where, "webhook-url", webhookUrl);
            checkTransport(where, "webhook-url", webhookUrl);
            forbid(where, "base-url", baseUrl, type);
            forbid(where, "team", team, type);
            if (type != ChatProvider.GENERIC_WEBHOOK) {
                forbid(where, "token", token, type);
            }
        } else {
            require(where, "token", token, type);
            forbid(where, "webhook-url", webhookUrl, type);
            if (type == ChatProvider.MATTERMOST_API) {
                require(where, "base-url", baseUrl, type);
            } else {
                forbid(where, "team", team, type);
            }
            if (baseUrl != null) {
                checkUrl(where, "base-url", baseUrl);
                checkTransport(where, "base-url", baseUrl);
            }
        }
        if (type != ChatProvider.GENERIC_WEBHOOK && !headers.isEmpty()) {
            throw new ChatException(where + "headers apply to generic-webhook only, not to " + type.id());
        }
        for (Map.Entry<String, String> header : headers.entrySet()) {
            if (header.getKey() == null || header.getKey().isBlank() || header.getValue() == null) {
                throw new ChatException(where + "headers must have non-blank names and values");
            }
        }
        if (type == ChatProvider.TEAMS_WEBHOOK) {
            forbid(where, "default-channel", defaultChannel, type);
        }
        boolean cosmetic = type == ChatProvider.SLACK_WEBHOOK
                || type == ChatProvider.SLACK_API
                || type == ChatProvider.MATTERMOST_WEBHOOK;
        if (!cosmetic) {
            forbid(where, "username", username, type);
            forbid(where, "icon-emoji", iconEmoji, type);
            forbid(where, "icon-url", iconUrl, type);
        }
        if (iconEmoji != null && iconUrl != null) {
            throw new ChatException(where + "icon-emoji and icon-url are mutually exclusive");
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new ChatException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkNotNegative(where, "max-retry-wait", maxRetryWait);
        checkNotNegative(where, "retry-delay", retryDelay);
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new ChatException(
                    where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new ChatException(where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
    }

    private static void require(String where, String property, String value, ChatProvider type) {
        if (value == null) {
            throw new ChatException(where + property + " is required for provider " + type.id());
        }
    }

    private static void forbid(String where, String property, String value, ChatProvider type) {
        if (value != null) {
            throw new ChatException(where + property + " is not used by provider " + type.id());
        }
    }

    private static void checkUrl(String where, String property, String value) {
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
                throw new IllegalArgumentException("an absolute http or https URL is required");
            }
        } catch (IllegalArgumentException e) {
            // the value may be a secret: do not echo it, and keep the parser's detail out of the cause
            throw new ChatException(where + property + " is not a valid absolute http or https URL");
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new ChatException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static void checkNotNegative(String where, String property, Duration value) {
        if (value == null || value.isNegative()) {
            throw new ChatException(where + property + " must not be negative, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Allows {@code http://} URLs that are not loopback addresses (SEC-3). Off by default: with it off, the
     * credentials never travel in clear text to another host, and only {@code http} and {@code https} are
     * accepted. Setting it logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    @Override
    public String toString() {
        return "ChatChannelConfig[provider=" + provider + ", baseUrl=" + baseUrl + ", defaultChannel="
                + defaultChannel + ", webhookUrl=" + (webhookUrl != null ? "***" : "none") + ", token="
                + (token != null ? "***" : "none") + "]";
    }

    /**
     * Only {@code http} and {@code https}; plain {@code http} only to a loopback host unless
     * {@code allow-insecure-http} is set, which logs a warning.
     */
    private void checkTransport(String where, String property, String value) {
        URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (IllegalArgumentException e) {
            // the value may carry a key or secret: do not echo it
            throw new ChatException(where + property + " is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new ChatException(where + property + " must use http or https");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new ChatException(where + property
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials would travel in clear text)");
        }
        LOG.warn(
                "{}{} uses plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials travel in clear text",
                where,
                property,
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    /**
     * A copy of every setting. The registry validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    ChatChannelConfig copy() {
        ChatChannelConfig copy = new ChatChannelConfig();
        copy.provider = provider;
        copy.webhookUrl = webhookUrl;
        copy.token = token;
        copy.baseUrl = baseUrl;
        copy.defaultChannel = defaultChannel;
        copy.team = team;
        copy.username = username;
        copy.iconEmoji = iconEmoji;
        copy.iconUrl = iconUrl;
        copy.headers = new LinkedHashMap<>(headers);
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.maxRetryWait = maxRetryWait;
        copy.retryDelay = retryDelay;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.maxCallDuration = maxCallDuration;
        return copy;
    }
}
