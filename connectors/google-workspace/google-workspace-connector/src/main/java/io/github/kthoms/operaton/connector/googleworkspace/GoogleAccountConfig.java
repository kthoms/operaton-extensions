/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Configuration of one named Google account: the service account key, an optional user to act as
 * (domain-wide delegation), the OAuth scopes and the transport settings. A plain mutable bean so it
 * binds from Spring Boot properties, XML or code; {@link GoogleWorkspaceRegistry} validates it at
 * startup and never mutates it afterwards.
 *
 * <p>The key is a secret: it is only ever read from configuration, never from a process variable,
 * and it does not appear in {@link #toString()}, logs or exception messages.
 */
public class GoogleAccountConfig {

    /** The OAuth scope of the Sheets operations. */
    public static final String SCOPE_SHEETS = "https://www.googleapis.com/auth/spreadsheets";
    /** The OAuth scope of the Drive operations. */
    public static final String SCOPE_DRIVE = "https://www.googleapis.com/auth/drive";
    /** The OAuth scope of {@code gmail.send}; not requested unless configured. */
    public static final String SCOPE_GMAIL_SEND = "https://www.googleapis.com/auth/gmail.send";

    /** Default for {@link #getMaxRetries()}. */
    public static final int DEFAULT_MAX_RETRIES = 4;
    /** Default for {@link #getMaxUploadSize()} and {@link #getMaxDownloadSize()}: 25 MiB. */
    public static final long DEFAULT_MAX_CONTENT_SIZE = 25L * 1024 * 1024;

    private String serviceAccountKeyPath;
    private String serviceAccountKeyJson;
    private String subject;
    private List<String> scopes = new ArrayList<>(List.of(SCOPE_SHEETS, SCOPE_DRIVE));
    private String sheetsBaseUrl = "https://sheets.googleapis.com";
    private String driveBaseUrl = "https://www.googleapis.com";
    private String gmailBaseUrl = "https://gmail.googleapis.com";
    private String tokenUri;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(60);
    private int maxRetries = DEFAULT_MAX_RETRIES;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(30);
    private boolean retryUnsafeOperations;
    private boolean allowPublicEditShare;
    private long maxUploadSize = DEFAULT_MAX_CONTENT_SIZE;
    private long maxDownloadSize = DEFAULT_MAX_CONTENT_SIZE;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private String caCertificate;
    private String keyStore;
    private String keyStorePassword;
    private String keyStoreType = "PKCS12";

    /** Path of the service account JSON key file; exactly one of this and the inline JSON is required. */
    public String getServiceAccountKeyPath() {
        return serviceAccountKeyPath;
    }

    public void setServiceAccountKeyPath(String serviceAccountKeyPath) {
        this.serviceAccountKeyPath = blankToNull(serviceAccountKeyPath);
    }

    /** The content of the service account JSON key; a secret. Exactly one of this and the path is required. */
    public String getServiceAccountKeyJson() {
        return serviceAccountKeyJson;
    }

    public void setServiceAccountKeyJson(String serviceAccountKeyJson) {
        this.serviceAccountKeyJson = blankToNull(serviceAccountKeyJson);
    }

    /** The user to impersonate with domain-wide delegation (required for {@code gmail.send}); optional. */
    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = blankToNull(subject);
    }

    /** The OAuth scopes requested; default Sheets and Drive. Add {@link #SCOPE_GMAIL_SEND} for {@code gmail.send}. */
    public List<String> getScopes() {
        return scopes;
    }

    public void setScopes(List<String> scopes) {
        this.scopes = scopes == null ? new ArrayList<>() : new ArrayList<>(scopes);
    }

    /** Base URL of the Sheets API; default {@code https://sheets.googleapis.com}. */
    public String getSheetsBaseUrl() {
        return sheetsBaseUrl;
    }

    public void setSheetsBaseUrl(String sheetsBaseUrl) {
        this.sheetsBaseUrl = trimSlash(sheetsBaseUrl);
    }

    /** Base URL of the Drive API (also used for uploads); default {@code https://www.googleapis.com}. */
    public String getDriveBaseUrl() {
        return driveBaseUrl;
    }

    public void setDriveBaseUrl(String driveBaseUrl) {
        this.driveBaseUrl = trimSlash(driveBaseUrl);
    }

    /** Base URL of the Gmail API; default {@code https://gmail.googleapis.com}. */
    public String getGmailBaseUrl() {
        return gmailBaseUrl;
    }

    public void setGmailBaseUrl(String gmailBaseUrl) {
        this.gmailBaseUrl = trimSlash(gmailBaseUrl);
    }

    /**
     * Whether {@code drive.share} may give {@code type=anyone} (everyone with the link) a role that can
     * change the file ({@code writer}, {@code fileOrganizer}, {@code organizer}); default {@code false}.
     */
    public boolean isAllowPublicEditShare() {
        return allowPublicEditShare;
    }

    public void setAllowPublicEditShare(boolean allowPublicEditShare) {
        this.allowPublicEditShare = allowPublicEditShare;
    }

    /** Overrides the {@code token_uri} of the key (default {@code https://oauth2.googleapis.com/token}). */
    public String getTokenUri() {
        return tokenUri;
    }

    public void setTokenUri(String tokenUri) {
        this.tokenUri = blankToNull(tokenUri);
    }

    /** Time allowed to connect; default 10 s. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed per request, answer included; default 60 s. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** How often a retryable answer (HTTP 429, rate-limit 403, and 5xx where safe) is retried; default 4, {@code 0} disables retries. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The first backoff; it doubles with each retry up to {@link #getMaxRetryWait()}. Default 500 ms. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** The longest single wait, backoff or {@code Retry-After}; a longer {@code Retry-After} fails the call at once. Default 30 s. */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest one connector call may take in all: the access token request, the API request and its repeat
     * after a rejected token, with the waits between all attempts. No retry or request starts when it could not
     * finish inside it (the wait plus one {@code request-timeout} must still fit). At least
     * {@code request-timeout}, at most 1 hour; default 30 minutes, above the worst case of the default retry
     * settings (a token request and an API request of 7 minutes each, and both again after a 401).
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * Whether HTTP 5xx is also retried for operations that are not idempotent (append, upload,
     * create folder, share, send): Google may have applied the change before it failed, so a retry
     * can duplicate it. Default {@code false}; HTTP 429 is always retried, the request was refused.
     */
    public boolean isRetryUnsafeOperations() {
        return retryUnsafeOperations;
    }

    public void setRetryUnsafeOperations(boolean retryUnsafeOperations) {
        this.retryUnsafeOperations = retryUnsafeOperations;
    }

    /** Largest file {@code drive.upload} accepts, in bytes; default 25 MiB. */
    public long getMaxUploadSize() {
        return maxUploadSize;
    }

    public void setMaxUploadSize(long maxUploadSize) {
        this.maxUploadSize = maxUploadSize;
    }

    /** Largest file {@code drive.download} accepts, in bytes; default 25 MiB. */
    public long getMaxDownloadSize() {
        return maxDownloadSize;
    }

    public void setMaxDownloadSize(long maxDownloadSize) {
        this.maxDownloadSize = maxDownloadSize;
    }

    /** Path of a trust store for the TLS connections (for example a corporate proxy's CA); default the JVM's trust store. */
    public String getTrustStore() {
        return trustStore;
    }

    public void setTrustStore(String trustStore) {
        this.trustStore = blankToNull(trustStore);
    }

    /** Password of the trust store; a secret. */
    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = blankToNull(trustStorePassword);
    }

    /** Type of the trust store; default {@code PKCS12}. */
    public String getTrustStoreType() {
        return trustStoreType;
    }

    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = blankToNull(trustStoreType);
    }

    /** Path of a PEM file with CA certificates to trust, as an alternative to a trust store. */
    public String getCaCertificate() {
        return caCertificate;
    }

    public void setCaCertificate(String caCertificate) {
        this.caCertificate = blankToNull(caCertificate);
    }

    /** Path of a key store with a client certificate for mutual TLS (rarely needed, for example behind a proxy). */
    public String getKeyStore() {
        return keyStore;
    }

    public void setKeyStore(String keyStore) {
        this.keyStore = blankToNull(keyStore);
    }

    /** Password of the key store and its key; a secret. */
    public String getKeyStorePassword() {
        return keyStorePassword;
    }

    public void setKeyStorePassword(String keyStorePassword) {
        this.keyStorePassword = blankToNull(keyStorePassword);
    }

    /** Type of the key store; default {@code PKCS12}. */
    public String getKeyStoreType() {
        return keyStoreType;
    }

    public void setKeyStoreType(String keyStoreType) {
        this.keyStoreType = blankToNull(keyStoreType);
    }

    /**
     * A copy of every setting. {@link GoogleWorkspaceRegistry} validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    GoogleAccountConfig copy() {
        GoogleAccountConfig copy = new GoogleAccountConfig();
        copy.serviceAccountKeyPath = serviceAccountKeyPath;
        copy.serviceAccountKeyJson = serviceAccountKeyJson;
        copy.subject = subject;
        copy.sheetsBaseUrl = sheetsBaseUrl;
        copy.driveBaseUrl = driveBaseUrl;
        copy.gmailBaseUrl = gmailBaseUrl;
        copy.tokenUri = tokenUri;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.retryUnsafeOperations = retryUnsafeOperations;
        copy.allowPublicEditShare = allowPublicEditShare;
        copy.maxUploadSize = maxUploadSize;
        copy.maxDownloadSize = maxDownloadSize;
        copy.trustStore = trustStore;
        copy.trustStorePassword = trustStorePassword;
        copy.trustStoreType = trustStoreType;
        copy.caCertificate = caCertificate;
        copy.keyStore = keyStore;
        copy.keyStorePassword = keyStorePassword;
        copy.keyStoreType = keyStoreType;
        copy.scopes = new ArrayList<>(scopes);
        return copy;
    }

    /** Checks the configuration; throws {@link GoogleWorkspaceException} naming the account and the problem. */
    void validate(String name) {
        String where = "Google account '" + name + "': ";
        if ((serviceAccountKeyPath == null) == (serviceAccountKeyJson == null)) {
            throw new GoogleWorkspaceException(
                    where + "exactly one of service-account-key-path and service-account-key-json is required");
        }
        if (scopes.isEmpty() || scopes.stream().anyMatch(s -> s == null || s.isBlank())) {
            throw new GoogleWorkspaceException(where + "scopes must name at least one non-blank OAuth scope");
        }
        checkUrl(where, "sheets-base-url", sheetsBaseUrl);
        checkUrl(where, "drive-base-url", driveBaseUrl);
        checkUrl(where, "gmail-base-url", gmailBaseUrl);
        if (tokenUri != null) {
            checkTokenUri(where, "token-uri", tokenUri);
        }
        if (subject == null && scopes.stream().anyMatch(GoogleAccountConfig::isGmailScope)) {
            throw new GoogleWorkspaceException(where + "a Gmail scope needs 'subject': a service account sends mail"
                    + " only as a user it impersonates through domain-wide delegation");
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        if (maxRetries < 0 || maxRetries > 10) {
            throw new GoogleWorkspaceException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new GoogleWorkspaceException(
                    where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new GoogleWorkspaceException(
                    where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
        if (trustStore != null && caCertificate != null) {
            throw new GoogleWorkspaceException(where + "set either trust-store or ca-certificate, not both");
        }
        if ((trustStore != null && trustStoreType == null) || (keyStore != null && keyStoreType == null)) {
            throw new GoogleWorkspaceException(where + "trust-store-type and key-store-type must not be blank");
        }
        if (maxUploadSize <= 0 || maxDownloadSize <= 0) {
            throw new GoogleWorkspaceException(where + "max-upload-size and max-download-size must be positive");
        }
    }

    private static boolean isGmailScope(String scope) {
        return scope.startsWith("https://www.googleapis.com/auth/gmail.") || scope.equals("https://mail.google.com/");
    }

    /** The token endpoint receives the signed assertion: an absolute https URI, http only for a loopback host. */
    static void checkTokenUri(String where, String property, String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            boolean https = "https".equals(uri.getScheme());
            boolean loopbackHttp = "http".equals(uri.getScheme())
                    && host != null
                    && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
            if (host == null || !(https || loopbackHttp)) {
                throw new IllegalArgumentException("an absolute https URI is required");
            }
        } catch (IllegalArgumentException e) {
            throw new GoogleWorkspaceException(
                    where + property + " is not a valid absolute https URI (http is accepted only for localhost,"
                            + " 127.0.0.1 and [::1])",
                    e);
        }
    }

    private static void checkUrl(String where, String property, String value) {
        if (value == null) {
            throw new GoogleWorkspaceException(where + property + " must not be blank");
        }
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
                throw new IllegalArgumentException("an absolute http or https URL is required");
            }
        } catch (IllegalArgumentException e) {
            throw new GoogleWorkspaceException(where + property + " is not a valid absolute http or https URL", e);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new GoogleWorkspaceException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String trimSlash(String value) {
        String text = blankToNull(value);
        return text != null && text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "GoogleAccountConfig[key=" + (serviceAccountKeyPath != null ? "file" : "inline:***") + ", subject="
                + subject + ", scopes=" + scopes + "]";
    }
}
