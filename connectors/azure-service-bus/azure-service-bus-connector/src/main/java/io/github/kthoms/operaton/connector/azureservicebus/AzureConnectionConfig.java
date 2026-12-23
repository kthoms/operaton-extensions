/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import java.time.Duration;

/**
 * Configuration of one named Azure Service Bus connection: the namespace, how to authenticate and the timeouts of
 * sending. A plain mutable bean so it binds from Spring Boot properties, XML or code; {@link
 * AzureConnectionRegistry} validates it at startup and never mutates it afterwards.
 *
 * <p>Authentication: either a {@code connectionString} (shared access key; with {@code UseDevelopmentEmulator=true}
 * for the Service Bus emulator, which also needs {@link #isEmulator() emulator} set) or a {@code fullyQualifiedNamespace} ({@code <name>.servicebus.windows.net}) that is
 * authenticated with Microsoft Entra ID through the Azure SDK's {@code DefaultAzureCredential} (managed identity,
 * workload identity, environment variables, developer sign-in). Exactly one of them is required. Credentials are never
 * accepted per call and never appear in {@link #toString()}, in an exception message or in a log.
 */
public class AzureConnectionConfig {

    /** The shortest send timeout. */
    public static final Duration MIN_SEND_TIMEOUT = Duration.ofSeconds(1);

    /**
     * The longest send timeout. The SDK sets no maximum (it is the AMQP try timeout); this is an operational ceiling: a
     * send runs on a job executor thread, and a send that may block it for longer than this is a misconfiguration.
     */
    public static final Duration MAX_SEND_TIMEOUT = Duration.ofMinutes(10);

    /**
     * The longest startup timeout; an operational ceiling: the startup check holds the application start this long at
     * most per inbound queue or subscription.
     */
    public static final Duration MAX_STARTUP_TIMEOUT = Duration.ofMinutes(10);

    /** The default of {@link #getMaxBodyBytes()}: a Standard tier message may be 256 KB including its headers. */
    public static final int DEFAULT_MAX_BODY_BYTES = 230_000;

    /** The largest {@link #getMaxBodyBytes()}: the Premium tier limit of 100 MB. */
    public static final int MAX_MAX_BODY_BYTES = 100_000_000;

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
    private boolean emulator;

    /**
     * The connection string of the namespace or entity, including the credentials. Prefer {@link
     * #getFullyQualifiedNamespace()} with Entra ID where possible. Never logged.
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
     * The longest a send may take, retries included; the call fails after that. 1 second to 10 minutes, default 30 seconds.
     */
    public Duration getSendTimeout() {
        return sendTimeout;
    }

    public void setSendTimeout(Duration sendTimeout) {
        this.sendTimeout = sendTimeout;
    }

    /** How often the client retries a transient failure of a send, 0 to 10; default 3. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The delay before the first retry; it grows exponentially. Positive and less than {@code send-timeout}
     * (the client clamps the delay to it, so a delay of that size would mean no retry), default 800 ms. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The largest message body in bytes the connector accepts for sending, 1 to 100 000 000. The default {@value
     * #DEFAULT_MAX_BODY_BYTES} fits the 256 KB of the Standard tier with room for the headers; raise it for the Premium
     * tier (up to 100 MB). A larger body fails when the process step runs.
     */
    public int getMaxBodyBytes() {
        return maxBodyBytes;
    }

    public void setMaxBodyBytes(int maxBodyBytes) {
        this.maxBodyBytes = maxBodyBytes;
    }

    /**
     * The longest checking an inbound queue or subscription at startup may take (a namespace that does not answer
     * fails the start after that). 1 second to 10 minutes, default 60 seconds.
     */
    public Duration getStartupTimeout() {
        return startupTimeout;
    }

    public void setStartupTimeout(Duration startupTimeout) {
        this.startupTimeout = startupTimeout;
    }

    /**
     * Whether this connection may point at the Service Bus emulator: only then is {@code UseDevelopmentEmulator=true}
     * accepted in the connection string. The emulator mode switches TLS off, so a production connection string that
     * carries the flag by mistake fails at startup instead of sending the key and the messages in clear text. Default
     * {@code false}.
     */
    public boolean isEmulator() {
        return emulator;
    }

    public void setEmulator(boolean emulator) {
        this.emulator = emulator;
    }

    /**
     * Whether the connection string sets {@code UseDevelopmentEmulator=true}. Only the key and its value are looked
     * at; neither is ever put into a message.
     */
    static boolean usesDevelopmentEmulator(String connectionString) {
        if (connectionString == null) {
            return false;
        }
        for (String part : connectionString.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0
                    && part.substring(0, eq).trim().equalsIgnoreCase("UseDevelopmentEmulator")
                    && part.substring(eq + 1).trim().equalsIgnoreCase("true")) {
                return true;
            }
        }
        return false;
    }

    /** Checks the configuration; throws {@link AzureServiceBusException} naming the connection and the problem. */
    void validate(String connectionName) {
        String where = "Azure Service Bus connection '" + connectionName + "': ";
        if (connectionString == null && fullyQualifiedNamespace == null) {
            throw new AzureServiceBusException(
                    where + "set either connection-string or fully-qualified-namespace (Microsoft Entra ID)");
        }
        if (connectionString != null && fullyQualifiedNamespace != null) {
            throw new AzureServiceBusException(
                    where + "connection-string and fully-qualified-namespace are mutually exclusive");
        }
        if (fullyQualifiedNamespace != null
                && (fullyQualifiedNamespace.contains("/") || fullyQualifiedNamespace.contains(":"))) {
            throw new AzureServiceBusException(where
                    + "fully-qualified-namespace must be a host name like <name>.servicebus.windows.net, without scheme"
                    + " or port (the value is not shown: a connection string with a key may have been put here)");
        }
        if (usesDevelopmentEmulator(connectionString) && !emulator) {
            throw new AzureServiceBusException(where
                    + "the connection string sets UseDevelopmentEmulator=true, which switches TLS off; set emulator:"
                    + " true for the Service Bus emulator, or remove the flag (the value is not shown)");
        }
        if (transport == null) {
            throw new AzureServiceBusException(where + "transport must not be null");
        }
        if (sendTimeout == null
                || sendTimeout.compareTo(MIN_SEND_TIMEOUT) < 0
                || sendTimeout.compareTo(MAX_SEND_TIMEOUT) > 0) {
            throw new AzureServiceBusException(where + "send-timeout must be between " + MIN_SEND_TIMEOUT + " and "
                    + MAX_SEND_TIMEOUT + ", was " + sendTimeout);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new AzureServiceBusException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        if (retryDelay == null
                || retryDelay.isNegative()
                || retryDelay.isZero()
                || retryDelay.compareTo(sendTimeout) >= 0) {
            // the client clamps every delay to send-timeout and the whole send is cut off after it, so a delay of
            // send-timeout or more would mean no retry at all (send-timeout is at most 10 minutes, checked above)
            throw new AzureServiceBusException(where + "retry-delay must be positive and less than send-timeout ("
                    + sendTimeout + "), was " + retryDelay);
        }
        if (startupTimeout == null
                || startupTimeout.compareTo(MIN_SEND_TIMEOUT) < 0
                || startupTimeout.compareTo(MAX_STARTUP_TIMEOUT) > 0) {
            throw new AzureServiceBusException(where + "startup-timeout must be between " + MIN_SEND_TIMEOUT + " and "
                    + MAX_STARTUP_TIMEOUT + ", was " + startupTimeout);
        }
        if (maxBodyBytes < 1 || maxBodyBytes > MAX_MAX_BODY_BYTES) {
            throw new AzureServiceBusException(
                    where + "max-body-bytes must be between 1 and " + MAX_MAX_BODY_BYTES + ", was " + maxBodyBytes);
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
                + ", transport=" + transport + (emulator ? ", emulator" : "") + "]";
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
        copy.emulator = emulator;
        return copy;
    }
}
