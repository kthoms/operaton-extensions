/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import io.github.kthoms.operaton.connector.zendesk.internal.Uris;
import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Configuration of one named Zendesk instance: where it lives and with which credentials. A plain mutable bean so it binds from Spring Boot properties, XML or code;
 * {@link ZendeskInstanceRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>The API token and the OAuth access token are secrets: they are only read from
 * configuration, never from a process variable, and they do not appear in {@link #toString()},
 * logs or exception messages.
 */
public class ZendeskInstanceConfig {

    /** Default for {@link #getMaxRetries()}. */
    public static final int DEFAULT_MAX_RETRIES = 3;

    /** The longest any configured duration may be: below the engine's default job lock time (5 minutes). */
    static final Duration MAX_DURATION = Duration.ofMinutes(4);

    private static final Duration MAX_CALL_DURATION_LIMIT = Duration.ofHours(1);
    private static final Pattern SUBDOMAIN = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?");

    private String subdomain;
    private String baseUrl;
    private String email;
    private String apiToken;
    private String oauthAccessToken;
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private int maxRetries = DEFAULT_MAX_RETRIES;
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration retryDelay = Duration.ofSeconds(1);

    /**
     * The Zendesk subdomain: {@code acme} for {@code https://acme.zendesk.com}. Exactly one of
     * {@code subdomain} and {@link #getBaseUrl() baseUrl} is required.
     */
    public String getSubdomain() {
        return subdomain;
    }

    public void setSubdomain(String subdomain) {
        this.subdomain = blankToNull(subdomain);
    }

    /**
     * The base URL of the account, for a host that is not {@code <subdomain>.zendesk.com} (a host-mapped
     * account, a proxy, a local stub), for example {@code https://support.acme.example}. It must be https;
     * http only to a loopback host, or to any host when {@link #isAllowInsecureHttp()} is set.
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        String value = blankToNull(baseUrl);
        while (value != null && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        this.baseUrl = value;
    }

    /** The email of the agent whose API token is used; with {@link #getApiToken()} it forms the basic authentication. */
    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = blankToNull(email);
    }

    /** The Zendesk API token; a secret. Needs {@link #getEmail()}; not allowed together with an OAuth access token. */
    public String getApiToken() {
        return apiToken;
    }

    public void setApiToken(String apiToken) {
        this.apiToken = blankToNull(apiToken);
    }

    /** An OAuth access token, sent as bearer token; a secret. Alternative to email and API token. */
    public String getOauthAccessToken() {
        return oauthAccessToken;
    }

    public void setOauthAccessToken(String oauthAccessToken) {
        this.oauthAccessToken = blankToNull(oauthAccessToken);
    }

    /**
     * Whether plain http is accepted for a host that is not a loopback address. Off by default: the
     * credentials travel with every call, so a start with an http URL fails unless this is switched on, and
     * switching it on logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Time allowed to connect; default 10 s. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed per request from sending it to the last byte of the answer; default 30 s. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * One deadline for everything an operation does (a search makes one call per page, each with its
     * retries and waits); the operation fails when it expires. Default 2 minutes, at least {@code
     * request-timeout}, at most 1 hour. Keep it below the job lock time of the engine (5 minutes by default),
     * or a job may run twice.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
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

    /** The base URL calls go to: {@code baseUrl}, else {@code https://<subdomain>.zendesk.com}. Valid configuration only. */
    String baseUrl() {
        return baseUrl != null ? baseUrl : "https://" + subdomain + ".zendesk.com";
    }

    /** Whether the validated base URL is plain http to a host that is not a loopback address. */
    boolean usesInsecureHttp() {
        return "http".equalsIgnoreCase(URI.create(baseUrl()).getScheme()) && !Uris.isSecure(URI.create(baseUrl()));
    }

    /** A copy, so that later changes of this bean do not reach a validated registry. */
    ZendeskInstanceConfig copy() {
        ZendeskInstanceConfig copy = new ZendeskInstanceConfig();
        copy.subdomain = subdomain;
        copy.baseUrl = baseUrl;
        copy.email = email;
        copy.apiToken = apiToken;
        copy.oauthAccessToken = oauthAccessToken;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxRetries = maxRetries;
        copy.maxRetryWait = maxRetryWait;
        copy.retryDelay = retryDelay;
        return copy;
    }

    /** Checks the configuration; throws {@link ZendeskException} naming the instance and the problem. */
    void validate(String name) {
        String where = "Zendesk instance '" + name + "': ";
        if ((subdomain == null) == (baseUrl == null)) {
            throw new ZendeskException(where + "exactly one of subdomain and base-url is required");
        }
        if (subdomain != null && !SUBDOMAIN.matcher(subdomain).matches()) {
            throw new ZendeskException(where
                    + "subdomain must be the part of the Zendesk host before .zendesk.com (letters, digits and"
                    + " hyphens, 1 to 63 characters)");
        }
        checkUrl(where);
        boolean tokenAuth = email != null || apiToken != null;
        if (oauthAccessToken != null) {
            if (tokenAuth) {
                throw new ZendeskException(
                        where + "oauth-access-token cannot be combined with email or api-token; configure one method");
            }
        } else if (email == null || apiToken == null) {
            throw new ZendeskException(where + "credentials are required: email and api-token, or oauth-access-token");
        }
        checkBounded(where, "connect-timeout", connectTimeout, true);
        checkBounded(where, "request-timeout", requestTimeout, true);
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new ZendeskException(where + "max-call-duration must be at least request-timeout (" + requestTimeout
                    + "), was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(MAX_CALL_DURATION_LIMIT) > 0) {
            throw new ZendeskException(where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new ZendeskException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkBounded(where, "max-retry-wait", maxRetryWait, false);
        checkBounded(where, "retry-delay", retryDelay, false);
    }

    private void checkUrl(String where) {
        URI uri;
        try {
            uri = URI.create(baseUrl());
        } catch (IllegalArgumentException e) {
            throw new ZendeskException(where + "base-url is not a valid URL");
        }
        if (uri.getHost() == null || uri.getQuery() != null || uri.getFragment() != null || uri.getUserInfo() != null) {
            throw new ZendeskException(
                    where + "base-url must be an absolute http(s) URL without user info, query or fragment");
        }
        if (!Uris.isSecure(uri)) {
            if (!"http".equalsIgnoreCase(uri.getScheme()) || !allowInsecureHttp) {
                throw new ZendeskException(where
                        + "base-url must use https (http is accepted for loopback hosts, or for any host with"
                        + " allow-insecure-http=true): credentials are sent with every call");
            }
        }
    }

    /** The value is set, not negative (not zero when {@code positive}) and at most {@link #MAX_DURATION}: explicit, before any arithmetic. */
    private static void checkBounded(String where, String property, Duration value, boolean positive) {
        if (value == null || value.isNegative() || (positive && value.isZero())) {
            throw new ZendeskException(where + property + " must be " + (positive ? "a positive" : "a non-negative")
                    + " duration, was " + value);
        }
        if (value.compareTo(MAX_DURATION) > 0) {
            throw new ZendeskException(where + property + " must not exceed " + MAX_DURATION
                    + " (the engine's default job lock time is 5 minutes), was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "ZendeskInstanceConfig[subdomain=" + subdomain + ", baseUrl=" + baseUrl + ", email="
                + (email != null ? "***" : "none") + ", apiToken=" + (apiToken != null ? "***" : "none")
                + ", oauthAccessToken=" + (oauthAccessToken != null ? "***" : "none") + "]";
    }
}
