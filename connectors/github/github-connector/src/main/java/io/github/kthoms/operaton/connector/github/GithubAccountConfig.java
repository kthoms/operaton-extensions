/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import io.github.kthoms.operaton.connector.github.internal.Uris;
import java.net.URI;
import java.time.Duration;

/**
 * The configuration of one GitHub account: where the API is, how calls authenticate and the
 * timeouts and retry limits. Authenticate with exactly one of
 *
 * <ul>
 *   <li>a {@code token}: a personal access token, a fine-grained token or an installation token
 *       you obtained yourself, or
 *   <li>a GitHub App: {@code appId}, {@code installationId} and the app's private key ({@code
 *       privateKey} as PEM text or {@code privateKeyFile}); the connector signs a JWT (RS256) and
 *       exchanges it for an installation token, renewed shortly before it expires.
 * </ul>
 *
 * <p>For GitHub Enterprise Server set {@code baseUrl} to {@code https://<host>/api/v3}. Plain http
 * is accepted for loopback hosts only. Mutable only until the account is registered; {@link
 * #validate(String)} runs when the registry is built.
 */
public class GithubAccountConfig {

    /** The API of github.com. */
    public static final String DEFAULT_BASE_URL = "https://api.github.com";

    /** The REST API version sent in {@code X-GitHub-Api-Version}. */
    public static final String DEFAULT_API_VERSION = "2022-11-28";

    private String baseUrl = DEFAULT_BASE_URL;
    private String apiVersion = DEFAULT_API_VERSION;
    private String token;
    private String appId;
    private String installationId;
    private String privateKey;
    private String privateKeyFile;
    private String defaultOwner;
    private String defaultRepo;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 3;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(15);

    public String getBaseUrl() {
        return baseUrl;
    }

    /** The API root, default {@value #DEFAULT_BASE_URL}; {@code https://<host>/api/v3} for GitHub Enterprise Server. */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiVersion() {
        return apiVersion;
    }

    /** The value of {@code X-GitHub-Api-Version}, default {@value #DEFAULT_API_VERSION}. */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    public String getToken() {
        return token;
    }

    /** A token to send as bearer credential; mutually exclusive with the GitHub App settings. */
    public void setToken(String token) {
        this.token = token;
    }

    public String getAppId() {
        return appId;
    }

    /** The GitHub App's id or client id, used as the {@code iss} claim of the JWT. */
    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getInstallationId() {
        return installationId;
    }

    /** The installation whose token is requested. */
    public void setInstallationId(String installationId) {
        this.installationId = installationId;
    }

    public String getPrivateKey() {
        return privateKey;
    }

    /** The app's private key as PEM text (PKCS#8 {@code BEGIN PRIVATE KEY} or PKCS#1 {@code BEGIN RSA PRIVATE KEY}). */
    public void setPrivateKey(String privateKey) {
        this.privateKey = privateKey;
    }

    public String getPrivateKeyFile() {
        return privateKeyFile;
    }

    /** Path of a PEM file with the app's private key; alternative to {@code privateKey}. */
    public void setPrivateKeyFile(String privateKeyFile) {
        this.privateKeyFile = privateKeyFile;
    }

    public String getDefaultOwner() {
        return defaultOwner;
    }

    /** The repository owner used when a call names none. */
    public void setDefaultOwner(String defaultOwner) {
        this.defaultOwner = defaultOwner;
    }

    public String getDefaultRepo() {
        return defaultRepo;
    }

    /** The repository used when a call names none. */
    public void setDefaultRepo(String defaultRepo) {
        this.defaultRepo = defaultRepo;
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

    public int getMaxRetries() {
        return maxRetries;
    }

    /** How often a rate-limited or transient failure is retried within one call; 0 turns retries off. */
    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    /** The first wait before a retry when GitHub names none; doubled for every further retry. */
    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    /** The longest wait a call sits out; a rate limit that resets later fails the call with its reset time. */
    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    /**
     * The longest one connector call may take in all: the installation token request of a GitHub App account, the
     * API request and its repeat after a rejected token, with the waits between all attempts. No retry or request
     * starts when it could not finish inside it. At least {@code request-timeout}, at most 1 hour; default 15
     * minutes, which is more than the worst case of a call with the default retry settings (a GitHub App account
     * can need up to four exchanges of 3.5 minutes), so the default never shortens a call.
     */
    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /** Whether the account authenticates as a GitHub App. */
    boolean usesApp() {
        return appId != null && !appId.isBlank();
    }

    /** The longest one HTTP exchange can block: every attempt's timeout plus every retry wait. */
    Duration worstCaseExchange() {
        return requestTimeout.multipliedBy(maxRetries + 1L).plus(maxRetryWait.multipliedBy(maxRetries));
    }

    /**
     * The longest a connector call can block, at most {@code max-call-duration}. A token account makes one
     * exchange. A GitHub App account can need the installation token (one exchange), the call (one), and, when
     * GitHub rejects the token with 401, a new installation token and the repeated call (two more).
     */
    Duration worstCaseCall() {
        Duration formula = worstCaseExchange().multipliedBy(usesApp() ? 4 : 1);
        return formula.compareTo(maxCallDuration) < 0 ? formula : maxCallDuration;
    }

    /** An independent copy: the registry works on a snapshot, so later setter calls (or a rebind) change nothing. */
    GithubAccountConfig copy() {
        GithubAccountConfig copy = new GithubAccountConfig();
        copy.baseUrl = baseUrl;
        copy.apiVersion = apiVersion;
        copy.token = token;
        copy.appId = appId;
        copy.installationId = installationId;
        copy.privateKey = privateKey;
        copy.privateKeyFile = privateKeyFile;
        copy.defaultOwner = defaultOwner;
        copy.defaultRepo = defaultRepo;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        return copy;
    }

    /**
     * Checks the configuration; the messages never contain a secret.
     *
     * @param name the account name, for the messages
     * @throws GithubException for the first problem found
     */
    void validate(String name) {
        String where = "GitHub account '" + name + "'";
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new GithubException(where + ": base-url must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new GithubException(where + ": base-url is not a valid URL", e);
        }
        if (uri.getHost() == null || !Uris.isSecure(uri)) {
            throw new GithubException(where + ": base-url must be an https URL (http only for localhost), "
                    + "because every call carries the access token");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new GithubException(where + ": base-url must not contain credentials, a query or a fragment");
        }
        if (apiVersion == null || apiVersion.isBlank()) {
            throw new GithubException(where + ": api-version must not be blank");
        }
        boolean hasToken = token != null && !token.isBlank();
        boolean hasAppPart = usesApp()
                || (installationId != null && !installationId.isBlank())
                || (privateKey != null && !privateKey.isBlank())
                || (privateKeyFile != null && !privateKeyFile.isBlank());
        if (hasToken && hasAppPart) {
            throw new GithubException(where + ": configure either a token or a GitHub App "
                    + "(app-id, installation-id, private-key), not both");
        }
        if (!hasToken && !hasAppPart) {
            throw new GithubException(
                    where + ": no credential configured; set token, or app-id, " + "installation-id and private-key");
        }
        if (hasAppPart) {
            if (!usesApp()) {
                throw new GithubException(where + ": app-id is required for a GitHub App");
            }
            if (installationId == null || installationId.isBlank()) {
                throw new GithubException(where + ": installation-id is required for a GitHub App");
            }
            boolean hasKey = privateKey != null && !privateKey.isBlank();
            boolean hasKeyFile = privateKeyFile != null && !privateKeyFile.isBlank();
            if (hasKey == hasKeyFile) {
                throw new GithubException(where + ": set exactly one of private-key and private-key-file");
            }
            if (!installationId.trim().matches("[0-9]{1,20}")) {
                throw new GithubException(where + ": installation-id must be the numeric installation id");
            }
        }
        requirePositive(where, "connect-timeout", connectTimeout, Duration.ofMinutes(10));
        requirePositive(where, "request-timeout", requestTimeout, Duration.ofMinutes(10));
        requirePositive(where, "retry-delay", retryDelay, Duration.ofHours(1));
        if (maxRetryWait == null || maxRetryWait.isNegative()) {
            throw new GithubException(where + ": max-retry-wait must not be negative");
        }
        if (maxRetryWait.compareTo(Duration.ofHours(1)) > 0) {
            throw new GithubException(where + ": max-retry-wait must not exceed PT1H");
        }
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new GithubException(where + ": max-call-duration must be at least request-timeout");
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new GithubException(where + ": max-call-duration must not exceed PT1H");
        }
        if (maxRetries < 0 || maxRetries > 20) {
            throw new GithubException(where + ": max-retries must be between 0 and 20");
        }
    }

    private static void requirePositive(String where, String property, Duration value, Duration max) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new GithubException(where + ": " + property + " must be a positive duration");
        }
        if (value.compareTo(max) > 0) {
            throw new GithubException(where + ": " + property + " must not exceed " + max);
        }
    }
}
