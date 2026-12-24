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
import com.datastax.oss.driver.api.core.loadbalancing.NodeDistance;
import com.datastax.oss.driver.api.core.loadbalancing.NodeDistanceEvaluator;
import com.datastax.oss.driver.api.core.metadata.Node;
import com.datastax.oss.driver.api.core.ssl.ProgrammaticSslEngineFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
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
import java.util.concurrent.ConcurrentHashMap;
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
 * <p>Thread-safe: the connections are fixed at construction and only read afterwards ({@link CqlSession} is
 * thread-safe); {@link #close()} is synchronized. The registry keeps no other state: no cache, no per-call data.
 */
public final class CassandraSessionRegistry implements AutoCloseable {

    public static final String DEFAULT_NAME = "default";

    private static final Logger LOG = LoggerFactory.getLogger(CassandraSessionRegistry.class);
    private static final int DEFAULT_PORT = 9042;

    /** Most statements a batch may carry: the native protocol counts them in an unsigned short. */
    public static final int MAX_BATCH_STATEMENTS_CEILING = 65_535;

    /** Ceiling of {@code default-timeout} and {@code connect-timeout}. */
    public static final Duration MAX_TIMEOUT = Duration.ofHours(1);

    /** Bounds of {@code max-response-bytes}. */
    public static final int MIN_RESPONSE_BYTES = 64 * 1024;

    public static final int MAX_RESPONSE_BYTES = 256 * 1024 * 1024;

    /**
     * What a response frame may carry on top of {@code max-response-bytes}: the frame header and the result metadata
     * (column names and types), which are not values.
     */
    static final long FRAME_HEADROOM_BYTES = 1024 * 1024;

    /** What a call needs from a connection. */
    public record Connection(
            String name,
            CqlSession session,
            int defaultMaxRows,
            int maxRowsLimit,
            int maxBatchStatements,
            Duration defaultTimeout,
            ConsistencyLevel defaultConsistencyLevel,
            int maxResponseBytes) {}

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
                if (given == null && p.getBeanName() != null && !p.getBeanName().isBlank()) {
                    throw new CassandraConnectorException("Connection '" + name + "': bean-name is resolved by the"
                            + " Spring Boot starter only; without it, pass the session in 'sessions'");
                }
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
                                level,
                                p.getMaxResponseBytes()));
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

    /**
     * The connection {@code name}. A null or blank name fails: the caller decides about the default
     * ({@value #DEFAULT_NAME}) when no name was given at all, so an expression that evaluates to nothing never silently
     * picks the default connection.
     */
    public Connection connection(String name) {
        if (name == null || name.isBlank()) {
            throw new CassandraConnectorException("The connection name is empty; leave the 'connection' input out to"
                    + " use the connection '" + DEFAULT_NAME + "'");
        }
        Connection connection = connections.get(name);
        if (connection == null) {
            throw new CassandraConnectorException(
                    "No Cassandra connection named '" + name + "'; configured: " + connections.keySet());
        }
        return connection;
    }

    /**
     * Closes the sessions this registry built, every one even if another fails to close; the first failure is rethrown
     * with the later ones suppressed. Idempotent.
     */
    @Override
    public synchronized void close() {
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
        if (p.getMaxBatchStatements() < 1 || p.getMaxBatchStatements() > MAX_BATCH_STATEMENTS_CEILING) {
            throw new CassandraConnectorException("Connection '" + name + "': max-batch-statements must be at least 1"
                    + " and at most " + MAX_BATCH_STATEMENTS_CEILING + ", but is " + p.getMaxBatchStatements());
        }
        if (p.getDefaultTimeout() == null) {
            throw new CassandraConnectorException("Connection '" + name + "': default-timeout is required");
        }
        checkTimeout(name, "default-timeout", p.getDefaultTimeout());
        if (p.getConnectTimeout() != null) {
            checkTimeout(name, "connect-timeout", p.getConnectTimeout());
        }
        if (p.getMaxResponseBytes() < MIN_RESPONSE_BYTES || p.getMaxResponseBytes() > MAX_RESPONSE_BYTES) {
            throw new CassandraConnectorException("Connection '" + name + "': max-response-bytes must be at least "
                    + MIN_RESPONSE_BYTES + " (64 KiB) and at most " + MAX_RESPONSE_BYTES + " (256 MiB), but is "
                    + p.getMaxResponseBytes());
        }
    }

    private static void checkTimeout(String name, String property, Duration timeout) {
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(MAX_TIMEOUT) > 0) {
            throw new CassandraConnectorException("Connection '" + name + "': " + property
                    + " must be positive and at most " + MAX_TIMEOUT.toMinutes() + " minutes, but is " + timeout);
        }
    }

    /** Parses a consistency level name, for example {@code LOCAL_QUORUM}; null stays null, blank text fails. */
    static ConsistencyLevel consistencyLevel(String what, String value) {
        if (value == null) {
            return null;
        }
        if (value.isBlank()) {
            throw new CassandraConnectorException(what + " is empty; leave it out for the default");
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
        // clear text to loopback only: a node the driver discovers later (a peer of the contact point) that is not on
        // loopback is never connected to, so clear text never leaves the host
        boolean loopbackGuard = !p.isTls() && !p.isAllowInsecureTransport();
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
        if (loopbackGuard) {
            builder.withNodeDistanceEvaluator(new LoopbackOnlyEvaluator(name));
        }
        ProgrammaticDriverConfigLoaderBuilder config = DriverConfigLoader.programmaticBuilder()
                .withDuration(DefaultDriverOption.REQUEST_TIMEOUT, p.getDefaultTimeout())
                // defence in depth: the values of a result are counted against max-response-bytes by the operations
                // (which also bounds a borrowed session); the frame limit stops an oversized response in the driver
                .withBytes(DefaultDriverOption.PROTOCOL_MAX_FRAME_LENGTH, frameLength(p.getMaxResponseBytes()));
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

    /** The largest response frame a session built for {@code maxResponseBytes} accepts. */
    static long frameLength(int maxResponseBytes) {
        return maxResponseBytes + FRAME_HEADROOM_BYTES;
    }

    /**
     * Keeps a session without TLS on loopback: a node whose address is not a loopback address is {@link
     * NodeDistance#IGNORED} (the driver opens no connection to it), any other node is left to the load balancing policy.
     * Logs one WARN per ignored node.
     */
    static final class LoopbackOnlyEvaluator implements NodeDistanceEvaluator {

        private final String connection;
        private final Set<String> warned = ConcurrentHashMap.newKeySet();

        LoopbackOnlyEvaluator(String connection) {
            this.connection = connection;
        }

        @Override
        public NodeDistance evaluateDistance(Node node, String localDc) {
            SocketAddress address = node.getEndPoint().resolve();
            if (isLoopback(address)) {
                return null;
            }
            if (warned.add(String.valueOf(address))) {
                LOG.warn(
                        "Cassandra connection '{}' ignores the node {}: without tls only loopback nodes are used;"
                                + " set tls=true, or allow-insecure-transport=true to accept clear text transport",
                        connection,
                        address);
            }
            return NodeDistance.IGNORED;
        }
    }

    static boolean isLoopback(SocketAddress address) {
        if (address instanceof InetSocketAddress inet) {
            return inet.getAddress() != null ? inet.getAddress().isLoopbackAddress() : isLoopback(inet.getHostString());
        }
        return false;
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
