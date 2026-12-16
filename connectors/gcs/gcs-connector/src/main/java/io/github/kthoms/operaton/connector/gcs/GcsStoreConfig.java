/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named Google Cloud Storage store (a project, optionally with a default bucket). A plain
 * mutable bean so it binds from Spring Boot properties, XML or code; {@link GcsStoreRegistry} validates it at
 * startup and never mutates it afterwards. Secrets never appear in {@link #toString()}.
 *
 * <p>At most one way to authenticate is configured:
 *
 * <ul>
 *   <li>{@code credentialsFile}: the path of a service account key file (JSON);
 *   <li>{@code credentialsJson}: the content of a service account key (JSON), for example from a secret;
 *   <li>{@code anonymous}: no credentials, for emulators ({@code endpoint}) and public buckets;
 *   <li>none of them: Application Default Credentials (environment variable {@code
 *       GOOGLE_APPLICATION_CREDENTIALS}, gcloud user credentials, workload identity, the metadata server).
 * </ul>
 *
 * <p>Signed URLs need credentials that can sign: a service account key, or Application Default Credentials of a
 * service account (a service account on Google Cloud signs through the IAM API). {@code signingCredentialsFile} or
 * {@code signingCredentialsJson} name a service account key that signs instead of the credentials above, for a
 * dedicated signer or for an emulator, which does not check credentials.
 */
public class GcsStoreConfig {

    private static final Logger LOG = LoggerFactory.getLogger(GcsStoreConfig.class);

    /** Default limit for {@code gcs-get}: 10 MiB. */
    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 10L * 1024 * 1024;

    /** The largest download limit that can be configured or passed to a call; downloads are held in a byte array. */
    public static final long MAX_DOWNLOAD_BYTES_CEILING = Integer.MAX_VALUE - 16L;

    /** The longest lifetime of a V4 signed URL. */
    public static final Duration MAX_SIGNED_URL_EXPIRY = Duration.ofDays(7);

    /** The most results one listing page holds (the limit of the JSON API). */
    public static final int MAX_LIST_KEYS = 1000;

    private String projectId;
    private String endpoint;
    private String publicEndpoint;
    private String bucket;
    private String credentialsFile;
    private String credentialsJson;
    private boolean anonymous;
    private String signingCredentialsFile;
    private String signingCredentialsJson;
    private long maxDownloadBytes = DEFAULT_MAX_DOWNLOAD_BYTES;
    private Duration signedUrlExpiry = Duration.ofMinutes(15);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration socketTimeout = Duration.ofSeconds(60);
    private Duration copyTimeout = Duration.ofMinutes(5);
    private boolean allowInsecureHttp;
    private int maxTries = 4;
    private Duration retryDelay = Duration.ofSeconds(1);

    /** Project id; optional for object operations (the SDK needs none); the default project of the client. */
    public String getProjectId() {
        return projectId;
    }

    public void setProjectId(String projectId) {
        this.projectId = blankToNull(projectId);
    }

    /** Service endpoint, for example {@code http://127.0.0.1:4443} (fake-gcs-server); defaults to {@code https://storage.googleapis.com}. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /** Host written into signed URLs when clients reach the store under another address; defaults to the endpoint. */
    public String getPublicEndpoint() {
        return publicEndpoint;
    }

    public void setPublicEndpoint(String publicEndpoint) {
        this.publicEndpoint = blankToNull(publicEndpoint);
    }

    /** Default bucket; a call may override it. */
    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = blankToNull(bucket);
    }

    /** Path of a service account key file; exclusive with {@code credentialsJson} and {@code anonymous}. */
    public String getCredentialsFile() {
        return credentialsFile;
    }

    public void setCredentialsFile(String credentialsFile) {
        this.credentialsFile = blankToNull(credentialsFile);
    }

    /** Content of a service account key; exclusive with {@code credentialsFile} and {@code anonymous}. */
    public String getCredentialsJson() {
        return credentialsJson;
    }

    public void setCredentialsJson(String credentialsJson) {
        this.credentialsJson = blankToNull(credentialsJson);
    }

    /** Send no credentials (emulators, public buckets); exclusive with the other credentials. */
    public boolean isAnonymous() {
        return anonymous;
    }

    public void setAnonymous(boolean anonymous) {
        this.anonymous = anonymous;
    }

    /** Path of a service account key file that signs URLs instead of the store's credentials; exclusive with {@code signingCredentialsJson}. */
    public String getSigningCredentialsFile() {
        return signingCredentialsFile;
    }

    public void setSigningCredentialsFile(String signingCredentialsFile) {
        this.signingCredentialsFile = blankToNull(signingCredentialsFile);
    }

    /** Content of a service account key that signs URLs instead of the store's credentials; exclusive with {@code signingCredentialsFile}. */
    public String getSigningCredentialsJson() {
        return signingCredentialsJson;
    }

    public void setSigningCredentialsJson(String signingCredentialsJson) {
        this.signingCredentialsJson = blankToNull(signingCredentialsJson);
    }

    /** Largest object {@code gcs-get} loads, in bytes; larger objects fail the call. */
    public long getMaxDownloadBytes() {
        return maxDownloadBytes;
    }

    public void setMaxDownloadBytes(long maxDownloadBytes) {
        this.maxDownloadBytes = maxDownloadBytes;
    }

    /** Default lifetime of signed URLs (at most seven days). */
    public Duration getSignedUrlExpiry() {
        return signedUrlExpiry;
    }

    public void setSignedUrlExpiry(Duration signedUrlExpiry) {
        this.signedUrlExpiry = signedUrlExpiry;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Timeout of each read on the HTTP connection. */
    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /** How long a call (including its retries, and a copy's rewrite rounds) may take before it fails. */
    public Duration getCopyTimeout() {
        return copyTimeout;
    }

    public void setCopyTimeout(Duration copyTimeout) {
        this.copyTimeout = copyTimeout;
    }

    /**
     * Allows {@code http://} endpoints that are not loopback addresses. Off by default: with it off, a bearer
     * token or a signed URL never travels in clear text to another host.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Attempts per request including the first (1 to 10); the SDK retries connection errors, 408, 429 and 5xx. */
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
    GcsStoreConfig copy() {
        GcsStoreConfig c = new GcsStoreConfig();
        c.projectId = projectId;
        c.endpoint = endpoint;
        c.publicEndpoint = publicEndpoint;
        c.bucket = bucket;
        c.credentialsFile = credentialsFile;
        c.credentialsJson = credentialsJson;
        c.anonymous = anonymous;
        c.signingCredentialsFile = signingCredentialsFile;
        c.signingCredentialsJson = signingCredentialsJson;
        c.maxDownloadBytes = maxDownloadBytes;
        c.signedUrlExpiry = signedUrlExpiry;
        c.connectTimeout = connectTimeout;
        c.socketTimeout = socketTimeout;
        c.copyTimeout = copyTimeout;
        c.allowInsecureHttp = allowInsecureHttp;
        c.maxTries = maxTries;
        c.retryDelay = retryDelay;
        return c;
    }

    /** Checks the configuration; throws {@link GcsConnectorException} naming the store and the problem. */
    void validate(String storeName) {
        String where = "Google Cloud Storage store '" + storeName + "': ";
        checkUri(where, "endpoint", endpoint);
        checkUri(where, "public-endpoint", publicEndpoint);
        if (endpoint != null && URI.create(endpoint).getRawQuery() != null) {
            throw new GcsConnectorException(where + "endpoint must not contain a query");
        }
        if (publicEndpoint != null) {
            String path = URI.create(publicEndpoint).getRawPath();
            if (path != null && !path.isEmpty() && !path.equals("/")) {
                throw new GcsConnectorException(
                        where + "public-endpoint must be a bare host (scheme, host, optional port)"
                                + " without a path, was " + publicEndpoint);
            }
        }
        int credentials = (credentialsFile != null ? 1 : 0) + (credentialsJson != null ? 1 : 0) + (anonymous ? 1 : 0);
        if (credentials > 1) {
            throw new GcsConnectorException(
                    where + "credentials-file, credentials-json and anonymous are mutually exclusive");
        }
        if (signingCredentialsFile != null && signingCredentialsJson != null) {
            throw new GcsConnectorException(
                    where + "signing-credentials-file and signing-credentials-json are mutually exclusive");
        }
        if (anonymous && endpoint == null) {
            throw new GcsConnectorException(where
                    + "anonymous requires an endpoint (an emulator); against Google Cloud Storage itself use"
                    + " credentials or leave the credentials unset for Application Default Credentials");
        }
        checkTransport(where);
        if (maxDownloadBytes <= 0 || maxDownloadBytes > MAX_DOWNLOAD_BYTES_CEILING) {
            throw new GcsConnectorException(where + "max-download-bytes must be between 1 and "
                    + MAX_DOWNLOAD_BYTES_CEILING + ", was " + maxDownloadBytes);
        }
        checkPositive(where, "signed-url-expiry", signedUrlExpiry);
        if (signedUrlExpiry.compareTo(MAX_SIGNED_URL_EXPIRY) > 0) {
            throw new GcsConnectorException(where
                    + "signed-url-expiry must be at most 7 days (the limit of V4 signatures), was " + signedUrlExpiry);
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "socket-timeout", socketTimeout);
        checkPositive(where, "copy-timeout", copyTimeout);
        checkPositive(where, "retry-delay", retryDelay);
        if (maxTries < 1 || maxTries > 10) {
            throw new GcsConnectorException(where + "max-tries must be between 1 and 10, was " + maxTries);
        }
    }

    /** Logs, once per store at startup, that {@code allow-insecure-http} lets credentials travel in clear text. */
    void warnAboutInsecureHttp(String storeName) {
        if (!allowInsecureHttp) {
            return;
        }
        for (String[] endpointProperty : new String[][] {{"endpoint", endpoint}, {"public-endpoint", publicEndpoint}}) {
            String value = endpointProperty[1];
            if (value == null) {
                continue;
            }
            URI uri = URI.create(value);
            if ("http".equalsIgnoreCase(uri.getScheme()) && !isLoopback(uri.getHost())) {
                LOG.warn(
                        "Google Cloud Storage store '{}': allow-insecure-http is set and {} {} uses plain http for a"
                                + " host that is not a loopback address; credentials and signed URLs travel in clear text",
                        storeName,
                        endpointProperty[0],
                        value);
            }
        }
    }

    /** Plain http is only for loopback addresses (emulators) unless {@code allow-insecure-http} is set. */
    private void checkTransport(String where) {
        if (allowInsecureHttp) {
            return;
        }
        refuseCleartext(where, "endpoint", endpoint);
        refuseCleartext(where, "public-endpoint", publicEndpoint);
    }

    private static void refuseCleartext(String where, String property, String value) {
        if (value == null) {
            return;
        }
        URI uri = URI.create(value);
        if ("http".equalsIgnoreCase(uri.getScheme()) && !isLoopback(uri.getHost())) {
            throw new GcsConnectorException(where + property + " " + value
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and signed URLs would travel in clear text)");
        }
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.toLowerCase(Locale.ROOT).endsWith(".localhost")
                || h.equals("::1")
                || h.matches("127(\\.\\d{1,3}){3}");
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new GcsConnectorException(where + property + " must be a positive duration, was " + value);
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
            if (!uri.getScheme().equalsIgnoreCase("http") && !uri.getScheme().equalsIgnoreCase("https")) {
                throw new IllegalArgumentException("the scheme must be http or https");
            }
        } catch (IllegalArgumentException e) {
            throw new GcsConnectorException(
                    where + property + " is not a valid URL: " + value + " (" + e.getMessage() + ")", e);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        String credentials = credentialsFile != null
                ? "credentials-file"
                : credentialsJson != null
                        ? "credentials-json"
                        : anonymous ? "anonymous" : "application-default-credentials";
        if (signingCredentialsFile != null || signingCredentialsJson != null) {
            credentials += "+signing-credentials";
        }
        return "GcsStoreConfig[endpoint=" + endpoint + ", project=" + projectId + ", bucket=" + bucket
                + ", credentials=" + credentials + "]";
    }
}
