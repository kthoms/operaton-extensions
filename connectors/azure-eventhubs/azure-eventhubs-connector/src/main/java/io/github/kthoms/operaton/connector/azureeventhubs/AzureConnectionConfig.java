/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import java.time.Duration;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Configuration of one named Azure Event Hubs connection: the namespace, how to authenticate, the timeouts of
 * sending and, for the inbound consumers, the Blob storage container that holds the checkpoints. A plain mutable bean
 * so it binds from Spring Boot properties, XML or code; {@link AzureConnectionRegistry} validates it at startup and
 * never mutates it afterwards.
 *
 * <p>Authentication of the namespace: either a {@code connectionString} (shared access key; with {@code
 * UseDevelopmentEmulator=true} for the Event Hubs emulator, which also needs {@link #isEmulator() emulator} set) or a
 * {@code fullyQualifiedNamespace} ({@code <name>.servicebus.windows.net}) that is authenticated with Microsoft Entra ID
 * through the Azure SDK's {@code DefaultAzureCredential} (managed identity, workload identity, environment variables,
 * developer sign-in). Exactly one of them is required. The checkpoint store of the consumers authenticates the same
 * way: {@code checkpointConnectionString} or {@code checkpointBlobEndpoint} (Entra ID). Credentials are never accepted
 * per call and never appear in {@link #toString()}, in an exception message or in a log.
 */
public class AzureConnectionConfig {

    /** The shortest send timeout, and the shortest startup timeout. */
    public static final Duration MIN_SEND_TIMEOUT = Duration.ofSeconds(1);

    /**
     * The longest send timeout. The SDK sets no maximum (it is the AMQP try timeout); this is an operational ceiling: a
     * send runs on a job executor thread, and a send that may block it for longer than this is a misconfiguration.
     */
    public static final Duration MAX_SEND_TIMEOUT = Duration.ofMinutes(10);

    /** The longest retry delay; the SDK sets no maximum, this is an operational ceiling. */
    public static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(10);

    /**
     * The longest startup timeout; an operational ceiling: the startup check holds the application start this long at
     * most per inbound event hub.
     */
    public static final Duration MAX_STARTUP_TIMEOUT = Duration.ofMinutes(10);

    /**
     * The default of {@link #getMaxBodyBytes()}: an event may be 256 KB on the Basic tier (1 MB on the others), and the
     * headers come on top.
     */
    public static final int DEFAULT_MAX_BODY_BYTES = 230_000;

    /** The largest {@link #getMaxBodyBytes()}: the 1 MB the larger tiers allow for an event. */
    public static final int MAX_MAX_BODY_BYTES = 1_000_000;

    /**
     * The default of {@link #getMaxEventHubs()}: the 10 event hubs a Basic or Standard namespace may have, so a
     * connection never keeps more producers than its namespace can have event hubs.
     */
    public static final int DEFAULT_MAX_EVENT_HUBS = 10;

    /** The largest {@link #getMaxEventHubs()}: the 1000 event hubs a Dedicated cluster unit may have. */
    public static final int MAX_MAX_EVENT_HUBS = 1000;

    /** The default blob container for checkpoints. */
    public static final String DEFAULT_CHECKPOINT_CONTAINER = "operaton-eventhubs-checkpoints";

    /** The AMQP transport. */
    public enum Transport {
        /** AMQP over TCP, port 5671 (5672 for the emulator). The default. */
        AMQP_TCP,
        /** AMQP over WebSockets, port 443: for networks that only allow HTTPS. */
        AMQP_WEB_SOCKETS
    }

    private String connectionString;
    private String fullyQualifiedNamespace;
    private Transport transport = Transport.AMQP_TCP;
    private Duration sendTimeout = Duration.ofSeconds(30);
    private int maxRetries = 3;
    private Duration retryDelay = Duration.ofMillis(800);
    private int maxBodyBytes = DEFAULT_MAX_BODY_BYTES;
    private Duration startupTimeout = Duration.ofSeconds(60);
    private int maxEventHubs = DEFAULT_MAX_EVENT_HUBS;
    private boolean emulator;
    private String checkpointConnectionString;
    private String checkpointBlobEndpoint;
    private String checkpointContainer = DEFAULT_CHECKPOINT_CONTAINER;
    private boolean createCheckpointContainer = true;

    /**
     * The connection string of the namespace, including the credentials. Prefer {@link #getFullyQualifiedNamespace()}
     * with Entra ID where possible. Never logged.
     */
    public String getConnectionString() {
        return connectionString;
    }

    public void setConnectionString(String connectionString) {
        this.connectionString = blankToNull(connectionString);
    }

    /**
     * The namespace host name ({@code <name>.servicebus.windows.net}); authenticates with {@code
     * DefaultAzureCredential}. Mutually exclusive with {@link #getConnectionString()}.
     */
    public String getFullyQualifiedNamespace() {
        return fullyQualifiedNamespace;
    }

    public void setFullyQualifiedNamespace(String fullyQualifiedNamespace) {
        this.fullyQualifiedNamespace = blankToNull(fullyQualifiedNamespace);
    }

    /** AMQP over TCP (default) or WebSockets. */
    public Transport getTransport() {
        return transport;
    }

    public void setTransport(Transport transport) {
        this.transport = transport;
    }

    /**
     * The longest a send may take, retries included; the call fails after that. At least 1 second, default 30 seconds.
     */
    public Duration getSendTimeout() {
        return sendTimeout;
    }

    public void setSendTimeout(Duration sendTimeout) {
        this.sendTimeout = sendTimeout;
    }

    /** How often the client retries a transient failure of a send or receive, 0 to 10; default 3. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The delay before the first retry; it grows exponentially. Default 800 ms. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The largest event body in bytes the connector accepts for sending, 1 to 1 000 000. The default {@value
     * #DEFAULT_MAX_BODY_BYTES} fits the 256 KB of the Basic tier with room for the headers; raise it for a tier that
     * allows 1 MB. A larger body fails when the process step runs.
     */
    public int getMaxBodyBytes() {
        return maxBodyBytes;
    }

    public void setMaxBodyBytes(int maxBodyBytes) {
        this.maxBodyBytes = maxBodyBytes;
    }

    /**
     * The longest checking an inbound event hub or checkpoint container at startup may take (a namespace that does
     * not answer fails the start after that). At least 1 second, default 60 seconds.
     */
    public Duration getStartupTimeout() {
        return startupTimeout;
    }

    public void setStartupTimeout(Duration startupTimeout) {
        this.startupTimeout = startupTimeout;
    }

    /**
     * The most distinct event hubs this connection sends to, 1 to {@value #MAX_MAX_EVENT_HUBS}; default {@value
     * #DEFAULT_MAX_EVENT_HUBS}. The connection keeps one producer, with its own AMQP connection, per event hub it sent
     * to, and the event hub of a send can come from process data: a send to one more event hub fails the process step
     * instead of opening connections without bound. Raise it for a Premium or Dedicated namespace that has more hubs.
     */
    public int getMaxEventHubs() {
        return maxEventHubs;
    }

    public void setMaxEventHubs(int maxEventHubs) {
        this.maxEventHubs = maxEventHubs;
    }

    /**
     * Whether this connection may point at the Event Hubs emulator and a local Azurite: only then is {@code
     * UseDevelopmentEmulator=true} accepted in the connection string, and a plain {@code http} checkpoint endpoint.
     * The emulator mode switches TLS off, so a production connection string that carries the flag by mistake fails at
     * startup instead of sending the key and the events in clear text. Default {@code false}.
     */
    public boolean isEmulator() {
        return emulator;
    }

    public void setEmulator(boolean emulator) {
        this.emulator = emulator;
    }

    /**
     * The connection string of the storage account that holds the checkpoints of the inbound consumers. Needed by
     * inbound subscriptions only; mutually exclusive with {@link #getCheckpointBlobEndpoint()}. Never logged.
     */
    public String getCheckpointConnectionString() {
        return checkpointConnectionString;
    }

    public void setCheckpointConnectionString(String checkpointConnectionString) {
        this.checkpointConnectionString = blankToNull(checkpointConnectionString);
    }

    /**
     * The blob service endpoint of the storage account that holds the checkpoints ({@code
     * https://<account>.blob.core.windows.net}), authenticated with Entra ID ({@code DefaultAzureCredential}).
     */
    public String getCheckpointBlobEndpoint() {
        return checkpointBlobEndpoint;
    }

    public void setCheckpointBlobEndpoint(String checkpointBlobEndpoint) {
        this.checkpointBlobEndpoint = blankToNull(checkpointBlobEndpoint);
    }

    /** The blob container with the checkpoints, default {@value #DEFAULT_CHECKPOINT_CONTAINER}. */
    public String getCheckpointContainer() {
        return checkpointContainer;
    }

    public void setCheckpointContainer(String checkpointContainer) {
        this.checkpointContainer = blankToNull(checkpointContainer);
    }

    /**
     * Whether a missing checkpoint container is created when a consumer starts (default {@code true}). With {@code
     * false} a missing container stops the start with an error.
     */
    public boolean isCreateCheckpointContainer() {
        return createCheckpointContainer;
    }

    public void setCreateCheckpointContainer(boolean createCheckpointContainer) {
        this.createCheckpointContainer = createCheckpointContainer;
    }

    /** Whether the checkpoint store is configured (a connection string or an endpoint). */
    boolean hasCheckpointStore() {
        return checkpointConnectionString != null || checkpointBlobEndpoint != null;
    }

    /**
     * Whether the connection string sets {@code UseDevelopmentEmulator=true} in <em>any</em> of its parts: a string that
     * repeats the key ({@code ...;UseDevelopmentEmulator=false;UseDevelopmentEmulator=true}) counts as setting it, as it
     * would if the client applied the last occurrence. Only the key and its value are looked at; neither is ever put
     * into a message.
     */
    static boolean usesDevelopmentEmulator(String connectionString) {
        return anyValue(connectionString, "UseDevelopmentEmulator", value -> value.equalsIgnoreCase("true"));
    }

    /**
     * Whether a storage connection string talks plain HTTP: {@code DefaultEndpointsProtocol=http}, an {@code http://}
     * {@code BlobEndpoint} or {@code UseDevelopmentStorage}, which is how Azurite is addressed. Every occurrence of a
     * repeated key counts, so a later {@code DefaultEndpointsProtocol=http} is not hidden by an earlier {@code https}.
     */
    static boolean usesPlainHttp(String storageConnectionString) {
        return anyValue(storageConnectionString, "DefaultEndpointsProtocol", value -> value.equalsIgnoreCase("http"))
                || anyValue(
                        storageConnectionString,
                        "BlobEndpoint",
                        value -> value.toLowerCase(Locale.ROOT).startsWith("http://"))
                || anyValue(storageConnectionString, "UseDevelopmentStorage", value -> true);
    }

    /** Whether any part {@code key=value} of the connection string (key case-insensitive) has a matching value. */
    private static boolean anyValue(String connectionString, String key, Predicate<String> matches) {
        if (connectionString == null) {
            return false;
        }
        for (String part : connectionString.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0
                    && part.substring(0, eq).trim().equalsIgnoreCase(key)
                    && matches.test(part.substring(eq + 1).trim())) {
                return true;
            }
        }
        return false;
    }

    /** Checks the configuration; throws {@link AzureEventHubsException} naming the connection and the problem. */
    void validate(String connectionName) {
        String where = "Azure Event Hubs connection '" + connectionName + "': ";
        if (connectionString == null && fullyQualifiedNamespace == null) {
            throw new AzureEventHubsException(
                    where + "set either connection-string or fully-qualified-namespace (Microsoft Entra ID)");
        }
        if (connectionString != null && fullyQualifiedNamespace != null) {
            throw new AzureEventHubsException(
                    where + "connection-string and fully-qualified-namespace are mutually exclusive");
        }
        if (fullyQualifiedNamespace != null
                && (fullyQualifiedNamespace.contains("/") || fullyQualifiedNamespace.contains(":"))) {
            throw new AzureEventHubsException(where
                    + "fully-qualified-namespace must be a host name like <name>.servicebus.windows.net, without scheme"
                    + " or port (the value is not shown: a connection string with a key may have been put here)");
        }
        if (usesDevelopmentEmulator(connectionString) && !emulator) {
            throw new AzureEventHubsException(where
                    + "the connection string sets UseDevelopmentEmulator=true, which switches TLS off; set emulator:"
                    + " true for the Event Hubs emulator, or remove the flag (the value is not shown)");
        }
        if (checkpointConnectionString != null && checkpointBlobEndpoint != null) {
            throw new AzureEventHubsException(
                    where + "checkpoint-connection-string and checkpoint-blob-endpoint are mutually exclusive");
        }
        if (checkpointBlobEndpoint != null
                && !checkpointBlobEndpoint.toLowerCase(Locale.ROOT).startsWith("https://")) {
            if (!(emulator && checkpointBlobEndpoint.toLowerCase(Locale.ROOT).startsWith("http://"))) {
                throw new AzureEventHubsException(where
                        + "checkpoint-blob-endpoint must be an https:// URL like https://<account>.blob.core.windows.net"
                        + " (http:// only with emulator: true; the value is not shown)");
            }
        }
        if (usesPlainHttp(checkpointConnectionString) && !emulator) {
            throw new AzureEventHubsException(where
                    + "the checkpoint connection string talks plain HTTP (DefaultEndpointsProtocol=http, an http://"
                    + " BlobEndpoint or UseDevelopmentStorage), which is only for Azurite: set emulator: true, or use"
                    + " https (the value is not shown)");
        }
        if (hasCheckpointStore() && checkpointContainer == null) {
            throw new AzureEventHubsException(where + "checkpoint-container must not be blank");
        }
        if (transport == null) {
            throw new AzureEventHubsException(where + "transport must not be null");
        }
        if (sendTimeout == null
                || sendTimeout.compareTo(MIN_SEND_TIMEOUT) < 0
                || sendTimeout.compareTo(MAX_SEND_TIMEOUT) > 0) {
            throw new AzureEventHubsException(where + "send-timeout must be between " + MIN_SEND_TIMEOUT + " and "
                    + MAX_SEND_TIMEOUT + ", was " + sendTimeout);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new AzureEventHubsException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        if (retryDelay == null
                || retryDelay.isNegative()
                || retryDelay.isZero()
                || retryDelay.compareTo(MAX_RETRY_DELAY) > 0) {
            throw new AzureEventHubsException(
                    where + "retry-delay must be positive and at most " + MAX_RETRY_DELAY + ", was " + retryDelay);
        }
        if (startupTimeout == null
                || startupTimeout.compareTo(MIN_SEND_TIMEOUT) < 0
                || startupTimeout.compareTo(MAX_STARTUP_TIMEOUT) > 0) {
            throw new AzureEventHubsException(where + "startup-timeout must be between " + MIN_SEND_TIMEOUT + " and "
                    + MAX_STARTUP_TIMEOUT + ", was " + startupTimeout);
        }
        if (maxBodyBytes < 1 || maxBodyBytes > MAX_MAX_BODY_BYTES) {
            throw new AzureEventHubsException(
                    where + "max-body-bytes must be between 1 and " + MAX_MAX_BODY_BYTES + ", was " + maxBodyBytes);
        }
        if (maxEventHubs < 1 || maxEventHubs > MAX_MAX_EVENT_HUBS) {
            throw new AzureEventHubsException(
                    where + "max-event-hubs must be between 1 and " + MAX_MAX_EVENT_HUBS + ", was " + maxEventHubs);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "AzureConnectionConfig[namespace="
                + (fullyQualifiedNamespace != null ? fullyQualifiedNamespace : "(connection string)")
                + ", credentials=" + (connectionString != null ? "connection-string" : "entra-id")
                + ", transport=" + transport + (emulator ? ", emulator" : "")
                + (hasCheckpointStore() ? ", checkpoint-container=" + checkpointContainer : "") + "]";
    }

    /**
     * A copy of every setting. The registry validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    AzureConnectionConfig copy() {
        AzureConnectionConfig copy = new AzureConnectionConfig();
        copy.connectionString = connectionString;
        copy.fullyQualifiedNamespace = fullyQualifiedNamespace;
        copy.transport = transport;
        copy.sendTimeout = sendTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxBodyBytes = maxBodyBytes;
        copy.startupTimeout = startupTimeout;
        copy.maxEventHubs = maxEventHubs;
        copy.emulator = emulator;
        copy.checkpointConnectionString = checkpointConnectionString;
        copy.checkpointBlobEndpoint = checkpointBlobEndpoint;
        copy.checkpointContainer = checkpointContainer;
        copy.createCheckpointContainer = createCheckpointContainer;
        return copy;
    }
}
