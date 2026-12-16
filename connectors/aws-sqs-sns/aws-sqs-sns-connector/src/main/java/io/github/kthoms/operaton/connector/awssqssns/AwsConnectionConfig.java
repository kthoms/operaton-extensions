/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named AWS connection: the region, an optional endpoint override (LocalStack, ElasticMQ, a VPC
 * endpoint) and the credentials, used for both SQS and SNS. A plain mutable bean so it binds from Spring Boot
 * properties, XML or code; {@link AwsConnectionRegistry} validates it at startup and never mutates it afterwards. The
 * credentials never appear in {@link #toString()}.
 *
 * <p>Credentials: when neither {@code accessKey} nor {@code profile} is set, the AWS default provider chain is used
 * (environment, system properties, shared profile, container and instance credentials, web identity). Credentials are
 * never accepted per call.
 */
public class AwsConnectionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(AwsConnectionConfig.class);

    private String endpoint;
    private String region;
    private String accessKey;
    private String secretKey;
    private String sessionToken;
    private String profile;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration socketTimeout = Duration.ofSeconds(60);
    private int maxConnections = 50;
    private boolean allowInsecureHttp;

    /** Endpoint override for SQS and SNS (LocalStack, ElasticMQ, a VPC endpoint); unset for AWS. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /** AWS region; defaults to {@code us-east-1} with an endpoint override, else the AWS default region chain. */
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

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Read timeout of one HTTP call; must exceed the long-poll wait time of the subscriptions on this connection. */
    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /** Size of the HTTP connection pool shared by SQS and SNS; at least the sum of the subscriptions' concurrency. */
    public int getMaxConnections() {
        return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
        this.maxConnections = maxConnections;
    }

    /**
     * Allows {@code http://} endpoints that are not loopback addresses (SEC-3). Off by default: with it off, the
     * credentials and signed requests never travel in clear text to another host, and only {@code http} and
     * {@code https} endpoints are accepted. Setting it logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Checks the configuration; throws {@link AwsSqsSnsException} naming the connection and the problem. */
    void validate(String connectionName) {
        String where = "AWS connection '" + connectionName + "': ";
        if (endpoint != null) {
            try {
                URI uri = URI.create(endpoint);
                if (uri.getScheme() == null || uri.getHost() == null) {
                    throw new IllegalArgumentException("scheme and host are required");
                }
            } catch (IllegalArgumentException e) {
                throw new AwsSqsSnsException(where + "endpoint is not a valid URL: " + endpoint, e);
            }
            checkTransport(where, "endpoint", endpoint);
        }
        if ((accessKey == null) != (secretKey == null)) {
            throw new AwsSqsSnsException(where + "access-key and secret-key must be set together");
        }
        if (sessionToken != null && accessKey == null) {
            throw new AwsSqsSnsException(where + "session-token requires access-key and secret-key");
        }
        if (accessKey != null && profile != null) {
            throw new AwsSqsSnsException(where + "access-key and profile are mutually exclusive");
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "socket-timeout", socketTimeout);
        if (maxConnections < 1) {
            throw new AwsSqsSnsException(where + "max-connections must be at least 1, was " + maxConnections);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new AwsSqsSnsException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "AwsConnectionConfig[endpoint=" + endpoint + ", region=" + region + ", profile=" + profile
                + ", credentials=" + (accessKey != null ? "static" : "provider-chain") + "]";
    }

    /**
     * Only {@code http} and {@code https}; plain {@code http} only to a loopback host unless
     * {@code allow-insecure-http} is set, which logs a warning.
     */
    private void checkTransport(String where, String property, String value) {
        URI uri = URI.create(value);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new AwsSqsSnsException(
                    where + property + " must use http or https, was scheme '" + uri.getScheme() + "'");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new AwsSqsSnsException(where + property + " (host " + uri.getHost() + ")"
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and signed requests would travel in clear text)");
        }
        LOG.warn(
                "{}{} uses plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and signed requests travel in clear text",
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
    AwsConnectionConfig copy() {
        AwsConnectionConfig copy = new AwsConnectionConfig();
        copy.endpoint = endpoint;
        copy.region = region;
        copy.accessKey = accessKey;
        copy.secretKey = secretKey;
        copy.sessionToken = sessionToken;
        copy.profile = profile;
        copy.connectTimeout = connectTimeout;
        copy.socketTimeout = socketTimeout;
        copy.maxConnections = maxConnections;
        copy.allowInsecureHttp = allowInsecureHttp;
        return copy;
    }
}
