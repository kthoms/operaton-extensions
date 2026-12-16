/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import io.github.kthoms.operaton.connector.msgraph.internal.Limits;
import io.github.kthoms.operaton.connector.msgraph.internal.Uris;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * The configuration of one Microsoft Graph account: an Entra ID app registration (tenant, client,
 * credential) and the defaults and limits of the calls made with it. Plain bean with setters, so
 * the Spring Boot starter can bind it. Validated by {@link #validate(String)} when the registry is
 * built. Secrets are never part of {@link #toString()}.
 *
 * <p>Authentication, exactly one of:
 *
 * <ul>
 *   <li>{@code clientSecret}: client credentials grant with a shared secret (app-only);
 *   <li>{@code certificateKeystore}: client credentials grant with a signed assertion (app-only);
 *   <li>{@code refreshToken} (with the client secret or certificate of the app, or alone for a public
 *       client): refresh token grant, calls run as the user who consented (delegated). Needed for
 *       Teams channel messages and To Do tasks, which Graph does not offer to app-only tokens.
 * </ul>
 *
 * <p>Not thread-safe while being configured; treat it as immutable once handed to a registry.
 */
public class GraphAccountConfig {

    private static final java.util.regex.Pattern TENANT_ID =
            java.util.regex.Pattern.compile("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?");

    private static final long MIB = 1024L * 1024L;

    private String tenantId;
    private String clientId;
    private String clientSecret;
    private String certificateKeystore;
    private String certificateKeystorePassword;
    private String certificateKeystoreType = "PKCS12";
    private String certificateAlias;
    private String refreshToken;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private String authority = "https://login.microsoftonline.com";
    private String baseUrl = "https://graph.microsoft.com/v1.0";
    private String scope = "https://graph.microsoft.com/.default";
    private String defaultUser;
    private String defaultDriveId;
    private String defaultSiteId;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofSeconds(1);
    private Duration maxRetryWait = Duration.ofSeconds(20);
    private Duration maxCallDuration = Duration.ofMinutes(4);
    private long maxDownloadBytes = 10 * MIB;
    private long maxUploadBytes = 10 * MIB;
    private long maxAttachmentBytes = 3 * MIB;

    public String getTenantId() {
        return tenantId;
    }

    /** The Entra tenant (directory) id or a verified domain name. Required. */
    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getClientId() {
        return clientId;
    }

    /** The application (client) id of the app registration. Required. */
    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientSecret() {
        return clientSecret;
    }

    /** The client secret of the app registration. */
    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret;
    }

    public String getCertificateKeystore() {
        return certificateKeystore;
    }

    /** Path of a PKCS12 (or other JCA) keystore holding the RSA key and certificate registered for the app. */
    public void setCertificateKeystore(String certificateKeystore) {
        this.certificateKeystore = certificateKeystore;
    }

    public String getCertificateKeystorePassword() {
        return certificateKeystorePassword;
    }

    public void setCertificateKeystorePassword(String certificateKeystorePassword) {
        this.certificateKeystorePassword = certificateKeystorePassword;
    }

    public String getCertificateKeystoreType() {
        return certificateKeystoreType;
    }

    public void setCertificateKeystoreType(String certificateKeystoreType) {
        this.certificateKeystoreType = certificateKeystoreType;
    }

    public String getCertificateAlias() {
        return certificateAlias;
    }

    /** The key entry to use; optional when the keystore holds exactly one key entry. */
    public void setCertificateAlias(String certificateAlias) {
        this.certificateAlias = certificateAlias;
    }

    public String getRefreshToken() {
        return refreshToken;
    }

    /** A refresh token of the user the calls run as (delegated access). */
    public void setRefreshToken(String refreshToken) {
        this.refreshToken = refreshToken;
    }

    public String getTrustStore() {
        return trustStore;
    }

    /**
     * Path of a keystore with the CA certificates to trust for the token endpoint and Graph, instead of the
     * JVM default; needed behind a TLS-inspecting proxy or for a private cloud endpoint.
     */
    public void setTrustStore(String trustStore) {
        this.trustStore = trustStore;
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = trustStorePassword;
    }

    public String getTrustStoreType() {
        return trustStoreType;
    }

    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = trustStoreType;
    }

    public String getAuthority() {
        return authority;
    }

    /** The Entra ID authority; change it for sovereign clouds, for example {@code https://login.microsoftonline.us}. */
    public void setAuthority(String authority) {
        this.authority = authority;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /** The Graph endpoint including the version, default {@code https://graph.microsoft.com/v1.0}. */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getScope() {
        return scope;
    }

    /** The scope requested from Entra ID, default {@code https://graph.microsoft.com/.default}. */
    public void setScope(String scope) {
        this.scope = scope;
    }

    public String getDefaultUser() {
        return defaultUser;
    }

    /** User id or principal name used when a call names no {@code user} (mailbox, OneDrive, To Do). */
    public void setDefaultUser(String defaultUser) {
        this.defaultUser = defaultUser;
    }

    public String getDefaultDriveId() {
        return defaultDriveId;
    }

    /** Drive used when a call names no {@code driveId}, {@code siteId} or {@code user}. */
    public void setDefaultDriveId(String defaultDriveId) {
        this.defaultDriveId = defaultDriveId;
    }

    public String getDefaultSiteId() {
        return defaultSiteId;
    }

    /** SharePoint site (its default document library) used when a call names no drive location. */
    public void setDefaultSiteId(String defaultSiteId) {
        this.defaultSiteId = defaultSiteId;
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

    /** Retries after HTTP 429 and transient failures (0 to 10). */
    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    /** Wait before the first retry when the service names none; doubles with every retry. */
    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    /** A retry that would have to wait longer than this fails instead. */
    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest one connector call may take in all: waiting for the access token, the token request, the Graph
     * request, its repeat after a rejected token and the download of a redirect, with the waits between all
     * attempts. No retry or request starts when it could not finish inside it (the wait plus one
     * {@code request-timeout} must still fit). At least {@code request-timeout}, at most 1 hour; default 4
     * minutes, which is above the worst case of the default retry settings (230 seconds).
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public long getMaxDownloadBytes() {
        return maxDownloadBytes;
    }

    public void setMaxDownloadBytes(long maxDownloadBytes) {
        this.maxDownloadBytes = maxDownloadBytes;
    }

    public long getMaxUploadBytes() {
        return maxUploadBytes;
    }

    public void setMaxUploadBytes(long maxUploadBytes) {
        this.maxUploadBytes = maxUploadBytes;
    }

    public long getMaxAttachmentBytes() {
        return maxAttachmentBytes;
    }

    public void setMaxAttachmentBytes(long maxAttachmentBytes) {
        this.maxAttachmentBytes = maxAttachmentBytes;
    }

    /**
     * The longest one call can take: waiting for another job's token request ({@code request-timeout}), the
     * token request itself (one retry, at most 10 s of waiting) and the Graph request with all its retries,
     * each retry waiting at most {@code max-retry-wait}. A job that runs longer than the engine's job lock
     * time can be picked up by another node and run again (a second mail or task).
     */
    Duration worstCaseCall() {
        Duration tokenWait = maxRetryWait.compareTo(Duration.ofSeconds(10)) < 0 ? maxRetryWait : Duration.ofSeconds(10);
        Duration token = requestTimeout.multipliedBy(2).plus(Math.min(maxRetries, 1) == 0 ? Duration.ZERO : tokenWait);
        Duration call = requestTimeout.multipliedBy(maxRetries + 1L).plus(maxRetryWait.multipliedBy(maxRetries));
        Duration total = requestTimeout.plus(token).plus(call);
        return min(total, maxCallDuration);
    }

    /** Whether the calls run as a user (refresh token grant) rather than as the application. */
    boolean delegated() {
        return notBlank(refreshToken);
    }

    /**
     * Checks the configuration.
     *
     * @param name the account name, for messages
     * @throws GraphException when a required value is missing or a value is invalid
     */
    void validate(String name) {
        String where = "Microsoft Graph account '" + name + "': ";
        require(notBlank(tenantId), where + "tenant-id is required");
        // the tenant-id becomes a segment of the token endpoint path: a GUID, a domain name or common/organizations
        require(
                TENANT_ID.matcher(tenantId).matches(),
                where + "tenant-id must be a tenant GUID or a domain name (letters, digits, '.' and '-', starting and"
                        + " ending with a letter or digit)");
        require(notBlank(clientId), where + "client-id is required");
        boolean secret = notBlank(clientSecret);
        boolean certificate = notBlank(certificateKeystore);
        require(!(secret && certificate), where + "set either client-secret or certificate-keystore, not both");
        require(
                secret || certificate || delegated(),
                where + "no credential: set client-secret, certificate-keystore or refresh-token");
        if (certificate) {
            require(
                    notBlank(certificateKeystorePassword),
                    where + "certificate-keystore-password is required with certificate-keystore");
            require(
                    Files.isReadable(Path.of(certificateKeystore)),
                    where + "certificate-keystore '" + certificateKeystore + "' is not a readable file");
            require(notBlank(certificateKeystoreType), where + "certificate-keystore-type must not be blank");
        }
        if (notBlank(trustStore)) {
            require(
                    Files.isReadable(Path.of(trustStore)),
                    where + "trust-store '" + trustStore + "' is not a readable file");
            require(notBlank(trustStoreType), where + "trust-store-type must not be blank");
        }
        requireUri(authority, where + "authority");
        requireUri(baseUrl, where + "base-url");
        require(notBlank(scope), where + "scope must not be blank");
        requirePositive(connectTimeout, where + "connect-timeout");
        requirePositive(requestTimeout, where + "request-timeout");
        requirePositive(retryDelay, where + "retry-delay");
        requirePositive(maxRetryWait, where + "max-retry-wait");
        require(
                maxCallDuration != null && maxCallDuration.compareTo(requestTimeout) >= 0,
                where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        require(
                maxCallDuration.compareTo(Duration.ofHours(1)) <= 0,
                where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        require(maxRetries >= 0 && maxRetries <= 10, where + "max-retries must be between 0 and 10, was " + maxRetries);
        requireLimit(maxDownloadBytes, where + "max-download-bytes");
        requireLimit(maxUploadBytes, where + "max-upload-bytes");
        requireLimit(maxAttachmentBytes, where + "max-attachment-bytes");
    }

    private static void requireLimit(long value, String what) {
        require(
                value > 0 && value <= Limits.MAX_BYTES,
                what + " must be between 1 and " + Limits.MAX_BYTES + " bytes (the largest supported size), was "
                        + value);
    }

    private static void requireUri(String value, String what) {
        require(notBlank(value), what + " must not be blank");
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new GraphException(what + " is not a valid URL", e);
        }
        require(uri.getHost() != null, what + " has no host");
        require(
                Uris.isSecure(uri),
                what + " must be an https URL (http is accepted only for localhost, 127.0.0.1 and [::1])");
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) < 0 ? a : b;
    }

    private static void requirePositive(Duration value, String what) {
        require(value != null && !value.isNegative() && !value.isZero(), what + " must be a positive duration");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new GraphException(message);
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public String toString() {
        return "GraphAccountConfig[tenantId=" + tenantId + ", clientId=" + clientId + ", baseUrl=" + baseUrl
                + ", credential="
                + (notBlank(clientSecret) ? "secret" : notBlank(certificateKeystore) ? "certificate" : "none")
                + (delegated() ? "+refresh-token" : "") + "]";
    }

    /**
     * A copy of every setting. The registry validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    GraphAccountConfig copy() {
        GraphAccountConfig copy = new GraphAccountConfig();
        copy.tenantId = tenantId;
        copy.clientId = clientId;
        copy.clientSecret = clientSecret;
        copy.certificateKeystore = certificateKeystore;
        copy.certificateKeystorePassword = certificateKeystorePassword;
        copy.certificateKeystoreType = certificateKeystoreType;
        copy.certificateAlias = certificateAlias;
        copy.refreshToken = refreshToken;
        copy.trustStore = trustStore;
        copy.trustStorePassword = trustStorePassword;
        copy.trustStoreType = trustStoreType;
        copy.authority = authority;
        copy.baseUrl = baseUrl;
        copy.scope = scope;
        copy.defaultUser = defaultUser;
        copy.defaultDriveId = defaultDriveId;
        copy.defaultSiteId = defaultSiteId;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.maxDownloadBytes = maxDownloadBytes;
        copy.maxUploadBytes = maxUploadBytes;
        copy.maxAttachmentBytes = maxAttachmentBytes;
        return copy;
    }
}
