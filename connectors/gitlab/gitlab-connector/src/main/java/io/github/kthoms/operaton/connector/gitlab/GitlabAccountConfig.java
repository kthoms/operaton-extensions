/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import io.github.kthoms.operaton.connector.gitlab.internal.Uris;
import java.net.URI;
import java.time.Duration;

/**
 * The configuration of one GitLab account: where the instance is, the access token every call
 * carries, the default project and the timeouts and retry limits.
 *
 * <p>The {@code token} is a personal, project or group access token; it is sent in the {@code
 * PRIVATE-TOKEN} header and needs the {@code api} scope for the write operations. {@code baseUrl} is the
 * root of the instance ({@code https://gitlab.com}, or {@code https://gitlab.example.com} for a
 * self-managed instance, with its path prefix when it is served under one); the connector appends {@code
 * /api/v4}. Plain http is accepted for loopback hosts only. Mutable only until the account is registered;
 * {@link #validate(String)} runs when the registry is built.
 */
public class GitlabAccountConfig {

    /** The instance gitlab.com. */
    public static final String DEFAULT_BASE_URL = "https://gitlab.com";

    private String baseUrl = DEFAULT_BASE_URL;
    private String token;
    private String defaultProject;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 3;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration pollInterval = Duration.ofSeconds(5);
    private Duration maxPipelineWait = Duration.ofMinutes(2);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private boolean allowInsecureHttp;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";

    public String getBaseUrl() {
        return baseUrl;
    }

    /** The instance root, default {@value #DEFAULT_BASE_URL}; {@code /api/v4} is appended. */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getToken() {
        return token;
    }

    /** The access token to send in {@code PRIVATE-TOKEN}; required, never logged. */
    public void setToken(String token) {
        this.token = token;
    }

    public String getDefaultProject() {
        return defaultProject;
    }

    /** The project used when a call names none: its numeric id or its full path ({@code group/subgroup/project}). */
    public void setDefaultProject(String defaultProject) {
        this.defaultProject = defaultProject;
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

    /** The first wait before a retry when GitLab names none; doubled for every further retry. */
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

    public Duration getPollInterval() {
        return pollInterval;
    }

    /** The default time between two reads of a pipeline that {@code gitlab-pipeline-run} waits for; 1 second to 5 minutes. */
    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval;
    }

    public Duration getMaxPipelineWait() {
        return maxPipelineWait;
    }

    /**
     * The longest a single {@code gitlab-pipeline-run} call may wait for its pipeline to finish; a call's
     * {@code waitTimeout} above it is refused. {@code PT0S} forbids waiting. Default 2 minutes, at most 1 hour.
     * Keep it below the job executor's lock time (5 minutes by default) or poll with {@code gitlab-pipeline-get}.
     */
    public void setMaxPipelineWait(Duration maxPipelineWait) {
        this.maxPipelineWait = maxPipelineWait;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    /**
     * The longest one connector call may take across all its attempts, including the waits between them: no retry
     * starts when it could not finish inside it. At least {@code request-timeout}, at most 1 hour; default 2 minutes.
     */
    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    /**
     * Accepts a {@code base-url} with plain {@code http} for a host that is not loopback, for a self-managed GitLab on
     * an internal network. Every call then sends the access token unencrypted; a WARN is logged at startup. Default
     * {@code false}.
     */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Whether the account sends the token over plain http to a host that is not loopback. */
    boolean usesInsecureHttp() {
        URI uri = URI.create(baseUrl.trim());
        return allowInsecureHttp && "http".equalsIgnoreCase(uri.getScheme()) && !Uris.isSecure(uri);
    }

    public String getTrustStore() {
        return trustStore;
    }

    /**
     * Path of a trust store with the certificates (or the CA) of a self-managed GitLab; when set, exactly these are
     * trusted instead of the JVM's default trust store. Hostname verification stays on. Optional.
     */
    public void setTrustStore(String trustStore) {
        this.trustStore = trustStore;
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    /** The password of the trust store, never logged; empty or absent for a store without one. */
    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = trustStorePassword;
    }

    public String getTrustStoreType() {
        return trustStoreType;
    }

    /** The trust store's type, default {@code PKCS12}; {@code JKS} for a Java key store. */
    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = trustStoreType;
    }

    /** The longest one HTTP exchange can block: every attempt's timeout plus every retry wait. */
    Duration worstCaseExchange() {
        Duration formula = requestTimeout.multipliedBy(maxRetries + 1L).plus(maxRetryWait.multipliedBy(maxRetries));
        return formula.compareTo(maxCallDuration) < 0 ? formula : maxCallDuration;
    }

    /** The longest a call that waits for a pipeline can block: the wait plus the reads around it, each at most one attempt. */
    Duration worstCaseWaitingCall() {
        return maxPipelineWait.plus(requestTimeout.multipliedBy(3));
    }

    /** An independent copy: the registry works on a snapshot, so later setter calls (or a rebind) change nothing. */
    GitlabAccountConfig copy() {
        GitlabAccountConfig copy = new GitlabAccountConfig();
        copy.baseUrl = baseUrl;
        copy.token = token;
        copy.defaultProject = defaultProject;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.pollInterval = pollInterval;
        copy.maxPipelineWait = maxPipelineWait;
        copy.maxCallDuration = maxCallDuration;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.trustStore = trustStore;
        copy.trustStorePassword = trustStorePassword;
        copy.trustStoreType = trustStoreType;
        return copy;
    }

    @Override
    public String toString() {
        return "GitlabAccountConfig[baseUrl=" + baseUrl + ", token=" + (token == null ? "unset" : "***")
                + ", defaultProject=" + defaultProject + ", trustStore=" + trustStore + "]";
    }

    /**
     * Checks the configuration; the messages never contain a secret.
     *
     * @param name the account name, for the messages
     * @throws GitlabException for the first problem found
     */
    void validate(String name) {
        String where = "GitLab account '" + name + "'";
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new GitlabException(where + ": base-url must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new GitlabException(where + ": base-url is not a valid URL", e);
        }
        boolean plainHttp = "http".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        if (uri.getHost() == null || !(Uris.isSecure(uri) || (allowInsecureHttp && plainHttp))) {
            throw new GitlabException(where + ": base-url must be an https URL (http only for localhost, or with "
                    + "allow-insecure-http), because every call carries the access token");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new GitlabException(where + ": base-url must not contain credentials, a query or a fragment");
        }
        if (token == null || token.isBlank()) {
            throw new GitlabException(where + ": no credential configured; set token (a personal, project or group "
                    + "access token with the api scope)");
        }
        if (token.chars().anyMatch(c -> c < 0x21 || c > 0x7e)) {
            throw new GitlabException(where + ": token must consist of printable ASCII characters without spaces");
        }
        if (defaultProject != null && !defaultProject.isBlank()) {
            Uris.requireProject(where + ": default-project", defaultProject.trim());
        }
        requirePositive(where, "connect-timeout", connectTimeout, Duration.ofMinutes(10));
        requirePositive(where, "request-timeout", requestTimeout, Duration.ofMinutes(10));
        requirePositive(where, "retry-delay", retryDelay, Duration.ofHours(1));
        if (maxRetryWait == null || maxRetryWait.isNegative()) {
            throw new GitlabException(where + ": max-retry-wait must not be negative");
        }
        if (maxRetryWait.compareTo(Duration.ofHours(1)) > 0) {
            throw new GitlabException(where + ": max-retry-wait must not exceed PT1H");
        }
        if (maxRetries < 0 || maxRetries > 20) {
            throw new GitlabException(where + ": max-retries must be between 0 and 20");
        }
        if (pollInterval == null
                || pollInterval.compareTo(Duration.ofSeconds(1)) < 0
                || pollInterval.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new GitlabException(where + ": poll-interval must be between PT1S and PT5M");
        }
        if (maxPipelineWait == null || maxPipelineWait.isNegative()) {
            throw new GitlabException(where + ": max-pipeline-wait must not be negative");
        }
        if (maxPipelineWait.compareTo(Duration.ofHours(1)) > 0) {
            throw new GitlabException(where + ": max-pipeline-wait must not exceed PT1H");
        }
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new GitlabException(where + ": max-call-duration must be at least request-timeout");
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new GitlabException(where + ": max-call-duration must not exceed PT1H");
        }
        TlsTrust.sslContext(where, this);
    }

    private static void requirePositive(String where, String property, Duration value, Duration max) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new GitlabException(where + ": " + property + " must be a positive duration");
        }
        if (value.compareTo(max) > 0) {
            throw new GitlabException(where + ": " + property + " must not exceed " + max);
        }
    }
}
