/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.spring;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.grpc-external-tasks.*}. */
@ConfigurationProperties(prefix = GrpcExternalTasksProperties.PREFIX)
public class GrpcExternalTasksProperties {

    public static final String PREFIX = "operaton.extensions.plugin.grpc-external-tasks";

    /** Switches the whole plugin off. */
    private boolean enabled = true;

    /** Address the gRPC server binds to. */
    private String host = GrpcExternalTasksSettings.DEFAULT_HOST;

    /** TCP port of the gRPC server; 0 picks a free port. */
    private int port = GrpcExternalTasksSettings.DEFAULT_PORT;

    /** Starts the Netty server with the engine; false leaves it to the application (plugin.start() or its own server). */
    private boolean autoStart = true;

    private final Tls tls = new Tls();

    /**
     * Bearer token by engine user id; every token has at least 16 characters and belongs to one user. Calls with
     * {@code authorization: Bearer <token>} run as that user.
     */
    private Map<String, String> bearerTokens = new LinkedHashMap<>();

    /** Authenticates callers as the engine user named by the CN of their client certificate (needs tls.client-auth). */
    private boolean clientCertificateAuthentication;

    /** Accepts calls without credentials; they run without authorization checks (full access). */
    private boolean allowAnonymous;

    /** Starts although the engine has authorization disabled; every authenticated user can then do everything. */
    private boolean allowWithoutAuthorization;

    /** Accepts plaintext on a non-loopback address (TLS ends in front of the server). */
    private boolean allowInsecureTransport;

    /** Largest accepted message, bytes. */
    private int maxInboundMessageBytes = GrpcExternalTasksSettings.DEFAULT_MAX_INBOUND_MESSAGE_BYTES;

    /** Largest max_tasks of a fetch request. */
    private int maxTasksPerRequest = GrpcExternalTasksSettings.DEFAULT_MAX_TASKS_PER_REQUEST;

    /** Fetch requests that may wait for tasks, all streams together. */
    private int maxPendingRequests = GrpcExternalTasksSettings.DEFAULT_MAX_PENDING_REQUESTS;

    /** Fetch requests that may wait for tasks on one stream. */
    private int maxPendingRequestsPerStream = GrpcExternalTasksSettings.DEFAULT_MAX_PENDING_REQUESTS_PER_STREAM;

    /** Largest lock duration of a topic or a lock extension, milliseconds. */
    private long maxLockDurationMillis = GrpcExternalTasksSettings.DEFAULT_MAX_LOCK_DURATION_MILLIS;

    /** Largest content GetBinaryVariable returns, bytes. */
    private int maxBinaryVariableBytes = GrpcExternalTasksSettings.DEFAULT_MAX_BINARY_VARIABLE_BYTES;

    /** How often waiting requests look for tasks that no signal announced, milliseconds (at least 100). */
    private long pollIntervalMillis = GrpcExternalTasksSettings.DEFAULT_POLL_INTERVAL_MILLIS;

    /** Threads for engine calls, and as many for waiting fetch requests. */
    private int workerThreads = GrpcExternalTasksSettings.DEFAULT_WORKER_THREADS;

    /** How long stopping waits for calls in progress, milliseconds. */
    private long shutdownTimeoutMillis = GrpcExternalTasksSettings.DEFAULT_SHUTDOWN_TIMEOUT_MILLIS;

    /** Class names an OBJECT variable may be set with. Empty (default) rejects OBJECT input; Java serialization is never accepted. */
    private Set<String> allowedObjectTypes = new LinkedHashSet<>();

    public static class Tls {

        /** Key store file with the server certificate; setting it switches TLS on. */
        private String keyStore;

        /** Password of the key store. */
        private String keyStorePassword;

        /** Type of the key store and the trust store. */
        private String storeType = "PKCS12";

        /** Trust store file with the CA certificates that sign client certificates (mutual TLS). */
        private String trustStore;

        /** Password of the trust store. */
        private String trustStorePassword;

        /** PEM file with the CA certificate(s) that sign client certificates; alternative to trust-store. */
        private String caCertificate;

        /** none, optional or require: whether clients present a certificate. */
        private String clientAuth = "none";

        public String getKeyStore() {
            return keyStore;
        }

        public void setKeyStore(String keyStore) {
            this.keyStore = keyStore;
        }

        public String getKeyStorePassword() {
            return keyStorePassword;
        }

        public void setKeyStorePassword(String keyStorePassword) {
            this.keyStorePassword = keyStorePassword;
        }

        public String getStoreType() {
            return storeType;
        }

        public void setStoreType(String storeType) {
            this.storeType = storeType;
        }

        public String getTrustStore() {
            return trustStore;
        }

        public void setTrustStore(String trustStore) {
            this.trustStore = trustStore;
        }

        public String getTrustStorePassword() {
            return trustStorePassword;
        }

        public void setTrustStorePassword(String trustStorePassword) {
            this.trustStorePassword = trustStorePassword;
        }

        public String getCaCertificate() {
            return caCertificate;
        }

        public void setCaCertificate(String caCertificate) {
            this.caCertificate = caCertificate;
        }

        public String getClientAuth() {
            return clientAuth;
        }

        public void setClientAuth(String clientAuth) {
            this.clientAuth = clientAuth;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public boolean isAutoStart() {
        return autoStart;
    }

    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }

    public Tls getTls() {
        return tls;
    }

    public Map<String, String> getBearerTokens() {
        return bearerTokens;
    }

    public void setBearerTokens(Map<String, String> bearerTokens) {
        this.bearerTokens = bearerTokens;
    }

    public boolean isClientCertificateAuthentication() {
        return clientCertificateAuthentication;
    }

    public void setClientCertificateAuthentication(boolean clientCertificateAuthentication) {
        this.clientCertificateAuthentication = clientCertificateAuthentication;
    }

    public boolean isAllowAnonymous() {
        return allowAnonymous;
    }

    public void setAllowAnonymous(boolean allowAnonymous) {
        this.allowAnonymous = allowAnonymous;
    }

    public boolean isAllowWithoutAuthorization() {
        return allowWithoutAuthorization;
    }

    public void setAllowWithoutAuthorization(boolean allowWithoutAuthorization) {
        this.allowWithoutAuthorization = allowWithoutAuthorization;
    }

    public boolean isAllowInsecureTransport() {
        return allowInsecureTransport;
    }

    public void setAllowInsecureTransport(boolean allowInsecureTransport) {
        this.allowInsecureTransport = allowInsecureTransport;
    }

    public int getMaxInboundMessageBytes() {
        return maxInboundMessageBytes;
    }

    public void setMaxInboundMessageBytes(int maxInboundMessageBytes) {
        this.maxInboundMessageBytes = maxInboundMessageBytes;
    }

    public int getMaxTasksPerRequest() {
        return maxTasksPerRequest;
    }

    public void setMaxTasksPerRequest(int maxTasksPerRequest) {
        this.maxTasksPerRequest = maxTasksPerRequest;
    }

    public int getMaxPendingRequests() {
        return maxPendingRequests;
    }

    public void setMaxPendingRequests(int maxPendingRequests) {
        this.maxPendingRequests = maxPendingRequests;
    }

    public int getMaxPendingRequestsPerStream() {
        return maxPendingRequestsPerStream;
    }

    public void setMaxPendingRequestsPerStream(int maxPendingRequestsPerStream) {
        this.maxPendingRequestsPerStream = maxPendingRequestsPerStream;
    }

    public long getMaxLockDurationMillis() {
        return maxLockDurationMillis;
    }

    public void setMaxLockDurationMillis(long maxLockDurationMillis) {
        this.maxLockDurationMillis = maxLockDurationMillis;
    }

    public int getMaxBinaryVariableBytes() {
        return maxBinaryVariableBytes;
    }

    public void setMaxBinaryVariableBytes(int maxBinaryVariableBytes) {
        this.maxBinaryVariableBytes = maxBinaryVariableBytes;
    }

    public long getPollIntervalMillis() {
        return pollIntervalMillis;
    }

    public void setPollIntervalMillis(long pollIntervalMillis) {
        this.pollIntervalMillis = pollIntervalMillis;
    }

    public int getWorkerThreads() {
        return workerThreads;
    }

    public void setWorkerThreads(int workerThreads) {
        this.workerThreads = workerThreads;
    }

    public long getShutdownTimeoutMillis() {
        return shutdownTimeoutMillis;
    }

    public void setShutdownTimeoutMillis(long shutdownTimeoutMillis) {
        this.shutdownTimeoutMillis = shutdownTimeoutMillis;
    }

    public Set<String> getAllowedObjectTypes() {
        return allowedObjectTypes;
    }

    public void setAllowedObjectTypes(Set<String> allowedObjectTypes) {
        this.allowedObjectTypes = allowedObjectTypes;
    }
}
