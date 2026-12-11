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
package io.github.kthoms.operaton.connector.mongodb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoCredential;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named MongoDB connections of an engine. Clients built from {@link MongoConnectionProperties} are owned and closed
 * by {@link #close()}; clients passed in are borrowed and never closed. Settings are validated at construction, so an
 * invalid connection stops the startup; connecting itself is lazy (the driver monitors servers in the background), so
 * the engine starts while MongoDB is down and the first call fails after the server selection timeout.
 *
 * <p>Thread-safe: immutable after construction ({@link MongoClient} is thread-safe).
 */
public final class MongoClientRegistry implements AutoCloseable {

    public static final String DEFAULT_NAME = "default";

    private static final Logger LOG = LoggerFactory.getLogger(MongoClientRegistry.class);

    /** What a call needs from a connection. */
    public record Connection(
            String name,
            MongoClient client,
            String database,
            int defaultMaxDocuments,
            Duration defaultTimeout,
            boolean allowServerSideJavaScript,
            boolean allowWriteStages) {}

    private final Map<String, Connection> connections = new LinkedHashMap<>();
    private final List<MongoClient> owned = new ArrayList<>();

    /**
     * @param properties connections by name; one with a {@code uri} gets a client built by the registry
     * @param clients ready clients by name; their properties entry (optional) supplies database, defaults only
     */
    public MongoClientRegistry(Map<String, MongoConnectionProperties> properties, Map<String, MongoClient> clients) {
        Set<String> names = new java.util.LinkedHashSet<>(properties.keySet());
        names.addAll(clients.keySet());
        try {
            for (String name : names) {
                MongoConnectionProperties configured = properties.get(name);
                if (properties.containsKey(name) && configured == null) {
                    throw new MongoConnectorException("Connection '" + name + "' has no configuration");
                }
                // snapshot first: validate and build from the copy, so a later change of the caller's bean has no
                // effect
                MongoConnectionProperties p = configured == null ? new MongoConnectionProperties() : configured.copy();
                MongoClient given = clients.get(name);
                boolean hasUri = p.getUri() != null && !p.getUri().isBlank();
                if (given != null && hasUri) {
                    throw new MongoConnectorException(
                            "Connection '" + name + "': give either a uri or a client, not both");
                }
                if (given == null && !hasUri) {
                    throw new MongoConnectorException("Connection '" + name + "': a uri is required"
                            + " (operaton.extensions.connector.mongodb.connections." + name + ".uri)");
                }
                validateLimits(name, p);
                if (given != null) {
                    rejectClientSettings(name, p);
                    connections.put(
                            name,
                            new Connection(
                                    name,
                                    given,
                                    blankToNull(p.getDatabase()),
                                    p.getDefaultMaxDocuments(),
                                    p.getDefaultTimeout(),
                                    p.isAllowServerSideJavaScript(),
                                    p.isAllowWriteStages()));
                } else {
                    BuiltClient built = build(name, p);
                    owned.add(built.client());
                    connections.put(
                            name,
                            new Connection(
                                    name,
                                    built.client(),
                                    built.database(),
                                    p.getDefaultMaxDocuments(),
                                    p.getDefaultTimeout(),
                                    p.isAllowServerSideJavaScript(),
                                    p.isAllowWriteStages()));
                }
            }
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** A borrowed client is configured by its owner: a setting that would configure the client is an error here. */
    private static void rejectClientSettings(String name, MongoConnectionProperties p) {
        List<String> ignored = new ArrayList<>();
        if (p.getUsername() != null) {
            ignored.add("username");
        }
        if (p.getPassword() != null) {
            ignored.add("password");
        }
        if (p.getAuthSource() != null) {
            ignored.add("auth-source");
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
        if (p.getMaxPoolSize() != null) {
            ignored.add("max-pool-size");
        }
        if (p.getMinPoolSize() != null) {
            ignored.add("min-pool-size");
        }
        if (p.getConnectTimeout() != null) {
            ignored.add("connect-timeout");
        }
        if (p.getSocketTimeout() != null) {
            ignored.add("socket-timeout");
        }
        if (p.getServerSelectionTimeout() != null) {
            ignored.add("server-selection-timeout");
        }
        if (p.getApplicationName() != null) {
            ignored.add("application-name");
        }
        if (!ignored.isEmpty()) {
            throw new MongoConnectorException("Connection '" + name + "' uses a MongoClient that is configured"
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
            throw new MongoConnectorException(
                    "No MongoDB connection named '" + effective + "'; configured: " + connections.keySet());
        }
        return connection;
    }

    /** Closes the clients this registry built. Idempotent. */
    @Override
    public void close() {
        for (MongoClient client : owned) {
            client.close();
        }
        owned.clear();
    }

    private record BuiltClient(MongoClient client, String database) {}

    private static void validateLimits(String name, MongoConnectionProperties p) {
        if (p.getDefaultMaxDocuments() < 0) {
            throw new MongoConnectorException("Connection '" + name + "': default-max-documents must not be negative");
        }
        if (p.getDefaultTimeout() == null || p.getDefaultTimeout().isNegative()) {
            throw new MongoConnectorException("Connection '" + name + "': default-timeout must not be negative");
        }
        if (p.getMaxPoolSize() != null && p.getMaxPoolSize() < 1) {
            throw new MongoConnectorException("Connection '" + name + "': max-pool-size must be at least 1");
        }
        if (p.getMinPoolSize() != null && p.getMinPoolSize() < 0) {
            throw new MongoConnectorException("Connection '" + name + "': min-pool-size must not be negative");
        }
        if (p.getMaxPoolSize() != null && p.getMinPoolSize() != null && p.getMinPoolSize() > p.getMaxPoolSize()) {
            throw new MongoConnectorException("Connection '" + name + "': min-pool-size exceeds max-pool-size");
        }
    }

    private static BuiltClient build(String name, MongoConnectionProperties p) {
        ConnectionString connectionString;
        try {
            connectionString = new ConnectionString(p.getUri());
        } catch (IllegalArgumentException e) {
            throw new MongoConnectorException("Connection '" + name + "': invalid uri: " + e.getMessage(), e);
        }
        MongoClientSettings.Builder settings = MongoClientSettings.builder().applyConnectionString(connectionString);

        boolean hasUser = p.getUsername() != null && !p.getUsername().isBlank();
        if (hasUser != (p.getPassword() != null)) {
            throw new MongoConnectorException(
                    "Connection '" + name + "': username and password must be given together");
        }
        if (hasUser) {
            if (connectionString.getCredential() != null) {
                throw new MongoConnectorException("Connection '" + name
                        + "': credentials are in the uri and in username/password; use one of them");
            }
            String source = firstNonBlank(
                    p.getAuthSource(),
                    authSourceOf(p.getUri()),
                    firstNonBlank(connectionString.getDatabase(), null, "admin"));
            settings.credential(MongoCredential.createCredential(
                    p.getUsername(), source, p.getPassword().toCharArray()));
        } else if (p.getAuthSource() != null && connectionString.getCredential() == null) {
            throw new MongoConnectorException("Connection '" + name + "': auth-source without credentials");
        }

        SSLContext tlsContext =
                p.getTlsCaFile() == null || p.getTlsCaFile().isBlank() ? null : sslContext(name, p.getTlsCaFile());
        if (p.getTls() != null || tlsContext != null || p.isTlsAllowInvalidHostnames()) {
            boolean enabled = p.getTls() != null
                    ? p.getTls()
                    : (tlsContext != null
                            || Boolean.TRUE.equals(connectionString.getSslEnabled())
                            || p.getUri().startsWith("mongodb+srv://"));
            if (!enabled && (tlsContext != null || p.isTlsAllowInvalidHostnames())) {
                throw new MongoConnectorException("Connection '" + name
                        + "': tls-ca-file / tls-allow-invalid-hostnames need TLS, but tls is off");
            }
            settings.applyToSslSettings(b -> {
                b.enabled(enabled);
                if (enabled) {
                    b.invalidHostNameAllowed(p.isTlsAllowInvalidHostnames());
                    if (tlsContext != null) {
                        b.context(tlsContext);
                    }
                }
            });
        }
        if (p.getMaxPoolSize() != null || p.getMinPoolSize() != null) {
            settings.applyToConnectionPoolSettings(b -> {
                if (p.getMaxPoolSize() != null) {
                    b.maxSize(p.getMaxPoolSize());
                }
                if (p.getMinPoolSize() != null) {
                    b.minSize(p.getMinPoolSize());
                }
            });
        }
        if (p.getConnectTimeout() != null || p.getSocketTimeout() != null) {
            settings.applyToSocketSettings(b -> {
                if (p.getConnectTimeout() != null) {
                    b.connectTimeout((int) p.getConnectTimeout().toMillis(), TimeUnit.MILLISECONDS);
                }
                if (p.getSocketTimeout() != null) {
                    b.readTimeout((int) p.getSocketTimeout().toMillis(), TimeUnit.MILLISECONDS);
                }
            });
        }
        if (p.getServerSelectionTimeout() != null) {
            settings.applyToClusterSettings(
                    b -> b.serverSelectionTimeout(p.getServerSelectionTimeout().toMillis(), TimeUnit.MILLISECONDS));
        }
        if (p.getApplicationName() != null) {
            settings.applicationName(p.getApplicationName());
        }
        String database = firstNonBlank(p.getDatabase(), connectionString.getDatabase(), null);
        MongoClient client;
        try {
            client = MongoClients.create(settings.build());
        } catch (RuntimeException e) {
            throw new MongoConnectorException(
                    "Connection '" + name + "': cannot create the client: " + e.getMessage(), e);
        }
        LOG.info("MongoDB connection '{}' configured (database {})", name, database == null ? "per call" : database);
        return new BuiltClient(client, database);
    }

    /** The {@code authSource} option of the URI, or null; the driver does not expose it for a URI without user. */
    static String authSourceOf(String uri) {
        int query = uri.indexOf('?');
        if (query < 0) {
            return null;
        }
        for (String option : uri.substring(query + 1).split("&")) {
            int eq = option.indexOf('=');
            if (eq > 0 && option.substring(0, eq).equalsIgnoreCase("authSource")) {
                return java.net.URLDecoder.decode(option.substring(eq + 1), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static SSLContext sslContext(String name, String caFile) {
        try (InputStream in = Files.newInputStream(Path.of(caFile))) {
            KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
            trust.load(null, null);
            int i = 0;
            for (Certificate certificate :
                    CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                trust.setCertificateEntry("ca-" + i++, certificate);
            }
            if (i == 0) {
                throw new MongoConnectorException("Connection '" + name + "': tls-ca-file contains no certificate");
            }
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(trust);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, factory.getTrustManagers(), null);
            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new MongoConnectorException(
                    "Connection '" + name + "': cannot read tls-ca-file '" + caFile + "': " + e.getMessage(), e);
        }
    }

    private static String firstNonBlank(String a, String b, String c) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        if (b != null && !b.isBlank()) {
            return b;
        }
        return c;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
