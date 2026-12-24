/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import com.datastax.oss.driver.api.core.ConsistencyLevel;
import com.datastax.oss.driver.api.core.CqlIdentifier;
import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.CqlSessionBuilder;
import com.datastax.oss.driver.api.core.DefaultConsistencyLevel;
import com.datastax.oss.driver.api.core.config.DefaultDriverOption;
import com.datastax.oss.driver.api.core.config.DriverConfigLoader;
import com.datastax.oss.driver.api.core.config.ProgrammaticDriverConfigLoaderBuilder;
import com.datastax.oss.driver.api.core.ssl.ProgrammaticSslEngineFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named Cassandra connections of an engine. Sessions built from {@link CassandraConnectionProperties} are owned and
 * closed by {@link #close()}; sessions passed in are borrowed and never closed. Settings are validated at construction,
 * so an invalid connection stops the startup. A session the registry builds connects at construction: when no contact
 * point answers, the driver fails and so does the construction, with a message that names the connection.
 *
 * <p>Thread-safe: immutable after construction ({@link CqlSession} is thread-safe).
 */
public final class CassandraSessionRegistry implements AutoCloseable {

    public static final String DEFAULT_NAME = "default";

    private static final Logger LOG = LoggerFactory.getLogger(CassandraSessionRegistry.class);
    private static final int DEFAULT_PORT = 9042;

    /** What a call needs from a connection. */
    public record Connection(
            String name,
            CqlSession session,
            int defaultMaxRows,
            int maxRowsLimit,
            int maxBatchStatements,
            Duration defaultTimeout,
            ConsistencyLevel defaultConsistencyLevel) {}

    private final Map<String, Connection> connections = new LinkedHashMap<>();
    private final List<CqlSession> owned = new ArrayList<>();

    /**
     * @param properties connections by name; one with contact points gets a session built by the registry
     * @param sessions ready sessions by name; their properties entry (optional) supplies the defaults only
     */
    public CassandraSessionRegistry(
            Map<String, CassandraConnectionProperties> properties, Map<String, CqlSession> sessions) {
        Set<String> names = new LinkedHashSet<>(properties.keySet());
        names.addAll(sessions.keySet());
        try {
            for (String name : names) {
                CassandraConnectionProperties configured = properties.get(name);
                if (properties.containsKey(name) && configured == null) {
                    throw new CassandraConnectorException("Connection '" + name + "' has no configuration");
                }
                // snapshot first: validate and build from the copy, so a later change of the caller's bean has no
                // effect
                CassandraConnectionProperties p =
                        configured == null ? new CassandraConnectionProperties() : configured.copy();
                CqlSession given = sessions.get(name);
                boolean hasContactPoints = !p.getContactPoints().isEmpty();
                if (given != null && hasContactPoints) {
                    throw new CassandraConnectorException(
                            "Connection '" + name + "': give either contact points or a session, not both");
                }
                if (given == null && !hasContactPoints) {
                    throw new CassandraConnectorException("Connection '" + name + "': contact-points are required"
                            + " (operaton.extensions.connector.cassandra.connections." + name + ".contact-points)");
                }
                validateLimits(name, p);
                ConsistencyLevel level = consistencyLevel(
                        "Connection '" + name + "': default-consistency-level", p.getDefaultConsistencyLevel());
                CqlSession session;
                if (given != null) {
                    rejectSessionSettings(name, p);
                    session = given;
                } else {
                    session = build(name, p, level);
                    owned.add(session);
                }
                connections.put(
                        name,
                        new Connection(
                                name,
                                session,
                                p.getDefaultMaxRows(),
                                p.getMaxRowsLimit(),
                                p.getMaxBatchStatements(),
                                p.getDefaultTimeout(),
                                level));
            }
        } catch (RuntimeException e) {
            try {
                close();
            } catch (RuntimeException closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    /** A borrowed session is configured by its owner: a setting that would configure the session is an error here. */
    private static void rejectSessionSettings(String name, CassandraConnectionProperties p) {
        List<String> ignored = new ArrayList<>();
        if (p.getLocalDatacenter() != null) {
            ignored.add("local-datacenter");
        }
        if (p.getKeyspace() != null) {
            ignored.add("keyspace");
        }
        if (p.getUsername() != null) {
            ignored.add("username");
        }
        if (p.getPassword() != null) {
            ignored.add("password");
        }
        if (p.isTls()) {
            ignored.add("tls");
        }
        if (p.getTlsCaFile() != null) {
            ignored.add("tls-ca-file");
        }
        if (p.isTlsAllowInvalidHostnames()) {
            ignored.add("tls-allow-invalid-hostnames");
        }
        if (p.isAllowInsecureTransport()) {
            ignored.add("allow-insecure-transport");
        }
        if (p.getConnectTimeout() != null) {
            ignored.add("connect-timeout");
        }
        if (!ignored.isEmpty()) {
            throw new CassandraConnectorException("Connection '" + name + "' uses a CqlSession that is configured"
                    + " elsewhere; these settings would have no effect and are rejected: " + ignored);
        }
    }

    public Collection<String> names() {
        return List.copyOf(connections.keySet());
    }

    /** The connection {@code name}; a null name means {@value #DEFAULT_NAME}. */
    public Connection connection(String name) {
        String effective = name == null || name.isBlank() ? DEFAULT_NAME : name;
        Connection connection = connections.get(effective);
        if (connection == null) {
            throw new CassandraConnectorException(
                    "No Cassandra connection named '" + effective + "'; configured: " + connections.keySet());
        }
        return connection;
    }

    /**
     * Closes the sessions this registry built, every one even if another fails to close; the first failure is rethrown
     * with the later ones suppressed. Idempotent.
     */
    @Override
    public void close() {
        List<CqlSession> sessions = List.copyOf(owned);
        owned.clear();
        closeAll(sessions);
    }

    /** Closes every session; the first failure is rethrown after the last one, with the others suppressed. */
    static void closeAll(List<CqlSession> sessions) {
        RuntimeException failure = null;
        for (CqlSession session : sessions) {
            try {
                session.close();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static void validateLimits(String name, CassandraConnectionProperties p) {
        if (p.getDefaultMaxRows() < 1) {
            throw new CassandraConnectorException(
                    "Connection '" + name + "': default-max-rows must be at least 1, but is " + p.getDefaultMaxRows());
        }
        if (p.getMaxRowsLimit() < 1 || p.getMaxRowsLimit() == Integer.MAX_VALUE) {
            throw new CassandraConnectorException("Connection '" + name
                    + "': max-rows-limit must be at least 1 and below " + Integer.MAX_VALUE + ", but is "
                    + p.getMaxRowsLimit());
        }
        if (p.getDefaultMaxRows() > p.getMaxRowsLimit()) {
            throw new CassandraConnectorException("Connection '" + name + "': default-max-rows ("
                    + p.getDefaultMaxRows() + ") is above max-rows-limit (" + p.getMaxRowsLimit() + ")");
        }
        if (p.getMaxBatchStatements() < 1) {
            throw new CassandraConnectorException("Connection '" + name
                    + "': max-batch-statements must be at least 1, but is " + p.getMaxBatchStatements());
        }
        if (p.getDefaultTimeout() == null
                || p.getDefaultTimeout().isZero()
                || p.getDefaultTimeout().isNegative()) {
            throw new CassandraConnectorException("Connection '" + name + "': default-timeout must be positive");
        }
        if (p.getConnectTimeout() != null
                && (p.getConnectTimeout().isZero() || p.getConnectTimeout().isNegative())) {
            throw new CassandraConnectorException("Connection '" + name + "': connect-timeout must be positive");
        }
    }

    /** Parses a consistency level name, for example {@code LOCAL_QUORUM}; null stays null. */
    static ConsistencyLevel consistencyLevel(String what, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return DefaultConsistencyLevel.valueOf(
                    value.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            // the exception is not chained: its text quotes the value
            throw new CassandraConnectorException(what + ": unknown consistency level; supported: "
                    + Arrays.toString(DefaultConsistencyLevel.values()));
        }
    }

    private static CqlSession build(String name, CassandraConnectionProperties p, ConsistencyLevel level) {
        if (p.getLocalDatacenter() == null || p.getLocalDatacenter().isBlank()) {
            throw new CassandraConnectorException("Connection '" + name + "': local-datacenter is required"
                    + " (operaton.extensions.connector.cassandra.connections." + name + ".local-datacenter)");
        }
        List<InetSocketAddress> addresses = new ArrayList<>();
        for (String contactPoint : p.getContactPoints()) {
            addresses.add(address(name, contactPoint));
        }
        boolean loopbackOnly = addresses.stream().allMatch(a -> isLoopback(a.getHostString()));
        if (!p.isTls() && !loopbackOnly) {
            if (!p.isAllowInsecureTransport()) {
                throw new CassandraConnectorException("Connection '" + name + "': contact points other than loopback"
                        + " need tls=true; set allow-insecure-transport=true to accept clear text transport");
            }
            LOG.warn(
                    "Cassandra connection '{}' uses clear text transport to a non-loopback host (allow-insecure-transport)",
                    name);
        }
        boolean hasUser = p.getUsername() != null && !p.getUsername().isBlank();
        if (hasUser != (p.getPassword() != null)) {
            throw new CassandraConnectorException(
                    "Connection '" + name + "': username and password must be given together");
        }
        if (!p.isTls() && (p.getTlsCaFile() != null || p.isTlsAllowInvalidHostnames())) {
            throw new CassandraConnectorException(
                    "Connection '" + name + "': tls-ca-file / tls-allow-invalid-hostnames need tls=true");
        }
        if (p.getKeyspace() != null && !p.getKeyspace().isBlank()) {
            try {
                CqlIdentifier.fromCql(p.getKeyspace());
            } catch (IllegalArgumentException e) {
                throw new CassandraConnectorException(
                        "Connection '" + name + "': keyspace is not a valid CQL identifier", e);
            }
        }

        CqlSessionBuilder builder =
                CqlSession.builder().addContactPoints(addresses).withLocalDatacenter(p.getLocalDatacenter());
        if (p.getKeyspace() != null && !p.getKeyspace().isBlank()) {
            builder.withKeyspace(p.getKeyspace());
        }
        if (hasUser) {
            builder.withAuthCredentials(p.getUsername(), p.getPassword());
        }
        if (p.isTls()) {
            SSLContext context = sslContext(name, p.getTlsCaFile());
            if (p.isTlsAllowInvalidHostnames()) {
                LOG.warn("Cassandra connection '{}' does not verify host names (tls-allow-invalid-hostnames)", name);
            }
            builder.withSslEngineFactory(
                    new ProgrammaticSslEngineFactory(context, null, !p.isTlsAllowInvalidHostnames()));
        }
        ProgrammaticDriverConfigLoaderBuilder config = DriverConfigLoader.programmaticBuilder()
                .withDuration(DefaultDriverOption.REQUEST_TIMEOUT, p.getDefaultTimeout());
        if (p.getConnectTimeout() != null) {
            config.withDuration(DefaultDriverOption.CONNECTION_CONNECT_TIMEOUT, p.getConnectTimeout());
        }
        if (level != null) {
            config.withString(DefaultDriverOption.REQUEST_CONSISTENCY, level.name());
        }
        builder.withConfigLoader(config.build());
        try {
            CqlSession session = builder.build();
            LOG.info(
                    "Cassandra connection '{}' established (keyspace {})",
                    name,
                    p.getKeyspace() == null ? "per statement" : p.getKeyspace());
            return session;
        } catch (RuntimeException e) {
            // the driver's text lists node addresses and what the server answered: log it, keep it out of the message
            LOG.error("Cassandra connection '{}': cannot create the session", name, e);
            throw new CassandraConnectorException("Connection '" + name + "': cannot create the session ("
                    + e.getClass().getSimpleName() + "); the cause is in the log of "
                    + CassandraSessionRegistry.class.getName());
        }
    }

    /** {@code host}, {@code host:port} or {@code [ipv6]:port}; the host is resolved by the driver at connect time. */
    static InetSocketAddress address(String name, String contactPoint) {
        String text = contactPoint == null ? "" : contactPoint.trim();
        String host;
        int port = DEFAULT_PORT;
        if (text.startsWith("[")) {
            int end = text.indexOf(']');
            if (end < 0) {
                throw new CassandraConnectorException(
                        "Connection '" + name + "': contact point '" + contactPoint + "' has an unclosed '['");
            }
            host = text.substring(1, end);
            String rest = text.substring(end + 1);
            if (!rest.isEmpty()) {
                port = port(name, contactPoint, rest.startsWith(":") ? rest.substring(1) : "x");
            }
        } else if (text.indexOf(':') != text.lastIndexOf(':')) {
            throw new CassandraConnectorException("Connection '" + name + "': contact point '" + contactPoint
                    + "' has several ':'; write an IPv6 address as [address]:port");
        } else if (text.contains(":")) {
            host = text.substring(0, text.indexOf(':'));
            port = port(name, contactPoint, text.substring(text.indexOf(':') + 1));
        } else {
            host = text;
        }
        if (host.isBlank()) {
            throw new CassandraConnectorException(
                    "Connection '" + name + "': contact point '" + contactPoint + "' has no host");
        }
        return InetSocketAddress.createUnresolved(host, port);
    }

    private static int port(String name, String contactPoint, String text) {
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw new NumberFormatException(text);
            }
            return port;
        } catch (NumberFormatException e) {
            throw new CassandraConnectorException(
                    "Connection '" + name + "': contact point '" + contactPoint + "' has an invalid port", e);
        }
    }

    static boolean isLoopback(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.equals("::1") || h.matches("127(\\.\\d{1,3}){3}");
    }

    private static SSLContext sslContext(String name, String caFile) {
        try {
            if (caFile == null || caFile.isBlank()) {
                return SSLContext.getDefault();
            }
            try (InputStream in = Files.newInputStream(Path.of(caFile))) {
                KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
                trust.load(null, null);
                int i = 0;
                for (Certificate certificate :
                        CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                    trust.setCertificateEntry("ca-" + i++, certificate);
                }
                if (i == 0) {
                    throw new CassandraConnectorException(
                            "Connection '" + name + "': tls-ca-file contains no certificate");
                }
                TrustManagerFactory factory =
                        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                factory.init(trust);
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, factory.getTrustManagers(), null);
                return context;
            }
        } catch (IOException | GeneralSecurityException e) {
            throw new CassandraConnectorException(
                    "Connection '" + name + "': cannot set up TLS"
                            + (caFile == null ? "" : " from tls-ca-file '" + caFile + "'") + ": " + e.getMessage(),
                    e);
        }
    }
}
