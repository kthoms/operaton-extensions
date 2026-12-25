/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import io.github.kthoms.operaton.connector.neo4j.internal.LongText;
import io.github.kthoms.operaton.connector.neo4j.internal.RedactedCause;
import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.neo4j.driver.AuthToken;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named Neo4j connections of an engine. Drivers built from {@link Neo4jConnectionProperties} are owned and closed
 * by {@link #close()}; drivers passed in are borrowed and never closed. Settings are validated at construction, so an
 * invalid connection stops the startup; connecting itself is lazy (the driver opens connections on the first call), so
 * the engine starts while Neo4j is down and the first call fails after the connect timeout.
 *
 * <p>Thread-safe: immutable after construction ({@link Driver} is thread-safe).
 */
public final class Neo4jDriverRegistry implements AutoCloseable {

    public static final String DEFAULT_NAME = "default";

    private static final Logger LOG = LoggerFactory.getLogger(Neo4jDriverRegistry.class);
    private static final Set<String> SCHEMES = Set.of("bolt", "bolt+s", "bolt+ssc", "neo4j", "neo4j+s", "neo4j+ssc");

    /** What a call needs from a connection. */
    public record Connection(
            String name,
            Driver driver,
            String database,
            int defaultMaxRows,
            int maxRowsLimit,
            Duration defaultTimeout,
            Duration callTimeout,
            int maxDepth,
            int maxValues,
            int stringVariableLimit) {}

    private final Map<String, Connection> connections = new LinkedHashMap<>();
    private final List<Driver> owned = new ArrayList<>();

    /**
     * @param properties connections by name; one with a {@code uri} gets a driver built by the registry
     * @param drivers ready drivers by name; their properties entry (optional) supplies database and limits only
     */
    public Neo4jDriverRegistry(Map<String, Neo4jConnectionProperties> properties, Map<String, Driver> drivers) {
        Set<String> names = new LinkedHashSet<>(properties.keySet());
        names.addAll(drivers.keySet());
        try {
            for (String name : names) {
                Neo4jConnectionProperties configured = properties.get(name);
                if (properties.containsKey(name) && configured == null) {
                    throw new Neo4jConnectorException("Connection '" + name + "' has no configuration");
                }
                // snapshot first: validate and build from the copy, so a later change of the caller's bean has no
                // effect
                Neo4jConnectionProperties p = configured == null ? new Neo4jConnectionProperties() : configured.copy();
                Driver given = drivers.get(name);
                boolean hasUri = p.getUri() != null && !p.getUri().isBlank();
                if (given != null && hasUri) {
                    throw new Neo4jConnectorException(
                            "Connection '" + name + "': give either a uri or a driver, not both");
                }
                if (given == null && !hasUri) {
                    throw new Neo4jConnectorException("Connection '" + name + "': a uri is required"
                            + " (operaton.extensions.connector.neo4j.connections." + name + ".uri)");
                }
                validateLimits(name, p);
                Driver driver = given;
                if (given != null) {
                    rejectDriverSettings(name, p);
                } else {
                    driver = build(name, p);
                    owned.add(driver);
                }
                connections.put(
                        name,
                        new Connection(
                                name,
                                driver,
                                blankToNull(p.getDatabase()),
                                p.getDefaultMaxRows(),
                                p.getMaxRowsLimit(),
                                p.getDefaultTimeout(),
                                p.resolvedCallTimeout(),
                                p.getMaxDepth(),
                                p.getMaxValues(),
                                p.getStringVariableLimit()));
            }
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** A borrowed driver is configured by its owner: a setting that would configure the driver is an error here. */
    private static void rejectDriverSettings(String name, Neo4jConnectionProperties p) {
        List<String> ignored = new ArrayList<>();
        if (p.getUsername() != null) {
            ignored.add("username");
        }
        if (p.getPassword() != null) {
            ignored.add("password");
        }
        if (p.getBearerToken() != null) {
            ignored.add("bearer-token");
        }
        if (p.getTls() != null) {
            ignored.add("tls");
        }
        if (p.getTlsCaFile() != null) {
            ignored.add("tls-ca-file");
        }
        if (p.isTlsAllowInvalidHostnames()) {
            ignored.add("tls-allow-invalid-hostnames");
        }
        if (p.isAllowPlaintext()) {
            ignored.add("allow-plaintext");
        }
        if (p.getMaxPoolSize() != null) {
            ignored.add("max-pool-size");
        }
        if (p.getMaxConnectionLifetime() != null) {
            ignored.add("max-connection-lifetime");
        }
        if (p.getApplicationName() != null) {
            ignored.add("application-name");
        }
        if (!p.getConnectTimeout().equals(Neo4jConnectionProperties.DEFAULT_CONNECT_TIMEOUT)) {
            ignored.add("connect-timeout");
        }
        if (!p.getConnectionAcquisitionTimeout().equals(Neo4jConnectionProperties.DEFAULT_ACQUISITION_TIMEOUT)) {
            ignored.add("connection-acquisition-timeout");
        }
        if (!p.getMaxTransactionRetryTime().equals(Neo4jConnectionProperties.DEFAULT_MAX_RETRY_TIME)) {
            ignored.add("max-transaction-retry-time");
        }
        if (!ignored.isEmpty()) {
            throw new Neo4jConnectorException("Connection '" + name + "' uses a Driver that is configured elsewhere;"
                    + " these settings would have no effect and are rejected: " + ignored);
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
            throw new Neo4jConnectorException(
                    "No Neo4j connection named '" + effective + "'; configured: " + connections.keySet());
        }
        return connection;
    }

    /** Closes the drivers this registry built. Idempotent. */
    @Override
    public void close() {
        for (Driver driver : owned) {
            driver.close();
        }
        owned.clear();
    }

    private static void validateLimits(String name, Neo4jConnectionProperties p) {
        if (p.getMaxRowsLimit() < 1) {
            throw new Neo4jConnectorException("Connection '" + name + "': max-rows-limit must be at least 1");
        }
        if (p.getDefaultMaxRows() < 1 || p.getDefaultMaxRows() > p.getMaxRowsLimit()) {
            throw new Neo4jConnectorException("Connection '" + name + "': default-max-rows must be between 1 and"
                    + " max-rows-limit (" + p.getMaxRowsLimit() + "), was " + p.getDefaultMaxRows());
        }
        positive(name, "default-timeout", p.getDefaultTimeout());
        if (p.getCallTimeout() != null) {
            positive(name, "call-timeout", p.getCallTimeout());
            if (p.getCallTimeout().compareTo(p.getDefaultTimeout()) < 0) {
                throw new Neo4jConnectorException("Connection '" + name + "': call-timeout ("
                        + p.getCallTimeout() + ") must not be shorter than default-timeout (" + p.getDefaultTimeout()
                        + ")");
            }
        }
        if (p.getMaxDepth() < 1) {
            throw new Neo4jConnectorException("Connection '" + name + "': max-depth must be at least 1");
        }
        if (p.getMaxValues() < 1) {
            throw new Neo4jConnectorException("Connection '" + name + "': max-values must be at least 1");
        }
        try {
            LongText.checkLimit(p.getStringVariableLimit());
        } catch (Neo4jConnectorException e) {
            throw new Neo4jConnectorException("Connection '" + name + "': " + e.getMessage(), e);
        }
        if (p.getMaxPoolSize() != null && p.getMaxPoolSize() < 1) {
            throw new Neo4jConnectorException("Connection '" + name + "': max-pool-size must be at least 1");
        }
        positive(name, "connect-timeout", p.getConnectTimeout());
        positive(name, "connection-acquisition-timeout", p.getConnectionAcquisitionTimeout());
        positive(name, "max-transaction-retry-time", p.getMaxTransactionRetryTime());
        if (p.getMaxConnectionLifetime() != null) {
            positive(name, "max-connection-lifetime", p.getMaxConnectionLifetime());
        }
    }

    private static void positive(String name, String setting, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new Neo4jConnectorException("Connection '" + name + "': " + setting + " must be positive");
        }
    }

    private static Driver build(String name, Neo4jConnectionProperties p) {
        URI uri;
        try {
            uri = new URI(p.getUri().trim());
        } catch (java.net.URISyntaxException e) {
            // the message of the exception quotes the URI, which can carry a secret: leave it out
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': the uri is not a valid URI", new RedactedCause(e));
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!SCHEMES.contains(scheme)) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': the uri scheme must be one of " + new java.util.TreeSet<>(SCHEMES));
        }
        if (uri.getHost() == null) {
            throw new Neo4jConnectorException("Connection '" + name + "': the uri has no host");
        }
        if (uri.getUserInfo() != null) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': credentials do not belong in the uri; use username and password");
        }
        boolean schemeTls = scheme.endsWith("+s") || scheme.endsWith("+ssc");
        boolean hasCa = p.getTlsCaFile() != null && !p.getTlsCaFile().isBlank();
        if (schemeTls && (p.getTls() != null || hasCa || p.isTlsAllowInvalidHostnames())) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': the scheme '" + scheme
                            + "' decides TLS; tls, tls-ca-file and tls-allow-invalid-hostnames apply to bolt:// and neo4j:// only");
        }
        boolean encrypted = schemeTls || Boolean.TRUE.equals(p.getTls()) || (p.getTls() == null && hasCa);
        if (Boolean.FALSE.equals(p.getTls()) && (hasCa || p.isTlsAllowInvalidHostnames())) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': tls-ca-file / tls-allow-invalid-hostnames need TLS, but tls is false");
        }
        if (p.isTlsAllowInvalidHostnames() && !encrypted) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': tls-allow-invalid-hostnames needs TLS, but tls is off");
        }
        if (!encrypted && !loopback(uri.getHost())) {
            if (!p.isAllowPlaintext()) {
                throw new Neo4jConnectorException("Connection '" + name + "': the uri points to a host that is not"
                        + " loopback and TLS is off, so credentials and data would cross the network in clear; use"
                        + " neo4j+s:// or tls=true, or set allow-plaintext=true");
            }
            LOG.warn("Neo4j connection '{}' sends credentials and data without TLS to a non-loopback host", name);
        }
        if (scheme.endsWith("+ssc")) {
            LOG.warn("Neo4j connection '{}' accepts any server certificate (scheme {})", name, scheme);
        }
        if (p.isTlsAllowInvalidHostnames()) {
            LOG.warn("Neo4j connection '{}' does not verify the host name of the server certificate", name);
        }

        AuthToken auth = authToken(name, p);
        Config.ConfigBuilder config = Config.builder()
                .withConnectionTimeout(p.getConnectTimeout().toMillis(), TimeUnit.MILLISECONDS)
                .withConnectionAcquisitionTimeout(
                        p.getConnectionAcquisitionTimeout().toMillis(), TimeUnit.MILLISECONDS)
                .withMaxTransactionRetryTime(p.getMaxTransactionRetryTime().toMillis(), TimeUnit.MILLISECONDS)
                .withTelemetryDisabled(true);
        if (p.getMaxPoolSize() != null) {
            config.withMaxConnectionPoolSize(p.getMaxPoolSize());
        }
        if (p.getMaxConnectionLifetime() != null) {
            config.withMaxConnectionLifetime(p.getMaxConnectionLifetime().toMillis(), TimeUnit.MILLISECONDS);
        }
        if (p.getApplicationName() != null && !p.getApplicationName().isBlank()) {
            config.withUserAgent(p.getApplicationName());
        }
        if (!schemeTls) {
            if (encrypted) {
                config.withEncryption();
                Config.TrustStrategy trust = hasCa
                        ? Config.TrustStrategy.trustCustomCertificateSignedBy(caFile(name, p.getTlsCaFile()))
                        : Config.TrustStrategy.trustSystemCertificates();
                if (p.isTlsAllowInvalidHostnames()) {
                    trust = trust.withoutHostnameVerification();
                }
                config.withTrustStrategy(trust);
            } else {
                config.withoutEncryption();
            }
        }
        Driver driver;
        try {
            driver = GraphDatabase.driver(uri, auth, config.build());
        } catch (RuntimeException e) {
            // driver messages can quote the uri
            LOG.debug("Neo4j connection '{}': cannot create the driver", name, e);
            // the cause is a copy that carries class names only: the driver's message can quote the uri
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': cannot create the driver ("
                            + e.getClass().getSimpleName() + ")",
                    new RedactedCause(e));
        }
        LOG.info(
                "Neo4j connection '{}' configured (scheme {}, database {})",
                name,
                scheme,
                blankToNull(p.getDatabase()) == null ? "home" : p.getDatabase());
        return driver;
    }

    private static AuthToken authToken(String name, Neo4jConnectionProperties p) {
        boolean hasUser = p.getUsername() != null && !p.getUsername().isBlank();
        boolean hasPassword = p.getPassword() != null;
        boolean hasToken = p.getBearerToken() != null && !p.getBearerToken().isBlank();
        if (hasUser != hasPassword) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': username and password must be given together");
        }
        if (hasUser && hasToken) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': give username and password or a bearer-token, not both");
        }
        if (hasUser) {
            return AuthTokens.basic(p.getUsername(), p.getPassword());
        }
        if (hasToken) {
            return AuthTokens.bearer(p.getBearerToken());
        }
        return AuthTokens.none();
    }

    private static File caFile(String name, String path) {
        Path file = Path.of(path);
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            throw new Neo4jConnectorException(
                    "Connection '" + name + "': tls-ca-file '" + path + "' is not a readable file");
        }
        return file.toFile();
    }

    private static boolean loopback(String host) {
        // only literal loopback addresses: a DNS name such as 127.example.org is a remote host
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}")
                || h.equals("[::1]")
                || h.equals("::1")
                || h.equals("[0:0:0:0:0:0:0:1]")
                || h.equals("0:0:0:0:0:0:0:1");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
