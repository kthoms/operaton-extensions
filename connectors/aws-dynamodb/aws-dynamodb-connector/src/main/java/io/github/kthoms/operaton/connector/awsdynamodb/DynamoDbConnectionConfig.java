/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.regions.providers.DefaultAwsRegionProviderChain;

/**
 * Configuration of one named DynamoDB connection (a region of AWS, or a DynamoDB-compatible endpoint such as
 * LocalStack or DynamoDB Local). A plain mutable bean so it binds from Spring Boot properties, XML or code;
 * {@link DynamoDbConnectionRegistry} validates it at startup and never mutates it afterwards. The credentials
 * never appear in {@link #toString()}.
 *
 * <p>Credentials: when neither {@code accessKey} nor {@code profile} is set, the AWS default provider chain is
 * used (environment, system properties, shared profile, container and instance credentials, web identity).
 */
public class DynamoDbConnectionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(DynamoDbConnectionConfig.class);

    /** Default for the number of items a query returns at most: 100. */
    public static final int DEFAULT_MAX_ITEMS = 100;

    /** The largest number of items a query may return, as default or per call. */
    public static final int MAX_ITEMS_CEILING = 10_000;

    /** Default for the largest amount of item data a query reads: 4 MiB. */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 4L * 1024 * 1024;

    /** The largest configurable limit of item data a query reads: 64 MiB. */
    public static final long MAX_RESPONSE_BYTES_CEILING = 64L * 1024 * 1024;

    private String endpoint;
    private String region;
    private boolean allowInsecureHttp;
    private String accessKey;
    private String secretKey;
    private String sessionToken;
    private String profile;
    private int maxItems = DEFAULT_MAX_ITEMS;
    private long maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration socketTimeout = Duration.ofSeconds(30);
    private Duration callTimeout = Duration.ofSeconds(60);

    /** Endpoint override for DynamoDB-compatible services (LocalStack, DynamoDB Local); unset for AWS. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /**
     * Allows a plain {@code http} endpoint on a host that is not a loopback address. Off by default: the requests
     * (signed, but with the item data in clear text) would cross the network unencrypted. Logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** AWS region; defaults to {@code us-east-1} with an endpoint override, else the AWS chain. */
    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = blankToNull(region);
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = blankToNull(accessKey);
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = blankToNull(secretKey);
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = blankToNull(sessionToken);
    }

    /** Named profile of the shared AWS credentials/config files. */
    public String getProfile() {
        return profile;
    }

    public void setProfile(String profile) {
        this.profile = blankToNull(profile);
    }

    /** Most items {@code aws-dynamodb-query} returns when the call sets no {@code maxItems}; 1 to 10000. */
    public int getMaxItems() {
        return maxItems;
    }

    public void setMaxItems(int maxItems) {
        this.maxItems = maxItems;
    }

    /**
     * Most item data {@code aws-dynamodb-query} reads in one call, in bytes (an estimate of the item sizes);
     * a query that reads more fails.
     */
    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /** Time to establish a connection. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time to wait for data on an open connection; bounds the read of the answer. */
    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /**
     * Deadline of one whole call: all attempts of the SDK's retries, or all pages of a query, including reading
     * the answers.
     */
    public Duration getCallTimeout() {
        return callTimeout;
    }

    public void setCallTimeout(Duration callTimeout) {
        this.callTimeout = callTimeout;
    }

    /** Checks the configuration; throws {@link DynamoDbConnectorException} naming the connection and the problem. */
    void validate(String connectionName) {
        String where = "DynamoDB connection '" + connectionName + "': ";
        checkEndpoint(where);
        if ((accessKey == null) != (secretKey == null)) {
            throw new DynamoDbConnectorException(where + "access-key and secret-key must be set together");
        }
        if (sessionToken != null && accessKey == null) {
            throw new DynamoDbConnectorException(where + "session-token requires access-key and secret-key");
        }
        if (accessKey != null && profile != null) {
            throw new DynamoDbConnectorException(where + "access-key and profile are mutually exclusive");
        }
        if (maxItems < 1 || maxItems > MAX_ITEMS_CEILING) {
            throw new DynamoDbConnectorException(
                    where + "max-items must be between 1 and " + MAX_ITEMS_CEILING + ", was " + maxItems);
        }
        if (maxResponseBytes < 1 || maxResponseBytes > MAX_RESPONSE_BYTES_CEILING) {
            throw new DynamoDbConnectorException(where + "max-response-bytes must be between 1 and "
                    + MAX_RESPONSE_BYTES_CEILING + ", was " + maxResponseBytes);
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "socket-timeout", socketTimeout);
        checkPositive(where, "call-timeout", callTimeout);
        if (callTimeout.compareTo(socketTimeout) < 0) {
            throw new DynamoDbConnectorException(where + "call-timeout (" + callTimeout
                    + ") must not be shorter than socket-timeout (" + socketTimeout + ")");
        }
        if (region == null && endpoint == null) {
            try {
                DefaultAwsRegionProviderChain.builder().build().getRegion();
            } catch (SdkClientException e) {
                throw new DynamoDbConnectorException(
                        where + "no region: set 'region' or provide one through the AWS region provider chain", e);
            }
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new DynamoDbConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private void checkEndpoint(String where) {
        if (endpoint == null) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            throw new DynamoDbConnectorException(where + "endpoint is not a valid URL: " + endpoint, e);
        }
        if (uri.getScheme() == null || uri.getHost() == null) {
            throw new DynamoDbConnectorException(where + "endpoint is not a valid URL: " + endpoint);
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new DynamoDbConnectorException(
                    where + "endpoint must use http or https, was '" + scheme + "': " + endpoint);
        }
        if (scheme.equals("http") && !isLoopback(uri.getHost())) {
            if (!allowInsecureHttp) {
                throw new DynamoDbConnectorException(where + "endpoint " + endpoint
                        + " is plain http to a host that is not a loopback address: use https, or set"
                        + " allow-insecure-http=true to accept unencrypted transport");
            }
            LOG.warn("{}allow-insecure-http is set: requests to {} are sent without TLS", where, endpoint);
        }
    }

    private static boolean isLoopback(String host) {
        String bare = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (bare.equalsIgnoreCase("localhost") || bare.toLowerCase(Locale.ROOT).endsWith(".localhost")) {
            return true;
        }
        // literal IP addresses only: a host name is never resolved here
        if (!bare.matches("[0-9.]+") && !bare.contains(":")) {
            return false;
        }
        try {
            return InetAddress.getByName(bare).isLoopbackAddress();
        } catch (UnknownHostException e) {
            throw new DynamoDbConnectorException("Cannot interpret the host '" + host + "' of the endpoint", e);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "DynamoDbConnectionConfig[endpoint=" + endpoint + ", region=" + region + ", profile=" + profile
                + ", credentials=" + (accessKey != null ? "static" : "provider-chain") + "]";
    }

    /**
     * A copy of every setting. The registry validates and keeps a copy, so a later change of the bound bean (a
     * property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    DynamoDbConnectionConfig copy() {
        DynamoDbConnectionConfig copy = new DynamoDbConnectionConfig();
        copy.endpoint = endpoint;
        copy.region = region;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.accessKey = accessKey;
        copy.secretKey = secretKey;
        copy.sessionToken = sessionToken;
        copy.profile = profile;
        copy.maxItems = maxItems;
        copy.maxResponseBytes = maxResponseBytes;
        copy.connectTimeout = connectTimeout;
        copy.socketTimeout = socketTimeout;
        copy.callTimeout = callTimeout;
        return copy;
    }
}
