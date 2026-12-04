/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.broker;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * Connection settings of one named RabbitMQ broker. Immutable, validated on construction
 * ({@link #builder(String)}): an invalid configuration never starts. The password is never part of
 * {@link #toString()} or of a log message.
 *
 * <p>The broker is described either by {@link Builder#uri(String) uri} ({@code amqp://user:password@host:5672/vhost},
 * {@code amqps://} for TLS) or by {@code host}, {@code port}, {@code virtualHost}, {@code username} and
 * {@code password}; mixing both is rejected. Automatic connection and topology recovery are always on.
 */
public final class BrokerConfig {

    /** Default wait for a publisher confirm. */
    public static final Duration DEFAULT_CONFIRM_TIMEOUT = Duration.ofSeconds(10);

    private final String name;
    private final String host;
    private final int port;
    private final String virtualHost;
    private final String username;
    private final String password;
    private final Tls tls;
    private final Duration connectionTimeout;
    private final Duration requestedHeartbeat;
    private final Duration recoveryInterval;
    private final Duration confirmTimeout;

    private BrokerConfig(Builder b) {
        this.name = requireText(b.name, "name");
        boolean usesUri = b.uri != null && !b.uri.isBlank();
        boolean usesParts =
                b.host != null || b.port != null || b.virtualHost != null || b.username != null || b.password != null;
        if (usesUri && usesParts) {
            throw invalid(name, "set either 'uri' or host/port/virtual-host/username/password, not both");
        }
        Tls effectiveTls = b.tls;
        if (usesUri) {
            ParsedUri parsed = parseUri(name, b.uri);
            this.host = parsed.host;
            this.port = parsed.port != null ? parsed.port : (parsed.tls ? 5671 : 5672);
            this.virtualHost = parsed.virtualHost;
            this.username = parsed.username;
            this.password = parsed.password;
            if (parsed.tls && !effectiveTls.enabled()) {
                effectiveTls = effectiveTls.withEnabled(true);
            }
        } else {
            this.host = b.host == null || b.host.isBlank() ? "localhost" : b.host;
            this.port = b.port != null ? b.port : (effectiveTls.enabled() ? 5671 : 5672);
            this.virtualHost = b.virtualHost == null || b.virtualHost.isEmpty() ? "/" : b.virtualHost;
            this.username = b.username == null || b.username.isBlank() ? "guest" : b.username;
            this.password = b.password == null ? "guest" : b.password;
        }
        if (port < 1 || port > 65535) {
            throw invalid(name, "port must be between 1 and 65535, got " + port);
        }
        this.tls = effectiveTls;
        this.connectionTimeout = positive(b.connectionTimeout, name, "connectionTimeout");
        this.requestedHeartbeat = nonNegative(b.requestedHeartbeat, name, "requestedHeartbeat");
        this.recoveryInterval = positive(b.recoveryInterval, name, "recoveryInterval");
        this.confirmTimeout = positive(b.confirmTimeout, name, "confirmTimeout");
    }

    /** A builder for the broker with this logical name (the name used in BPMN and subscriptions). */
    public static Builder builder(String name) {
        return new Builder(name);
    }

    public String name() {
        return name;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public String virtualHost() {
        return virtualHost;
    }

    public String username() {
        return username;
    }

    /** The password. Handle with care: never log it. */
    public String password() {
        return password;
    }

    public Tls tls() {
        return tls;
    }

    public Duration connectionTimeout() {
        return connectionTimeout;
    }

    /** The heartbeat interval offered to the broker; zero disables heartbeats. */
    public Duration requestedHeartbeat() {
        return requestedHeartbeat;
    }

    /** The pause between attempts to recover a lost connection. */
    public Duration recoveryInterval() {
        return recoveryInterval;
    }

    /** How long a publish waits for the broker's confirm unless the message says otherwise. */
    public Duration confirmTimeout() {
        return confirmTimeout;
    }

    /** Host, port and virtual host for log and error messages; never credentials. */
    public String describe() {
        return "'%s' (%s:%d, vhost %s%s)".formatted(name, host, port, virtualHost, tls.enabled() ? ", TLS" : "");
    }

    @Override
    public String toString() {
        return "BrokerConfig[" + describe() + ", user=" + username + ", password=***]";
    }

    private record ParsedUri(
            String host, Integer port, String virtualHost, String username, String password, boolean tls) {}

    private static ParsedUri parseUri(String name, String text) {
        URI uri;
        try {
            uri = new URI(text.trim());
        } catch (URISyntaxException e) {
            // the message of URISyntaxException quotes the input, which may contain the password
            throw invalid(name, "uri is not a valid URI (amqp[s]://user:password@host:port/vhost)");
        }
        String scheme = uri.getScheme();
        if (!"amqp".equalsIgnoreCase(scheme) && !"amqps".equalsIgnoreCase(scheme)) {
            throw invalid(name, "uri must use the scheme amqp or amqps");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw invalid(name, "uri has no host");
        }
        String user = "guest";
        String pass = "guest";
        if (uri.getRawUserInfo() != null) {
            String[] parts = uri.getRawUserInfo().split(":", 2);
            user = decode(parts[0]);
            pass = parts.length > 1 ? decode(parts[1]) : "";
        }
        String vhost = "/";
        String rawPath = uri.getRawPath();
        if (rawPath != null && rawPath.length() > 1) {
            vhost = decode(rawPath.substring(1));
        }
        return new ParsedUri(
                uri.getHost(),
                uri.getPort() < 0 ? null : uri.getPort(),
                vhost,
                user,
                pass,
                "amqps".equalsIgnoreCase(scheme));
    }

    private static String decode(String raw) {
        return URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static String requireText(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("AMQP broker: " + what + " must not be blank");
        }
        return text;
    }

    private static Duration positive(Duration duration, String name, String what) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw invalid(name, what + " must be positive");
        }
        return duration;
    }

    private static Duration nonNegative(Duration duration, String name, String what) {
        if (duration == null || duration.isNegative()) {
            throw invalid(name, what + " must not be negative");
        }
        return duration;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("AMQP broker '%s': %s".formatted(name, reason));
    }

    /**
     * TLS settings. Without a trust store the JVM's default trust store is used; the server certificate is always
     * verified, and so is the host name unless {@code verifyHostname} is switched off. Passwords are not part of
     * {@link #toString()}.
     *
     * @param enabled whether to connect over TLS
     * @param verifyHostname whether the certificate must match the host name (default true)
     * @param protocol the SSL context protocol, default {@code TLSv1.2} (negotiates up to the highest the JVM offers)
     * @param trustStore path of a trust store with the broker's CA; {@code null} for the JVM default
     * @param trustStorePassword its password
     * @param keyStore path of a key store with the client certificate for mutual TLS; {@code null} for none
     * @param keyStorePassword its password
     * @param storeType the key store type of both stores, default {@code PKCS12}
     */
    public record Tls(
            boolean enabled,
            boolean verifyHostname,
            String protocol,
            String trustStore,
            String trustStorePassword,
            String keyStore,
            String keyStorePassword,
            String storeType) {

        /** TLS switched off. */
        public static Tls disabled() {
            return new Tls(false, true, "TLSv1.2", null, null, null, null, "PKCS12");
        }

        /** TLS switched on with the JVM's trust store and host name verification. */
        public static Tls defaults() {
            return disabled().withEnabled(true);
        }

        public Tls withEnabled(boolean value) {
            return new Tls(
                    value,
                    verifyHostname,
                    protocol,
                    trustStore,
                    trustStorePassword,
                    keyStore,
                    keyStorePassword,
                    storeType);
        }

        @Override
        public String toString() {
            return "Tls[enabled=%s, verifyHostname=%s, protocol=%s, trustStore=%s, keyStore=%s]"
                    .formatted(enabled, verifyHostname, protocol, trustStore, keyStore);
        }
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String name;
        private String uri;
        private String host;
        private Integer port;
        private String virtualHost;
        private String username;
        private String password;
        private Tls tls = Tls.disabled();
        private Duration connectionTimeout = Duration.ofSeconds(30);
        private Duration requestedHeartbeat = Duration.ofSeconds(30);
        private Duration recoveryInterval = Duration.ofSeconds(5);
        private Duration confirmTimeout = DEFAULT_CONFIRM_TIMEOUT;

        private Builder(String name) {
            this.name = name;
        }

        /** {@code amqp://user:password@host:port/vhost}; {@code amqps://} switches TLS on. Excludes the parts below. */
        public Builder uri(String uri) {
            this.uri = uri;
            return this;
        }

        /** Default {@code localhost}. */
        public Builder host(String host) {
            this.host = host;
            return this;
        }

        /** Default 5672, or 5671 with TLS. */
        public Builder port(Integer port) {
            this.port = port;
            return this;
        }

        /** Default {@code /}. */
        public Builder virtualHost(String virtualHost) {
            this.virtualHost = virtualHost;
            return this;
        }

        /** Default {@code guest}, which RabbitMQ only accepts from localhost. */
        public Builder username(String username) {
            this.username = username;
            return this;
        }

        /** Default {@code guest}. */
        public Builder password(String password) {
            this.password = password;
            return this;
        }

        public Builder tls(Tls tls) {
            this.tls = Objects.requireNonNull(tls, "tls");
            return this;
        }

        /** Default 30 s: TCP connect and handshake. */
        public Builder connectionTimeout(Duration connectionTimeout) {
            this.connectionTimeout = connectionTimeout;
            return this;
        }

        /** Default 30 s; zero disables heartbeats. */
        public Builder requestedHeartbeat(Duration requestedHeartbeat) {
            this.requestedHeartbeat = requestedHeartbeat;
            return this;
        }

        /** Default 5 s. */
        public Builder recoveryInterval(Duration recoveryInterval) {
            this.recoveryInterval = recoveryInterval;
            return this;
        }

        /** Default 10 s. */
        public Builder confirmTimeout(Duration confirmTimeout) {
            this.confirmTimeout = confirmTimeout;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the configuration is invalid
         */
        public BrokerConfig build() {
            return new BrokerConfig(this);
        }
    }
}
