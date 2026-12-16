/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named connection to the Lambda service (one account and region, or an
 * endpoint such as LocalStack). A plain mutable bean so it binds from Spring Boot properties, XML
 * or code; {@link LambdaRegistry} validates it at startup. The credentials never appear in
 * {@link #toString()}.
 *
 * <p>Credentials: when neither {@code accessKey} nor {@code profile} is set, the AWS default
 * provider chain is used (environment, system properties, shared profile, container and instance
 * credentials, web identity; the {@code sts}, {@code sso} and {@code ssooidc} SDK modules that
 * web identity, profiles with {@code role_arn} and SSO profiles need are dependencies of this
 * connector).
 */
public class LambdaConfig {

    /** Request limit of a synchronous invocation: 6 MB, where the Lambda documentation counts 1 MB as 1,024 KB. */
    public static final long SYNC_PAYLOAD_LIMIT_BYTES = 6L * 1024 * 1024;

    /** Request limit of an asynchronous invocation: 1 MB (256 KB before the 2025 increase). */
    public static final long ASYNC_PAYLOAD_LIMIT_BYTES = 1024L * 1024;

    /**
     * Default of {@link #getSocketTimeout()}: 4 minutes, so that one attempt (with the default
     * connect timeout) stays below the job executor's default lock time of 5 minutes.
     */
    public static final Duration DEFAULT_SOCKET_TIMEOUT = Duration.ofMinutes(4);

    private static final Logger LOG = LoggerFactory.getLogger(LambdaConfig.class);

    private String endpoint;
    private String region;
    private String accessKey;
    private String secretKey;
    private String sessionToken;
    private String profile;
    private long maxSyncPayloadBytes = SYNC_PAYLOAD_LIMIT_BYTES;
    private long maxAsyncPayloadBytes = ASYNC_PAYLOAD_LIMIT_BYTES;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration socketTimeout = DEFAULT_SOCKET_TIMEOUT;
    private int maxAttempts = 1;
    private List<String> allowedFunctions = new ArrayList<>();
    private boolean allowInsecureHttp;

    /** Endpoint override (LocalStack and other emulators); unset for AWS. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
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

    /** Largest request payload of a synchronous call, in bytes; 1 to {@link #SYNC_PAYLOAD_LIMIT_BYTES}. */
    public long getMaxSyncPayloadBytes() {
        return maxSyncPayloadBytes;
    }

    public void setMaxSyncPayloadBytes(long maxSyncPayloadBytes) {
        this.maxSyncPayloadBytes = maxSyncPayloadBytes;
    }

    /** Largest request payload of an asynchronous call, in bytes; 1 to {@link #ASYNC_PAYLOAD_LIMIT_BYTES}. */
    public long getMaxAsyncPayloadBytes() {
        return maxAsyncPayloadBytes;
    }

    public void setMaxAsyncPayloadBytes(long maxAsyncPayloadBytes) {
        this.maxAsyncPayloadBytes = maxAsyncPayloadBytes;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /**
     * How long a call waits for the response (an idle read timeout, which for a synchronous Lambda
     * call is the whole wait). Keep {@code connectTimeout + socketTimeout} times {@code maxAttempts}
     * below the job executor's lock time, else another node can run the job, and so the function,
     * again while the first call is still waiting; a startup WARN names a connection that exceeds it.
     */
    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /**
     * Attempts per call including the first. The default 1 means no automatic retry: the SDK would
     * otherwise repeat an invocation after a throttle, a 5xx or a read timeout, running the function twice.
     */
    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    /**
     * Functions the connection may invoke, as names, partial or full ARNs, compared exactly after a
     * trailing {@code :qualifier} is removed. Empty (the default) allows every function the IAM
     * identity may invoke.
     */
    public List<String> getAllowedFunctions() {
        return allowedFunctions;
    }

    public void setAllowedFunctions(List<String> allowedFunctions) {
        this.allowedFunctions = allowedFunctions == null ? new ArrayList<>() : new ArrayList<>(allowedFunctions);
    }

    /**
     * The longest time one call can hold a job: every attempt may need the connect and the socket
     * timeout. The connection enforces it as the SDK's {@code apiCallTimeout}, which covers the whole
     * call including the backoff between attempts and the wait for a pooled connection, so a call
     * fails with a timeout instead of outliving this duration.
     */
    public Duration worstCaseCall() {
        return connectTimeout.plus(socketTimeout).multipliedBy(maxAttempts);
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

    /** Checks the configuration; throws {@link LambdaConnectorException} naming the connection and the problem. */
    void validate(String name) {
        String where = "Lambda connection '" + name + "': ";
        if (endpoint != null) {
            try {
                URI uri = URI.create(endpoint);
                if (uri.getScheme() == null || uri.getHost() == null) {
                    throw new IllegalArgumentException("scheme and host are required");
                }
            } catch (IllegalArgumentException e) {
                throw new LambdaConnectorException(where + "endpoint is not a valid URL: " + endpoint, e);
            }
            checkTransport(where, "endpoint", endpoint);
        }
        if ((accessKey == null) != (secretKey == null)) {
            throw new LambdaConnectorException(where + "access-key and secret-key must be set together");
        }
        if (sessionToken != null && accessKey == null) {
            throw new LambdaConnectorException(where + "session-token requires access-key and secret-key");
        }
        if (accessKey != null && profile != null) {
            throw new LambdaConnectorException(where + "access-key and profile are mutually exclusive");
        }
        checkBytes(where, "max-sync-payload-bytes", maxSyncPayloadBytes, SYNC_PAYLOAD_LIMIT_BYTES);
        checkBytes(where, "max-async-payload-bytes", maxAsyncPayloadBytes, ASYNC_PAYLOAD_LIMIT_BYTES);
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "socket-timeout", socketTimeout);
        for (String allowed : allowedFunctions) {
            if (allowed == null || allowed.isBlank()) {
                throw new LambdaConnectorException(where + "allowed-functions must not contain a blank entry");
            }
        }
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new LambdaConnectorException(where + "max-attempts must be between 1 and 10, was " + maxAttempts);
        }
    }

    private static void checkBytes(String where, String property, long value, long ceiling) {
        if (value <= 0 || value > ceiling) {
            throw new LambdaConnectorException(
                    where + property + " must be between 1 and " + ceiling + " (the Lambda limit), was " + value);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new LambdaConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "LambdaConfig[endpoint=" + endpoint + ", region=" + region + ", profile=" + profile + ", credentials="
                + (accessKey != null ? "static" : "provider-chain") + ", allowedFunctions=" + allowedFunctions + "]";
    }

    /**
     * Only {@code http} and {@code https}; plain {@code http} only to a loopback host unless
     * {@code allow-insecure-http} is set, which logs a warning.
     */
    private void checkTransport(String where, String property, String value) {
        URI uri = URI.create(value);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new LambdaConnectorException(
                    where + property + " must use http or https, was scheme '" + uri.getScheme() + "'");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new LambdaConnectorException(where + property + " (host " + uri.getHost() + ")"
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
    LambdaConfig copy() {
        LambdaConfig copy = new LambdaConfig();
        copy.endpoint = endpoint;
        copy.region = region;
        copy.accessKey = accessKey;
        copy.secretKey = secretKey;
        copy.sessionToken = sessionToken;
        copy.profile = profile;
        copy.maxSyncPayloadBytes = maxSyncPayloadBytes;
        copy.maxAsyncPayloadBytes = maxAsyncPayloadBytes;
        copy.connectTimeout = connectTimeout;
        copy.socketTimeout = socketTimeout;
        copy.maxAttempts = maxAttempts;
        copy.allowedFunctions = new ArrayList<>(allowedFunctions);
        copy.allowInsecureHttp = allowInsecureHttp;
        return copy;
    }
}
