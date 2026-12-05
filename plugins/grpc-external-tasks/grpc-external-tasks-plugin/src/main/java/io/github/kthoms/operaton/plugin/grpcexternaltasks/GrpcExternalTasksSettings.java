/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The validated configuration of the gRPC server.
 *
 * @param host address the server binds to; the default is the loopback address
 * @param port TCP port; {@code 0} picks a free port ({@link GrpcExternalTasksPlugin#getPort()})
 * @param tls server certificate and client certificate verification; {@link Tls#NONE} for plaintext
 * @param bearerTokens bearer token by engine user id; each token is at least {@value #MIN_TOKEN_LENGTH}
 *     characters and belongs to one user
 * @param clientCertificateAuthentication authenticate the caller as the user named by the common name
 *     (CN) of its client certificate; needs {@code tls.clientAuth} other than NONE
 * @param allowAnonymous accept calls without credentials; they run without an authenticated user, so the
 *     engine's authorization does not apply to them
 * @param allowWithoutAuthorization start on an engine with authorization disabled
 * @param allowInsecureTransport accept plaintext on a non-loopback address (TLS ends in front of the server)
 * @param maxInboundMessageBytes largest message the server accepts; larger ones fail with
 *     RESOURCE_EXHAUSTED
 * @param maxTasksPerRequest largest {@code max_tasks} of a fetch request
 * @param maxPendingRequests fetch requests that may wait for tasks, all streams together
 * @param maxPendingRequestsPerStream fetch requests that may wait for tasks on one stream
 * @param maxLockDurationMillis largest lock duration of a topic or lock extension
 * @param maxBinaryVariableBytes largest content {@code GetBinaryVariable} returns; larger content fails
 *     with RESOURCE_EXHAUSTED
 * @param pollIntervalMillis how often pending requests look for tasks that no signal announced (a lock that
 *     expired, a retry timeout that elapsed)
 * @param workerThreads threads that run the engine calls of the server, and as many that fetch for pending
 *     requests
 * @param shutdownTimeoutMillis how long stopping waits for calls in progress
 * @param allowedObjectTypes class names an OBJECT variable may be set with; empty rejects OBJECT input.
 *     Java serialization is never accepted
 */
public record GrpcExternalTasksSettings(
        String host,
        int port,
        Tls tls,
        Map<String, String> bearerTokens,
        boolean clientCertificateAuthentication,
        boolean allowAnonymous,
        boolean allowWithoutAuthorization,
        boolean allowInsecureTransport,
        int maxInboundMessageBytes,
        int maxTasksPerRequest,
        int maxPendingRequests,
        int maxPendingRequestsPerStream,
        long maxLockDurationMillis,
        int maxBinaryVariableBytes,
        long pollIntervalMillis,
        int workerThreads,
        long shutdownTimeoutMillis,
        Set<String> allowedObjectTypes) {

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 9090;
    public static final int MIN_TOKEN_LENGTH = 16;
    public static final int DEFAULT_MAX_INBOUND_MESSAGE_BYTES = 4 * 1024 * 1024;
    public static final int DEFAULT_MAX_TASKS_PER_REQUEST = 100;
    public static final int DEFAULT_MAX_PENDING_REQUESTS = 1000;
    public static final int DEFAULT_MAX_PENDING_REQUESTS_PER_STREAM = 8;
    public static final long DEFAULT_MAX_LOCK_DURATION_MILLIS = 24L * 60 * 60 * 1000;
    public static final int DEFAULT_MAX_BINARY_VARIABLE_BYTES = 4 * 1024 * 1024;
    public static final long DEFAULT_POLL_INTERVAL_MILLIS = 5000;
    public static final int DEFAULT_WORKER_THREADS = 8;
    public static final long DEFAULT_SHUTDOWN_TIMEOUT_MILLIS = 10_000;

    /** Largest value of any limit that is a count; keeps the thread and queue sizes sane. */
    public static final int MAX_COUNT = 100_000;

    /** The client certificate policy of the server. */
    public enum ClientAuth {
        /** No client certificate is requested. */
        NONE,
        /** A client certificate is requested; a connection without one is accepted. */
        OPTIONAL,
        /** A verified client certificate is required to connect. */
        REQUIRE;

        /** Parses {@code none}, {@code optional} or {@code require}, in any case. */
        public static ClientAuth parse(String value) {
            if (value == null) {
                throw new IllegalArgumentException("tls.clientAuth must be none, optional or require but is null");
            }
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "tls.clientAuth must be none, optional or require but is '" + value + "'", e);
            }
        }
    }

    /**
     * TLS material; all paths are files readable by the engine's JVM.
     *
     * @param keyStore key store with the server certificate and its private key; {@code null} switches TLS off
     * @param keyStorePassword its password (also the key password)
     * @param storeType type of the key store and the trust store, {@code PKCS12} by default
     * @param trustStore trust store with the CA certificates that sign client certificates
     * @param trustStorePassword its password
     * @param caCertificate PEM file with the CA certificate(s) that sign client certificates; alternative to
     *     {@code trustStore}
     * @param clientAuth whether and how clients present a certificate; a policy other than NONE needs
     *     {@code trustStore} or {@code caCertificate}, because the JVM's default trust would accept every
     *     certificate of a public CA
     */
    public record Tls(
            String keyStore,
            String keyStorePassword,
            String storeType,
            String trustStore,
            String trustStorePassword,
            String caCertificate,
            ClientAuth clientAuth) {

        public static final Tls NONE = new Tls(null, null, "PKCS12", null, null, null, ClientAuth.NONE);

        public Tls {
            storeType = storeType == null || storeType.isBlank() ? "PKCS12" : storeType;
            clientAuth = clientAuth == null ? ClientAuth.NONE : clientAuth;
            if (keyStore == null) {
                if (trustStore != null || caCertificate != null || clientAuth != ClientAuth.NONE) {
                    throw new IllegalArgumentException(
                            "tls.trustStore, tls.caCertificate and tls.clientAuth need tls.keyStore (the server certificate)");
                }
            } else if (keyStore.isBlank()) {
                throw new IllegalArgumentException("tls.keyStore must not be blank");
            }
            if (trustStore != null && caCertificate != null) {
                throw new IllegalArgumentException("tls: set either trustStore or caCertificate, not both");
            }
            if (clientAuth != ClientAuth.NONE && trustStore == null && caCertificate == null) {
                throw new IllegalArgumentException(
                        "tls.clientAuth " + clientAuth.name().toLowerCase(Locale.ROOT)
                                + " needs tls.trustStore or tls.caCertificate: the JVM's default trust would accept"
                                + " a client certificate of any public CA");
            }
        }

        /** Whether the server speaks TLS. */
        public boolean enabled() {
            return keyStore != null;
        }

        @Override
        public String toString() {
            return "Tls[keyStore=%s, storeType=%s, trustStore=%s, caCertificate=%s, clientAuth=%s]"
                    .formatted(keyStore, storeType, trustStore, caCertificate, clientAuth);
        }
    }

    public GrpcExternalTasksSettings {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port must be between 0 and 65535 but is " + port);
        }
        tls = tls == null ? Tls.NONE : tls;
        bearerTokens = validatedTokens(bearerTokens);
        if (clientCertificateAuthentication && tls.clientAuth() == ClientAuth.NONE) {
            throw new IllegalArgumentException(
                    "clientCertificateAuthentication needs tls.clientAuth optional or require");
        }
        positive("maxInboundMessageBytes", maxInboundMessageBytes);
        bounded("maxTasksPerRequest", maxTasksPerRequest);
        bounded("maxPendingRequests", maxPendingRequests);
        bounded("maxPendingRequestsPerStream", maxPendingRequestsPerStream);
        if (maxPendingRequestsPerStream > maxPendingRequests) {
            throw new IllegalArgumentException("maxPendingRequestsPerStream (" + maxPendingRequestsPerStream
                    + ") must not be larger than maxPendingRequests (" + maxPendingRequests + ")");
        }
        positive("maxLockDurationMillis", maxLockDurationMillis);
        positive("maxBinaryVariableBytes", maxBinaryVariableBytes);
        if (pollIntervalMillis < 100) {
            throw new IllegalArgumentException("pollIntervalMillis must be at least 100 but is " + pollIntervalMillis);
        }
        bounded("workerThreads", workerThreads);
        positive("shutdownTimeoutMillis", shutdownTimeoutMillis);
        allowedObjectTypes = Set.copyOf(allowedObjectTypes == null ? Set.of() : allowedObjectTypes);
        if (!tls.enabled() && !allowInsecureTransport && !isLoopback(host)) {
            throw new IllegalArgumentException("host '" + host + "' is not a loopback address and TLS is off:"
                    + " credentials and variables would cross the network in clear text. Configure tls.keyStore,"
                    + " bind to 127.0.0.1, or set allowInsecureTransport=true if TLS ends in front of the server.");
        }
    }

    /** The defaults: loopback, port 9090, no TLS, no authentication configured. */
    public static GrpcExternalTasksSettings defaults() {
        return new GrpcExternalTasksSettings(
                DEFAULT_HOST,
                DEFAULT_PORT,
                Tls.NONE,
                Map.of(),
                false,
                false,
                false,
                false,
                DEFAULT_MAX_INBOUND_MESSAGE_BYTES,
                DEFAULT_MAX_TASKS_PER_REQUEST,
                DEFAULT_MAX_PENDING_REQUESTS,
                DEFAULT_MAX_PENDING_REQUESTS_PER_STREAM,
                DEFAULT_MAX_LOCK_DURATION_MILLIS,
                DEFAULT_MAX_BINARY_VARIABLE_BYTES,
                DEFAULT_POLL_INTERVAL_MILLIS,
                DEFAULT_WORKER_THREADS,
                DEFAULT_SHUTDOWN_TIMEOUT_MILLIS,
                Set.of());
    }

    private static Map<String, String> validatedTokens(Map<String, String> tokens) {
        Map<String, String> result = new LinkedHashMap<>();
        Set<String> seen = new java.util.HashSet<>();
        if (tokens != null) {
            for (Map.Entry<String, String> entry : tokens.entrySet()) {
                String user = entry.getKey();
                String token = entry.getValue();
                if (user == null || user.isBlank()) {
                    throw new IllegalArgumentException("a bearer token is configured for a blank user id");
                }
                if (token == null || token.length() < MIN_TOKEN_LENGTH) {
                    throw new IllegalArgumentException("the bearer token of user '" + user + "' must have at least "
                            + MIN_TOKEN_LENGTH + " characters");
                }
                if (!token.equals(token.strip())) {
                    throw new IllegalArgumentException(
                            "the bearer token of user '" + user
                                    + "' starts or ends with whitespace (a presented token is trimmed, so it could never match)");
                }
                if (!seen.add(token)) {
                    throw new IllegalArgumentException(
                            "two users share one bearer token (the second is '" + user + "')");
                }
                result.put(user, token);
            }
        }
        return Map.copyOf(result);
    }

    private static void positive(String name, long value) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be at least 1 but is " + value);
        }
    }

    private static void bounded(String name, int value) {
        if (value < 1 || value > MAX_COUNT) {
            throw new IllegalArgumentException(name + " must be between 1 and " + MAX_COUNT + " but is " + value);
        }
    }

    private static boolean isLoopback(String host) {
        try {
            return InetAddress.getByName(host).isLoopbackAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("host '" + host + "' cannot be resolved", e);
        }
    }

    @Override
    public String toString() {
        // never prints the tokens or the passwords
        return "GrpcExternalTasksSettings[host=%s, port=%d, tls=%s, bearerTokenUsers=%s, clientCertificateAuthentication=%s,"
                        .formatted(host, port, tls, bearerTokens.keySet(), clientCertificateAuthentication)
                + " allowAnonymous=%s, allowWithoutAuthorization=%s, allowInsecureTransport=%s]"
                        .formatted(allowAnonymous, allowWithoutAuthorization, allowInsecureTransport);
    }
}
