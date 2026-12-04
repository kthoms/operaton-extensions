/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connection;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * Connection settings of one named Redis server. Immutable, validated on construction ({@link #builder(String)}): an
 * invalid configuration never starts. The password is never part of {@link #toString()} or of a log message.
 *
 * <p>The server is described either by {@link Builder#uri(String) uri}
 * ({@code redis://user:password@host:6379/0}, {@code rediss://} for TLS) or by {@code host}, {@code port},
 * {@code database}, {@code username} and {@code password}; mixing both is rejected.
 */
public final class RedisConnectionConfig {

    private final String name;
    private final String host;
    private final int port;
    private final int database;
    private final String username;
    private final String password;
    private final Tls tls;
    private final Duration connectTimeout;
    private final Duration commandTimeout;

    private RedisConnectionConfig(Builder b) {
        this.name = requireText(b.name, "name");
        boolean usesUri = b.uri != null && !b.uri.isBlank();
        boolean usesParts =
                b.host != null || b.port != null || b.database != null || b.username != null || b.password != null;
        if (usesUri && usesParts) {
            throw invalid(name, "set either 'uri' or host/port/database/username/password, not both");
        }
        Tls effectiveTls = b.tls;
        if (usesUri) {
            ParsedUri parsed = parseUri(name, b.uri);
            this.host = parsed.host;
            this.port = parsed.port != null ? parsed.port : 6379;
            this.database = parsed.database;
            this.username = parsed.username;
            this.password = parsed.password;
            if (parsed.tls && !effectiveTls.enabled()) {
                effectiveTls = effectiveTls.withEnabled(true);
            }
        } else {
            this.host = b.host == null || b.host.isBlank() ? "localhost" : b.host;
            this.port = b.port != null ? b.port : 6379;
            this.database = b.database != null ? b.database : 0;
            this.username = b.username == null || b.username.isBlank() ? null : b.username;
            this.password = b.password == null || b.password.isEmpty() ? null : b.password;
        }
        if (port < 1 || port > 65535) {
            throw invalid(name, "port must be between 1 and 65535, got " + port);
        }
        if (database < 0) {
            throw invalid(name, "database must not be negative");
        }
        if (username != null && password == null) {
            throw invalid(name, "a username needs a password");
        }
        if (effectiveTls.trustStore() != null && effectiveTls.caCertificate() != null) {
            throw invalid(name, "TLS: set either trustStore or caCertificate, not both");
        }
        this.tls = effectiveTls;
        this.connectTimeout = positive(b.connectTimeout, name, "connectTimeout");
        this.commandTimeout = positive(b.commandTimeout, name, "commandTimeout");
    }

    /** A builder for the connection with this logical name (the name used in BPMN and subscriptions). */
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

    public int database() {
        return database;
    }

    /** The ACL user; {@code null} for the default user. */
    public String username() {
        return username;
    }

    /** The password, {@code null} when none. Handle with care: never log it. */
    public String password() {
        return password;
    }

    public Tls tls() {
        return tls;
    }

    /** TCP connect and handshake timeout. */
    public Duration connectTimeout() {
        return connectTimeout;
    }

    /** How long a command waits for its reply. */
    public Duration commandTimeout() {
        return commandTimeout;
    }

    /** Host, port and database for log and error messages; never credentials. */
    public String describe() {
        return "'%s' (%s:%d, db %d%s)".formatted(name, host, port, database, tls.enabled() ? ", TLS" : "");
    }

    @Override
    public String toString() {
        return "RedisConnectionConfig[" + describe() + ", user=" + username + ", password="
                + (password == null ? "none" : "***") + "]";
    }

    private record ParsedUri(String host, Integer port, int database, String username, String password, boolean tls) {}

    private static ParsedUri parseUri(String name, String text) {
        URI uri;
        try {
            uri = new URI(text.trim());
        } catch (URISyntaxException e) {
            // the message of URISyntaxException quotes the input, which may contain the password
            throw invalid(name, "uri is not a valid URI (redis[s]://user:password@host:port/database)");
        }
        String scheme = uri.getScheme();
        if (!"redis".equalsIgnoreCase(scheme) && !"rediss".equalsIgnoreCase(scheme)) {
            throw invalid(name, "uri must use the scheme redis or rediss");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw invalid(name, "uri has no host");
        }
        String user = null;
        String pass = null;
        if (uri.getRawUserInfo() != null) {
            String[] parts = uri.getRawUserInfo().split(":", 2);
            if (parts.length == 2) {
                user = parts[0].isEmpty() ? null : decode(parts[0]);
                pass = decode(parts[1]);
            } else {
                // redis://password@host is not a Redis URI form: reject instead of guessing
                throw invalid(name, "uri user info must be user:password or :password");
            }
        }
        int db = 0;
        String rawPath = uri.getRawPath();
        if (rawPath != null && rawPath.length() > 1) {
            try {
                db = Integer.parseInt(rawPath.substring(1));
            } catch (NumberFormatException e) {
                throw invalid(name, "uri path must be the database number");
            }
        }
        return new ParsedUri(
                uri.getHost(),
                uri.getPort() < 0 ? null : uri.getPort(),
                db,
                user,
                pass,
                "rediss".equalsIgnoreCase(scheme));
    }

    private static String decode(String raw) {
        return URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static String requireText(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Redis connection: " + what + " must not be blank");
        }
        return text;
    }

    private static Duration positive(Duration duration, String name, String what) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw invalid(name, what + " must be positive");
        }
        return duration;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("Redis connection '%s': %s".formatted(name, reason));
    }

    /**
     * TLS settings. Without a trust store or CA certificate the JVM's default trust store is used; the server
     * certificate is always verified, and so is the host name unless {@code verifyHostname} is switched off.
     * Passwords are not part of {@link #toString()}.
     *
     * @param enabled whether to connect over TLS
     * @param verifyHostname whether the certificate must match the host name (default true)
     * @param caCertificate path of a PEM file with the CA certificate(s) that sign the server certificate; {@code
     *     null} for the JVM default
     * @param trustStore path of a trust store (alternative to {@code caCertificate}); {@code null} for the JVM
     *     default
     * @param trustStorePassword its password
     * @param keyStore path of a key store with the client certificate for mutual TLS; {@code null} for none
     * @param keyStorePassword its password
     * @param storeType the type of both stores, default {@code PKCS12}
     */
    public record Tls(
            boolean enabled,
            boolean verifyHostname,
            String caCertificate,
            String trustStore,
            String trustStorePassword,
            String keyStore,
            String keyStorePassword,
            String storeType) {

        /** TLS switched off. */
        public static Tls disabled() {
            return new Tls(false, true, null, null, null, null, null, "PKCS12");
        }

        /** TLS switched on with the JVM's trust store and host name verification. */
        public static Tls defaults() {
            return disabled().withEnabled(true);
        }

        public Tls withEnabled(boolean value) {
            return new Tls(
                    value,
                    verifyHostname,
                    caCertificate,
                    trustStore,
                    trustStorePassword,
                    keyStore,
                    keyStorePassword,
                    storeType);
        }

        @Override
        public String toString() {
            return "Tls[enabled=%s, verifyHostname=%s, caCertificate=%s, trustStore=%s, keyStore=%s]"
                    .formatted(enabled, verifyHostname, caCertificate, trustStore, keyStore);
        }
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String name;
        private String uri;
        private String host;
        private Integer port;
        private Integer database;
        private String username;
        private String password;
        private Tls tls = Tls.disabled();
        private Duration connectTimeout = Duration.ofSeconds(10);
        private Duration commandTimeout = Duration.ofSeconds(10);

        private Builder(String name) {
            this.name = name;
        }

        /** {@code redis://user:password@host:port/database}; {@code rediss://} switches TLS on. Excludes the parts below. */
        public Builder uri(String uri) {
            this.uri = uri;
            return this;
        }

        /** Default {@code localhost}. */
        public Builder host(String host) {
            this.host = host;
            return this;
        }

        /** Default 6379. */
        public Builder port(Integer port) {
            this.port = port;
            return this;
        }

        /** Default 0. */
        public Builder database(Integer database) {
            this.database = database;
            return this;
        }

        /** ACL user; needs a password. Default: the default user. */
        public Builder username(String username) {
            this.username = username;
            return this;
        }

        /** Default: none. */
        public Builder password(String password) {
            this.password = password;
            return this;
        }

        public Builder tls(Tls tls) {
            this.tls = Objects.requireNonNull(tls, "tls");
            return this;
        }

        /** Default 10 s. */
        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
            return this;
        }

        /** Default 10 s. */
        public Builder commandTimeout(Duration commandTimeout) {
            this.commandTimeout = commandTimeout;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the configuration is invalid
         */
        public RedisConnectionConfig build() {
            return new RedisConnectionConfig(this);
        }
    }
}
