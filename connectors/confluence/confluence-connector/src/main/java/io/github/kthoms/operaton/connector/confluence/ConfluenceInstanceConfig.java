/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import io.github.kthoms.operaton.connector.confluence.internal.Uris;
import java.net.URI;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named Confluence instance: which flavour, where it lives and with which
 * credentials. A plain mutable bean so it binds from Spring Boot properties, XML or code;
 * {@link ConfluenceInstanceRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>The API token and the personal access token are secrets: they are only read from
 * configuration, never from a process variable, and they do not appear in {@link #toString()},
 * logs or exception messages.
 */
public class ConfluenceInstanceConfig {

    private static final Logger LOG = LoggerFactory.getLogger(ConfluenceInstanceConfig.class);

    /** Default for {@link #getMaxRetries()}. */
    public static final int DEFAULT_MAX_RETRIES = 3;

    /** The longest any configured duration may be: below the engine's default job lock time (5 minutes). */
    static final Duration MAX_DURATION = Duration.ofMinutes(4);

    private String deployment;
    private String baseUrl;
    private String email;
    private String apiToken;
    private String personalAccessToken;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(3);
    private boolean maxCallDurationSet;
    private Duration operationTimeoutAlias;
    private int maxRetries = DEFAULT_MAX_RETRIES;
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration retryDelay = Duration.ofSeconds(1);

    /** {@code cloud} (REST API v2 and v1 below {@code /wiki}) or {@code data-center} (REST API below {@code /rest/api}, also Confluence Server). */
    public String getDeployment() {
        return deployment;
    }

    public void setDeployment(String deployment) {
        this.deployment = blankToNull(deployment);
    }

    /**
     * The base URL of the site, for example {@code https://acme.atlassian.net} (without {@code /wiki}) or, for a Data Center
     * with a context path, {@code https://confluence.acme.example/confluence}. It must be https, or http to a
     * loopback host (local stubs and tests).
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

    /** The account email of {@code cloud}; with {@link #getApiToken()} it forms the basic authentication. */
    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = blankToNull(email);
    }

    /** The Atlassian API token of {@code cloud}; a secret. */
    public String getApiToken() {
        return apiToken;
    }

    public void setApiToken(String apiToken) {
        this.apiToken = blankToNull(apiToken);
    }

    /** The personal access token of {@code data-center}, sent as bearer token; a secret. */
    public String getPersonalAccessToken() {
        return personalAccessToken;
    }

    public void setPersonalAccessToken(String personalAccessToken) {
        this.personalAccessToken = blankToNull(personalAccessToken);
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
     * The longest one connector operation may take across everything it does (a transition makes two calls, a
     * search one per page, each with its retries and waits); the operation fails when it expires, and no retry
     * starts when it could not finish inside it. At least {@code request-timeout}; default 3 minutes, at most 4:
     * below the engine's default job lock time (5 minutes), so a job does not run twice.
     */
    public Duration getMaxCallDuration() {
        return operationTimeoutAlias != null && !maxCallDurationSet ? operationTimeoutAlias : maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
        this.maxCallDurationSet = true;
    }

    /** @deprecated the former name of {@code max-call-duration}; use {@link #getMaxCallDuration()} */
    @Deprecated
    public Duration getOperationTimeout() {
        return getMaxCallDuration();
    }

    /**
     * @deprecated the former name of {@code max-call-duration}; still honoured (a warning names the instance at
     *     startup), but setting both names fails the startup.
     */
    @Deprecated
    public void setOperationTimeout(Duration operationTimeout) {
        this.operationTimeoutAlias = operationTimeout;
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

    /** The deployment, parsed from {@link #getDeployment()}. */
    ConfluenceDeployment deploymentType() {
        if (deployment == null) {
            throw new ConfluenceException("deployment is required; valid deployments: cloud, data-center");
        }
        return ConfluenceDeployment.byId(deployment);
    }

    /** A copy, so that later changes of this bean do not reach a validated registry. */
    ConfluenceInstanceConfig copy() {
        ConfluenceInstanceConfig copy = new ConfluenceInstanceConfig();
        copy.deployment = deployment;
        copy.baseUrl = baseUrl;
        copy.email = email;
        copy.apiToken = apiToken;
        copy.personalAccessToken = personalAccessToken;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxCallDurationSet = maxCallDurationSet;
        copy.operationTimeoutAlias = operationTimeoutAlias;
        copy.maxRetries = maxRetries;
        copy.maxRetryWait = maxRetryWait;
        copy.retryDelay = retryDelay;
        return copy;
    }

    /** Checks the configuration; throws {@link ConfluenceException} naming the instance and the problem. */
    void validate(String name) {
        String where = "Confluence instance '" + name + "': ";
        ConfluenceDeployment type;
        try {
            type = deploymentType();
        } catch (ConfluenceException e) {
            throw new ConfluenceException(where + e.getMessage(), e);
        }
        if (baseUrl == null) {
            throw new ConfluenceException(where + "base-url is required");
        }
        checkUrl(where);
        if (type == ConfluenceDeployment.CLOUD) {
            require(where, "email", email, type);
            require(where, "api-token", apiToken, type);
            forbid(where, "personal-access-token", personalAccessToken, type);
        } else {
            require(where, "personal-access-token", personalAccessToken, type);
            forbid(where, "email", email, type);
            forbid(where, "api-token", apiToken, type);
        }
        checkCredential(where, "email", email);
        checkCredential(where, "api-token", apiToken);
        checkCredential(where, "personal-access-token", personalAccessToken);
        if (email != null && email.indexOf(':') >= 0) {
            throw new ConfluenceException(
                    where + "email must not contain ':' (basic authentication splits user and token at the first ':')");
        }
        checkBounded(where, "connect-timeout", connectTimeout, true);
        checkBounded(where, "request-timeout", requestTimeout, true);
        if (operationTimeoutAlias != null) {
            if (maxCallDurationSet) {
                throw new ConfluenceException(
                        where + "both operation-timeout (the former name) and max-call-duration are"
                                + " set; remove operation-timeout");
            }
            LOG.warn(
                    "Confluence instance '{}': operation-timeout is deprecated, it was renamed max-call-duration;"
                            + " its value is used as max-call-duration",
                    name);
        }
        Duration effective = getMaxCallDuration();
        checkBounded(where, "max-call-duration", effective, true);
        if (effective.compareTo(requestTimeout) < 0) {
            throw new ConfluenceException(where + "max-call-duration must be at least request-timeout, was " + effective
                    + " (request-timeout " + requestTimeout + ")");
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new ConfluenceException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkBounded(where, "max-retry-wait", maxRetryWait, false);
        checkBounded(where, "retry-delay", retryDelay, false);
    }

    private void checkUrl(String where) {
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            throw new ConfluenceException(where + "base-url is not a valid URL");
        }
        if (uri.getHost() == null || uri.getQuery() != null || uri.getFragment() != null || uri.getUserInfo() != null) {
            throw new ConfluenceException(
                    where + "base-url must be an absolute http(s) URL without user info, query or fragment");
        }
        if (!Uris.isSecure(uri)) {
            throw new ConfluenceException(
                    where
                            + "base-url must use https (http is accepted for localhost only): credentials are sent with every call");
        }
    }

    /** A credential is sent in a header: a control character or line break in it is refused at start; the value is never echoed. */
    private static void checkCredential(String where, String property, String value) {
        if (value != null
                && value.chars().anyMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c) && c != ' ')) {
            throw new ConfluenceException(where + property + " contains a control character or line break");
        }
    }

    private static void require(String where, String property, String value, ConfluenceDeployment type) {
        if (value == null) {
            throw new ConfluenceException(where + property + " is required for deployment " + type.id());
        }
    }

    private static void forbid(String where, String property, String value, ConfluenceDeployment type) {
        if (value != null) {
            throw new ConfluenceException(where + property + " is not used by deployment " + type.id());
        }
    }

    /** The value is set, not negative (not zero when {@code positive}) and at most {@link #MAX_DURATION}: explicit, before any arithmetic. */
    private static void checkBounded(String where, String property, Duration value, boolean positive) {
        if (value == null || value.isNegative() || (positive && value.isZero())) {
            throw new ConfluenceException(where + property + " must be " + (positive ? "a positive" : "a non-negative")
                    + " duration, was " + value);
        }
        if (value.compareTo(MAX_DURATION) > 0) {
            throw new ConfluenceException(where + property + " must not exceed " + MAX_DURATION
                    + " (the engine's default job lock time is 5 minutes), was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "ConfluenceInstanceConfig[deployment=" + deployment + ", baseUrl=" + baseUrl + ", email="
                + (email != null ? "***" : "none") + ", apiToken=" + (apiToken != null ? "***" : "none")
                + ", personalAccessToken=" + (personalAccessToken != null ? "***" : "none") + "]";
    }
}
