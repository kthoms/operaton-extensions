/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named Google Cloud connection: the project, the credentials and, for the Pub/Sub emulator or a
 * regional endpoint, the endpoint. A plain mutable bean so it binds from Spring Boot properties, XML or code; {@link
 * GcpConnectionRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Credentials: with {@code emulatorHost} set, no credentials and a plain-text channel are used. Otherwise {@code
 * credentialsFile} (the path of a service-account JSON key) is used when set, else the Application Default
 * Credentials (environment variable {@code GOOGLE_APPLICATION_CREDENTIALS}, gcloud user credentials, workload
 * identity or the metadata server). Credentials are never accepted per call and never appear in {@link #toString()}
 * or in a log; only the path of the key file is named in error messages.
 */
public class GcpConnectionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(GcpConnectionConfig.class);

    /** The shortest publish timeout the Pub/Sub client accepts. */
    public static final Duration MIN_PUBLISH_TIMEOUT = Duration.ofSeconds(10);

    /** The default of {@link #getMaxQueuedMessagesPerKey()}. */
    public static final int DEFAULT_MAX_QUEUED_MESSAGES_PER_KEY = 1000;

    private String projectId;
    private String emulatorHost;
    private boolean allowInsecureHttp;
    private String credentialsFile;
    private String endpoint;
    private Duration publishTimeout = Duration.ofSeconds(30);
    private int maxQueuedMessagesPerKey = DEFAULT_MAX_QUEUED_MESSAGES_PER_KEY;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private String keyStore;
    private String keyStorePassword;
    private String keyStoreType = "PKCS12";

    /**
     * The project of topics and subscriptions that are given by their short name; defaults to the project of the
     * Application Default Credentials environment. Not needed when every topic and subscription is a full resource
     * name ({@code projects/<project>/topics/<topic>}).
     */
    public String getProjectId() {
        return projectId;
    }

    public void setProjectId(String projectId) {
        this.projectId = blankToNull(projectId);
    }

    /**
     * {@code host:port} of a Pub/Sub emulator; switches to a plain-text channel without credentials. Only for local
     * development and tests.
     */
    public String getEmulatorHost() {
        return emulatorHost;
    }

    public void setEmulatorHost(String emulatorHost) {
        this.emulatorHost = blankToNull(emulatorHost);
    }

    /**
     * Allows an {@code emulator-host} that is not a loopback address (SEC-3). The emulator channel is plain text, so
     * with it off the message payloads never travel in clear text to another host. Off by default; setting it logs a
     * warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Path of a service-account JSON key file; unset to use the Application Default Credentials. */
    public String getCredentialsFile() {
        return credentialsFile;
    }

    public void setCredentialsFile(String credentialsFile) {
        this.credentialsFile = blankToNull(credentialsFile);
    }

    /**
     * Service endpoint override, {@code host:port}, for example {@code europe-west1-pubsub.googleapis.com:443} to
     * publish through a regional endpoint (needed for message ordering across a region); unset for the global
     * endpoint.
     */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /**
     * The longest a publish may take, retries included; the call fails after that. At least 10 seconds (a limit of the
     * Pub/Sub client), default 30 seconds.
     */
    public Duration getPublishTimeout() {
        return publishTimeout;
    }

    public void setPublishTimeout(Duration publishTimeout) {
        this.publishTimeout = publishTimeout;
    }

    /**
     * How many messages of one ordering key may wait for the message in flight (they are published one at a time per
     * key); a message that finds the queue full fails at once. Default {@value #DEFAULT_MAX_QUEUED_MESSAGES_PER_KEY}.
     */
    public int getMaxQueuedMessagesPerKey() {
        return maxQueuedMessagesPerKey;
    }

    public void setMaxQueuedMessagesPerKey(int maxQueuedMessagesPerKey) {
        this.maxQueuedMessagesPerKey = maxQueuedMessagesPerKey;
    }

    /**
     * Path of a trust store with the CA certificates that are trusted instead of the JVM default, for a private
     * endpoint, a TLS-terminating proxy or an emulator behind TLS.
     */
    public String getTrustStore() {
        return trustStore;
    }

    public void setTrustStore(String trustStore) {
        this.trustStore = blankToNull(trustStore);
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = blankToNull(trustStorePassword);
    }

    /** Type of the trust store, default {@code PKCS12}. */
    public String getTrustStoreType() {
        return trustStoreType;
    }

    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = trustStoreType;
    }

    /** Path of a key store with the client certificate and key, for mutual TLS. */
    public String getKeyStore() {
        return keyStore;
    }

    public void setKeyStore(String keyStore) {
        this.keyStore = blankToNull(keyStore);
    }

    public String getKeyStorePassword() {
        return keyStorePassword;
    }

    public void setKeyStorePassword(String keyStorePassword) {
        this.keyStorePassword = blankToNull(keyStorePassword);
    }

    /** Type of the key store, default {@code PKCS12}. */
    public String getKeyStoreType() {
        return keyStoreType;
    }

    public void setKeyStoreType(String keyStoreType) {
        this.keyStoreType = keyStoreType;
    }

    /**
     * A copy of every setting. {@link GcpConnectionRegistry} validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    GcpConnectionConfig copy() {
        GcpConnectionConfig copy = new GcpConnectionConfig();
        copy.projectId = projectId;
        copy.emulatorHost = emulatorHost;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.credentialsFile = credentialsFile;
        copy.endpoint = endpoint;
        copy.publishTimeout = publishTimeout;
        copy.maxQueuedMessagesPerKey = maxQueuedMessagesPerKey;
        copy.trustStore = trustStore;
        copy.trustStorePassword = trustStorePassword;
        copy.trustStoreType = trustStoreType;
        copy.keyStore = keyStore;
        copy.keyStorePassword = keyStorePassword;
        copy.keyStoreType = keyStoreType;
        return copy;
    }

    /** Checks the configuration; throws {@link GcpPubSubException} naming the connection and the problem. */
    void validate(String connectionName) {
        String where = "Google Cloud connection '" + connectionName + "': ";
        if (emulatorHost != null) {
            checkHostPort(where, "emulator-host", emulatorHost);
            checkEmulatorTransport(where);
            if (credentialsFile != null) {
                throw new GcpPubSubException(where + "emulator-host and credentials-file are mutually exclusive");
            }
            if (endpoint != null) {
                throw new GcpPubSubException(where + "emulator-host and endpoint are mutually exclusive");
            }
        }
        if (endpoint != null) {
            checkHostPort(where, "endpoint", endpoint);
        }
        if (credentialsFile != null) {
            Path path = Path.of(credentialsFile);
            if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
                throw new GcpPubSubException(
                        where + "credentials-file '" + credentialsFile + "' does not exist or is not a readable file");
            }
        }
        checkStore(where, "trust-store", trustStore, trustStoreType);
        checkStore(where, "key-store", keyStore, keyStoreType);
        if (trustStore == null && trustStorePassword != null) {
            throw new GcpPubSubException(where + "trust-store-password requires trust-store");
        }
        if (keyStore == null && keyStorePassword != null) {
            throw new GcpPubSubException(where + "key-store-password requires key-store");
        }
        if (publishTimeout == null || publishTimeout.compareTo(MIN_PUBLISH_TIMEOUT) < 0) {
            throw new GcpPubSubException(where + "publish-timeout must be at least " + MIN_PUBLISH_TIMEOUT
                    + " (a limit of the Pub/Sub client), was " + publishTimeout);
        }
        if (maxQueuedMessagesPerKey < 1) {
            throw new GcpPubSubException(
                    where + "max-queued-messages-per-key must be at least 1, was " + maxQueuedMessagesPerKey);
        }
    }

    private static void checkStore(String where, String property, String path, String type) {
        if (path == null) {
            return;
        }
        if (type == null || type.isBlank()) {
            throw new GcpPubSubException(where + property + "-type must not be blank");
        }
        Path file = Path.of(path);
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            throw new GcpPubSubException(where + property + " '" + path + "' does not exist or is not a readable file");
        }
    }

    /** The emulator channel is plain text: a non-loopback host needs {@code allow-insecure-http} (a warning). */
    private void checkEmulatorTransport(String where) {
        String host = emulatorHost.substring(0, emulatorHost.lastIndexOf(':'));
        if (isLoopback(host)) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new GcpPubSubException(where + "emulator-host (host " + host
                    + ") is not a loopback address and its channel is plain text; use a loopback host or set"
                    + " allow-insecure-http (the messages would travel in clear text)");
        }
        LOG.warn(
                "{}emulator-host uses a plain-text channel to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " the messages travel in clear text",
                where,
                host);
    }

    private static boolean isLoopback(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    private static void checkHostPort(String where, String property, String value) {
        int colon = value.lastIndexOf(':');
        boolean valid = colon > 0 && colon < value.length() - 1 && !value.contains("/");
        if (valid) {
            try {
                int port = Integer.parseInt(value.substring(colon + 1));
                valid = port > 0 && port < 65536;
            } catch (NumberFormatException e) {
                valid = false;
            }
        }
        if (!valid) {
            throw new GcpPubSubException(where + property + " must be host:port without a scheme, was '" + value + "'");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "GcpConnectionConfig[projectId=" + projectId + ", endpoint=" + endpoint + ", emulatorHost="
                + emulatorHost + ", credentials="
                + (emulatorHost != null ? "none" : credentialsFile != null ? "key-file" : "application-default")
                + ", tls=" + (trustStore != null || keyStore != null ? "custom" : "jvm-default") + "]";
    }
}
