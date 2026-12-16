/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import java.net.URI;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named Azure Blob store (a storage account, optionally with a default
 * container). A plain mutable bean so it binds from Spring Boot properties, XML or code; {@link
 * AzureBlobStoreRegistry} validates it at startup and never mutates it afterwards. Secrets never
 * appear in {@link #toString()}.
 *
 * <p>Exactly one way to authenticate is configured:
 *
 * <ul>
 *   <li>{@code connectionString}: a storage account connection string (account key or SAS inside);
 *   <li>{@code accountName} and {@code accountKey} (shared key), the endpoint defaults to {@code
 *       https://<accountName>.blob.core.windows.net};
 *   <li>{@code sasToken} with {@code endpoint} or {@code accountName};
 *   <li>otherwise an Azure identity (Microsoft Entra ID) with {@code endpoint} or {@code
 *       accountName}: a client secret ({@code tenantId}, {@code clientId}, {@code clientSecret}), a
 *       managed identity ({@code managedIdentity}, optionally with the {@code clientId} of a
 *       user-assigned one), or the {@code DefaultAzureCredential} chain (environment, workload
 *       identity, managed identity, Azure CLI, ...).
 * </ul>
 */
public class AzureBlobStoreConfig {

    private static final Logger LOG = LoggerFactory.getLogger(AzureBlobStoreConfig.class);

    /** Default limit for {@code azure-blob-get}: 10 MiB. */
    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 10L * 1024 * 1024;

    /** The largest download limit that can be configured or passed to a call; downloads are held in a byte array. */
    public static final long MAX_DOWNLOAD_BYTES_CEILING = Integer.MAX_VALUE - 16L;

    /** The longest lifetime of a user delegation key, and with it of a user delegation SAS. */
    public static final Duration MAX_USER_DELEGATION_EXPIRY = Duration.ofDays(7);

    /** The most results one listing page holds. */
    public static final int MAX_LIST_KEYS = 5000;

    private String endpoint;
    private String publicEndpoint;
    private String container;
    private String connectionString;
    private String accountName;
    private String accountKey;
    private String sasToken;
    private String tenantId;
    private String clientId;
    private String clientSecret;
    private boolean managedIdentity;
    private String authorityHost;
    private long maxDownloadBytes = DEFAULT_MAX_DOWNLOAD_BYTES;
    private Duration sasExpiry = Duration.ofMinutes(15);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration socketTimeout = Duration.ofSeconds(60);
    private Duration copyTimeout = Duration.ofMinutes(5);
    private boolean allowInsecureHttp;
    private int maxTries = 4;
    private Duration retryDelay = Duration.ofSeconds(4);

    /** Blob service endpoint, for example {@code http://127.0.0.1:10000/devstoreaccount1} (Azurite); defaults to the account's public endpoint. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /** Endpoint written into SAS URLs when clients reach the store under another address. */
    public String getPublicEndpoint() {
        return publicEndpoint;
    }

    public void setPublicEndpoint(String publicEndpoint) {
        this.publicEndpoint = blankToNull(publicEndpoint);
    }

    /** Default container; a call may override it. */
    public String getContainer() {
        return container;
    }

    public void setContainer(String container) {
        this.container = blankToNull(container);
    }

    /** Storage account connection string; exclusive with all other credentials and with the endpoint. */
    public String getConnectionString() {
        return connectionString;
    }

    public void setConnectionString(String connectionString) {
        this.connectionString = blankToNull(connectionString);
    }

    public String getAccountName() {
        return accountName;
    }

    public void setAccountName(String accountName) {
        this.accountName = blankToNull(accountName);
    }

    public String getAccountKey() {
        return accountKey;
    }

    public void setAccountKey(String accountKey) {
        this.accountKey = blankToNull(accountKey);
    }

    /** Shared access signature token, with or without the leading {@code ?}. */
    public String getSasToken() {
        return sasToken;
    }

    public void setSasToken(String sasToken) {
        String token = blankToNull(sasToken);
        this.sasToken = token != null && token.startsWith("?") ? token.substring(1) : token;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = blankToNull(tenantId);
    }

    /** Client id of the app registration (with {@code clientSecret}) or of a user-assigned managed identity. */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = blankToNull(clientId);
    }

    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = blankToNull(clientSecret);
    }

    /** Authenticate with the managed identity of the host only, not with the whole default chain. */
    public boolean isManagedIdentity() {
        return managedIdentity;
    }

    public void setManagedIdentity(boolean managedIdentity) {
        this.managedIdentity = managedIdentity;
    }

    /** Microsoft Entra ID authority for sovereign clouds, for example {@code https://login.microsoftonline.us}. */
    public String getAuthorityHost() {
        return authorityHost;
    }

    public void setAuthorityHost(String authorityHost) {
        this.authorityHost = blankToNull(authorityHost);
    }

    /** Largest blob {@code azure-blob-get} loads, in bytes; larger blobs fail the call. */
    public long getMaxDownloadBytes() {
        return maxDownloadBytes;
    }

    public void setMaxDownloadBytes(long maxDownloadBytes) {
        this.maxDownloadBytes = maxDownloadBytes;
    }

    /** Default lifetime of SAS URLs. */
    public Duration getSasExpiry() {
        return sasExpiry;
    }

    public void setSasExpiry(Duration sasExpiry) {
        this.sasExpiry = sasExpiry;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Timeout of the response and of each read and write on the HTTP connection. */
    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /** How long a copy may take before the call fails. */
    public Duration getCopyTimeout() {
        return copyTimeout;
    }

    public void setCopyTimeout(Duration copyTimeout) {
        this.copyTimeout = copyTimeout;
    }

    /**
     * Allows {@code http://} endpoints that are not loopback addresses. Off by default: with it off, an
     * account key signature, a SAS token or a SAS URL never travels in clear text to another host.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Attempts per request including the first (1 to 10); the SDK retries connection errors and 5xx. */
    public int getMaxTries() {
        return maxTries;
    }

    public void setMaxTries(int maxTries) {
        this.maxTries = maxTries;
    }

    /** Base delay of the exponential backoff between attempts. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** An independent copy: the registry works on a snapshot that later setter calls cannot change. */
    AzureBlobStoreConfig copy() {
        AzureBlobStoreConfig c = new AzureBlobStoreConfig();
        c.endpoint = endpoint;
        c.publicEndpoint = publicEndpoint;
        c.container = container;
        c.connectionString = connectionString;
        c.accountName = accountName;
        c.accountKey = accountKey;
        c.sasToken = sasToken;
        c.tenantId = tenantId;
        c.clientId = clientId;
        c.clientSecret = clientSecret;
        c.managedIdentity = managedIdentity;
        c.authorityHost = authorityHost;
        c.maxDownloadBytes = maxDownloadBytes;
        c.sasExpiry = sasExpiry;
        c.connectTimeout = connectTimeout;
        c.socketTimeout = socketTimeout;
        c.copyTimeout = copyTimeout;
        c.allowInsecureHttp = allowInsecureHttp;
        c.maxTries = maxTries;
        c.retryDelay = retryDelay;
        return c;
    }

    /** Checks the configuration; throws {@link AzureBlobConnectorException} naming the store and the problem. */
    void validate(String storeName) {
        String where = "Azure Blob store '" + storeName + "': ";
        checkUri(where, "endpoint", endpoint);
        checkUri(where, "public-endpoint", publicEndpoint);
        checkUri(where, "authority-host", authorityHost);
        if (endpoint != null && URI.create(endpoint).getRawQuery() != null) {
            throw new AzureBlobConnectorException(where + "endpoint must not contain a query; use sas-token");
        }
        if (accountKey != null && accountName == null) {
            throw new AzureBlobConnectorException(where + "account-key requires account-name");
        }
        checkTransport(where);
        boolean identityProperties = tenantId != null
                || clientId != null
                || clientSecret != null
                || managedIdentity
                || authorityHost != null;
        if (connectionString != null) {
            if (endpoint != null
                    || accountName != null
                    || accountKey != null
                    || sasToken != null
                    || identityProperties) {
                throw new AzureBlobConnectorException(
                        where
                                + "connection-string cannot be combined with endpoint, account-name, account-key, sas-token or identity settings");
            }
        } else if (accountKey != null) {
            if (sasToken != null || identityProperties) {
                throw new AzureBlobConnectorException(
                        where + "account-key cannot be combined with sas-token or identity settings");
            }
        } else if (sasToken != null) {
            if (identityProperties) {
                throw new AzureBlobConnectorException(where + "sas-token cannot be combined with identity settings");
            }
            requireAccount(where, "sas-token");
        } else {
            requireAccount(where, "an Azure identity");
            if (clientSecret != null && (tenantId == null || clientId == null)) {
                throw new AzureBlobConnectorException(
                        where + "client-secret requires tenant-id and client-id (client secret credential)");
            }
            if (managedIdentity && (clientSecret != null || tenantId != null || authorityHost != null)) {
                throw new AzureBlobConnectorException(
                        where + "managed-identity cannot be combined with client-secret, tenant-id or authority-host");
            }
        }
        if (accountName != null && accountName.contains("/")) {
            throw new AzureBlobConnectorException(where + "account-name must be the bare account name");
        }
        if (maxDownloadBytes <= 0 || maxDownloadBytes > MAX_DOWNLOAD_BYTES_CEILING) {
            throw new AzureBlobConnectorException(where + "max-download-bytes must be between 1 and "
                    + MAX_DOWNLOAD_BYTES_CEILING + ", was " + maxDownloadBytes);
        }
        checkPositive(where, "sas-expiry", sasExpiry);
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "socket-timeout", socketTimeout);
        checkPositive(where, "copy-timeout", copyTimeout);
        checkPositive(where, "retry-delay", retryDelay);
        if (maxTries < 1 || maxTries > 10) {
            throw new AzureBlobConnectorException(where + "max-tries must be between 1 and 10, was " + maxTries);
        }
    }

    /** Plain http is only for loopback addresses (Azurite) unless {@code allow-insecure-http} is set. */
    private void checkTransport(String where) {
        refuseCleartext(where, "endpoint", endpoint);
        refuseCleartext(where, "public-endpoint", publicEndpoint);
        refuseCleartext(where, "authority-host", authorityHost);
        if (connectionString != null) {
            String blobEndpoint = ConnectionStrings.setting(connectionString, "BlobEndpoint");
            if (blobEndpoint != null) {
                refuseCleartext(where, "BlobEndpoint of connection-string", blobEndpoint);
            } else if ("http"
                    .equalsIgnoreCase(ConnectionStrings.setting(connectionString, "DefaultEndpointsProtocol"))) {
                if (allowInsecureHttp) {
                    LOG.warn(
                            "{}connection-string uses DefaultEndpointsProtocol=http: allow-insecure-http is set, so"
                                    + " keys and SAS tokens travel in clear text",
                            where);
                    return;
                }
                throw new AzureBlobConnectorException(where
                        + "connection-string uses DefaultEndpointsProtocol=http for a non-loopback account endpoint;"
                        + " use https or set allow-insecure-http");
            }
        }
    }

    private void refuseCleartext(String where, String property, String value) {
        if (value == null) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            // the value is not echoed: it may sit inside a connection string
            throw new AzureBlobConnectorException(where + property + " is not a valid URL");
        }
        if ("http".equalsIgnoreCase(uri.getScheme()) && !isLoopback(uri.getHost()) && allowInsecureHttp) {
            LOG.warn(
                    "{}{} uses plain http to a non-loopback host ({}): allow-insecure-http is set, so keys and SAS"
                            + " tokens travel in clear text",
                    where,
                    property,
                    uri.getHost());
            return;
        }
        if ("http".equalsIgnoreCase(uri.getScheme()) && !isLoopback(uri.getHost())) {
            throw new AzureBlobConnectorException(where + property + " (host " + uri.getHost() + ")"
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and SAS URLs would travel in clear text)");
        }
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.toLowerCase(java.util.Locale.ROOT).endsWith(".localhost")
                || h.equals("::1")
                || h.matches("127(\\.\\d{1,3}){3}");
    }

    private void requireAccount(String where, String needs) {
        if (endpoint == null && accountName == null) {
            throw new AzureBlobConnectorException(where + needs + " requires endpoint or account-name");
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new AzureBlobConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static void checkUri(String where, String property, String value) {
        if (value == null) {
            return;
        }
        try {
            URI uri = URI.create(value);
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new IllegalArgumentException("scheme and host are required");
            }
        } catch (IllegalArgumentException e) {
            throw new AzureBlobConnectorException(where + property + " is not a valid URL: " + value, e);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        String credentials = connectionString != null
                ? "connection-string"
                : accountKey != null
                        ? "account-key"
                        : sasToken != null ? "sas-token" : clientSecret != null ? "client-secret" : "azure-identity";
        return "AzureBlobStoreConfig[endpoint=" + endpoint + ", account=" + accountName + ", container=" + container
                + ", credentials=" + credentials + "]";
    }
}
