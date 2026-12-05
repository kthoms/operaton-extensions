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
package io.github.kthoms.operaton.connector.nats.server;

import io.nats.client.Options;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * One named NATS server (or cluster): the client {@link Options} that open the connection, and the pause a consumer
 * waits before it reopens a lost connection. Immutable and validated on construction. {@link #toString()} and
 * {@link #describe()} never show credentials, also not those embedded in a server URL.
 *
 * @param name logical name, used in BPMN ({@code server} parameter) and subscriptions
 * @param options the options of the connection; {@code reportNoResponders} is always switched on so that a request
 *     without a responder fails at once instead of timing out
 * @param recoveryInterval pause between attempts of a consumer to reopen a lost connection
 * @param allowInsecureTls whether an {@code opentls://} URL is accepted. {@code opentls://} is TLS without any
 *     verification of the server's certificate or host name (every certificate is trusted), so it is rejected unless
 *     this is set explicitly; default {@code false}
 */
public record ServerConfig(String name, Options options, Duration recoveryInterval, boolean allowInsecureTls) {

    /** A server that does not accept {@code opentls://}. */
    public ServerConfig(String name, Options options, Duration recoveryInterval) {
        this(name, options, recoveryInterval, false);
    }

    /** Default pause between recovery attempts. */
    public static final Duration DEFAULT_RECOVERY_INTERVAL = Duration.ofSeconds(5);

    /** Default time to wait for the TCP and protocol handshake of a connection. */
    public static final Duration DEFAULT_CONNECTION_TIMEOUT = Duration.ofSeconds(5);

    public ServerConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("NATS server: the name must not be blank");
        }
        Objects.requireNonNull(options, "options of NATS server '" + name + "'");
        if (recoveryInterval == null || recoveryInterval.isZero() || recoveryInterval.isNegative()) {
            throw new IllegalArgumentException("NATS server '%s': recoveryInterval must be positive".formatted(name));
        }
        if (!allowInsecureTls) {
            for (URI uri : options.getServers()) {
                if ("opentls".equalsIgnoreCase(uri.getScheme())) {
                    throw new IllegalArgumentException(
                            "NATS server '%s': an opentls:// URL trusts every server certificate without verification; use tls:// with a caCertificate or trustStore, or set allowInsecureTls to accept the risk"
                                    .formatted(name));
                }
            }
        }
        options = new Options.Builder(options).reportNoResponders().build();
    }

    /** A builder for server {@code name}. */
    public static Builder builder(String name) {
        return new Builder(name);
    }

    /** {@code 'name' (url, url)}, for log and error messages; URLs without credentials. */
    public String describe() {
        String urls =
                options.getServers().stream().map(uri -> redact(uri.toString())).collect(Collectors.joining(", "));
        return "'%s' (%s)".formatted(name, urls);
    }

    @Override
    public String toString() {
        return "ServerConfig[" + describe() + "]";
    }

    /**
     * Removes {@code user:password@} (or {@code token@}) from a URL, whatever its form: a host with {@code _}, an IPv6
     * literal, no scheme, a password with reserved characters. Done on the text, not on a parsed {@link URI}: the
     * parser does not know such hosts and would lose them or fail. When in doubt it removes more: everything up to the
     * last {@code @}.
     */
    static String redact(String url) {
        int schemeEnd = url.indexOf("://");
        int start = schemeEnd < 0 ? 0 : schemeEnd + 3;
        int at = url.lastIndexOf('@');
        if (at < start) {
            return url;
        }
        return url.substring(0, start) + url.substring(at + 1);
    }

    /** Builder; not thread-safe. Either {@link #options(Options)} or the individual settings. */
    public static final class Builder {
        private final String name;
        private final List<String> urls = new ArrayList<>();
        private String username;
        private String password;
        private String token;
        private String credentialsFile;
        private Duration connectionTimeout = DEFAULT_CONNECTION_TIMEOUT;
        private Options options;
        private Duration recoveryInterval = DEFAULT_RECOVERY_INTERVAL;
        private String caCertificate;
        private String trustStore;
        private String trustStorePassword;
        private String keyStore;
        private String keyStorePassword;
        private String storeType = "PKCS12";
        private boolean allowInsecureTls;

        private Builder(String name) {
            this.name = name;
        }

        /** Adds a server URL ({@code nats://host:4222}, {@code tls://host:4222}). */
        public Builder url(String url) {
            this.urls.add(url);
            return this;
        }

        public Builder urls(List<String> urls) {
            this.urls.addAll(urls);
            return this;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder password(String password) {
            this.password = password;
            return this;
        }

        public Builder token(String token) {
            this.token = token;
            return this;
        }

        /** Path of a {@code .creds} file (JWT and NKey seed). */
        public Builder credentialsFile(String credentialsFile) {
            this.credentialsFile = credentialsFile;
            return this;
        }

        public Builder connectionTimeout(Duration connectionTimeout) {
            this.connectionTimeout = connectionTimeout;
            return this;
        }

        /**
         * Uses prepared client options (TLS context, authentication handler, ...) instead of the individual settings;
         * the two cannot be mixed.
         */
        public Builder options(Options options) {
            this.options = options;
            return this;
        }

        public Builder recoveryInterval(Duration recoveryInterval) {
            this.recoveryInterval = recoveryInterval;
            return this;
        }

        /**
         * Path of a PEM file with the CA certificate(s) that sign the server's certificate; replaces the JVM's trust
         * store. Use {@code tls://} URLs. The server's host name is verified.
         */
        public Builder caCertificate(String caCertificate) {
            this.caCertificate = caCertificate;
            return this;
        }

        /** Path of a trust store (alternative to {@link #caCertificate(String)}) and its password. */
        public Builder trustStore(String trustStore, String password) {
            this.trustStore = trustStore;
            this.trustStorePassword = password;
            return this;
        }

        /** Path of a key store with the client certificate for mutual TLS, and its password. */
        public Builder keyStore(String keyStore, String password) {
            this.keyStore = keyStore;
            this.keyStorePassword = password;
            return this;
        }

        /**
         * Accepts {@code opentls://} URLs, which trust every server certificate without verification (a
         * man-in-the-middle can read and change everything, including credentials). Default {@code false}: such a URL
         * is rejected. Only for a throw-away test server.
         */
        public Builder allowInsecureTls(boolean allowInsecureTls) {
            this.allowInsecureTls = allowInsecureTls;
            return this;
        }

        /** Type of the trust store and key store files, default {@code PKCS12}. */
        public Builder storeType(String storeType) {
            this.storeType = storeType;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the settings are incomplete or contradict each other
         */
        public ServerConfig build() {
            if (options != null) {
                if (hasTls()
                        || !urls.isEmpty()
                        || username != null
                        || password != null
                        || token != null
                        || credentialsFile != null) {
                    throw new IllegalArgumentException(
                            "NATS server '%s': options(Options) cannot be combined with urls, credentials or TLS settings"
                                    .formatted(name));
                }
                return new ServerConfig(name, options, recoveryInterval, allowInsecureTls);
            }
            if (urls.isEmpty() || urls.stream().anyMatch(u -> u == null || u.isBlank())) {
                throw new IllegalArgumentException(
                        "NATS server '%s': at least one non-blank url is required".formatted(name));
            }
            boolean user = username != null && !username.isBlank();
            boolean hasPassword = password != null && !password.isEmpty();
            if (hasPassword && !user) {
                throw new IllegalArgumentException("NATS server '%s': a password needs a username".formatted(name));
            }
            boolean hasToken = token != null && !token.isBlank();
            boolean hasCreds = credentialsFile != null && !credentialsFile.isBlank();
            if ((user ? 1 : 0) + (hasToken ? 1 : 0) + (hasCreds ? 1 : 0) > 1) {
                throw new IllegalArgumentException(
                        "NATS server '%s': set one of username/password, token or credentialsFile".formatted(name));
            }
            if (connectionTimeout == null || connectionTimeout.isZero() || connectionTimeout.isNegative()) {
                throw new IllegalArgumentException(
                        "NATS server '%s': connectionTimeout must be positive".formatted(name));
            }
            if (caCertificate != null && trustStore != null) {
                throw new IllegalArgumentException(
                        "NATS server '%s': TLS: set either trustStore or caCertificate, not both".formatted(name));
            }
            Options.Builder builder;
            try {
                builder = new Options.Builder()
                        .servers(urls.toArray(new String[0]))
                        .connectionTimeout(connectionTimeout)
                        // the connection must outlive any outage of the server: a consumer keeps its subscription
                        .maxReconnects(-1);
            } catch (IllegalArgumentException e) {
                // no message and no cause: the library quotes the URL, and a URL can carry a password
                throw new IllegalArgumentException(
                        "NATS server '%s': a url is not valid (use nats://host:4222 or tls://host:4222)"
                                .formatted(name));
            }
            if (user) {
                builder.userInfo(username, password == null ? "" : password);
            } else if (hasToken) {
                builder.token(token.toCharArray());
            } else if (hasCreds) {
                builder.credentialPath(credentialsFile);
            }
            if (hasTls()) {
                builder.sslContext(sslContext());
            }
            Options built;
            try {
                built = builder.build();
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "NATS server '%s': the connection settings are not valid".formatted(name));
            }
            return new ServerConfig(name, built, recoveryInterval, allowInsecureTls);
        }

        private boolean hasTls() {
            return caCertificate != null || trustStore != null || keyStore != null;
        }

        private SSLContext sslContext() {
            try {
                TrustManagerFactory trust = null;
                if (caCertificate != null) {
                    KeyStore anchors = KeyStore.getInstance(KeyStore.getDefaultType());
                    anchors.load(null, null);
                    try (InputStream in = Files.newInputStream(Path.of(caCertificate))) {
                        int index = 0;
                        for (Certificate certificate :
                                CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                            anchors.setCertificateEntry("ca" + index++, certificate);
                        }
                        if (index == 0) {
                            throw new IllegalArgumentException(
                                    "NATS server '%s': TLS caCertificate '%s' holds no certificate"
                                            .formatted(name, caCertificate));
                        }
                    }
                    trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                    trust.init(anchors);
                } else if (trustStore != null) {
                    trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                    trust.init(load(trustStore, trustStorePassword));
                }
                KeyManagerFactory keys = null;
                if (keyStore != null) {
                    keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                    keys.init(
                            load(keyStore, keyStorePassword),
                            keyStorePassword == null ? null : keyStorePassword.toCharArray());
                }
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(
                        keys == null ? null : keys.getKeyManagers(),
                        trust == null ? null : trust.getTrustManagers(),
                        null);
                return context;
            } catch (IOException | GeneralSecurityException e) {
                // the library's message is left out: it can quote file content
                throw new IllegalArgumentException(
                        "NATS server '%s': the TLS settings cannot be loaded (%s)"
                                .formatted(name, e.getClass().getSimpleName()),
                        e);
            }
        }

        private KeyStore load(String path, String password) throws IOException, GeneralSecurityException {
            KeyStore store = KeyStore.getInstance(storeType);
            try (InputStream in = Files.newInputStream(Path.of(path))) {
                store.load(in, password == null ? null : password.toCharArray());
            }
            return store;
        }
    }
}
