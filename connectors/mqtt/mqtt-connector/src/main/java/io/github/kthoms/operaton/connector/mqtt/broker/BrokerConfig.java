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
package io.github.kthoms.operaton.connector.mqtt.broker;

import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import java.time.Duration;
import java.util.Objects;

/**
 * One named MQTT broker. Immutable and validated on construction. {@link #toString()} and {@link #describe()} never
 * show the password.
 *
 * @param name logical name, used in BPMN ({@code broker} parameter) and subscriptions
 * @param host host name or address of the broker
 * @param port TCP port; 1883, or 8883 with TLS, when {@code builder().port} was not set
 * @param tls whether the connection uses TLS and with which trust store and client key store; the server certificate
 *     and its host name are always verified
 * @param version the protocol version, MQTT 5 by default
 * @param username user name; {@code null} for an anonymous connection
 * @param password password; {@code null} when none
 * @param clientIdPrefix prefix of the client identifiers: a subscription connects as
 *     {@code <prefix>-<subscription name>} (stable, so a persistent session survives), the publisher as
 *     {@code <prefix>-pub-<random>}; the identifier must be unique on the broker, so use a different prefix on every
 *     engine node
 * @param connectTimeout how long connecting (and subscribing) may take
 * @param publishTimeout how long a publish may wait for the broker's acknowledgement
 * @param keepAlive MQTT keep alive interval
 * @param sessionExpiry how long the broker keeps the session of a subscription while it is disconnected (MQTT 5; with
 *     3.1.1 the broker's own policy applies)
 * @param recoveryInterval pause between attempts of a consumer to reconnect
 */
public record BrokerConfig(
        String name,
        String host,
        int port,
        Tls tls,
        MqttVersion version,
        String username,
        String password,
        String clientIdPrefix,
        Duration connectTimeout,
        Duration publishTimeout,
        Duration keepAlive,
        Duration sessionExpiry,
        Duration recoveryInterval) {

    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    public static final Duration DEFAULT_PUBLISH_TIMEOUT = Duration.ofSeconds(10);
    public static final Duration DEFAULT_KEEP_ALIVE = Duration.ofSeconds(30);
    public static final Duration DEFAULT_SESSION_EXPIRY = Duration.ofDays(1);
    public static final Duration DEFAULT_RECOVERY_INTERVAL = Duration.ofSeconds(5);
    public static final String DEFAULT_CLIENT_ID_PREFIX = "operaton";

    public BrokerConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("MQTT broker: the name must not be blank");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("MQTT broker '%s': host is required".formatted(name));
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(
                    "MQTT broker '%s': port must be 1 to 65535, got %d".formatted(name, port));
        }
        Objects.requireNonNull(tls, "tls of MQTT broker '" + name + "'");
        tls.validate(name);
        Objects.requireNonNull(version, "version of MQTT broker '" + name + "'");
        if (username != null && username.isBlank()) {
            username = null;
        }
        if (username == null && password != null) {
            throw new IllegalArgumentException("MQTT broker '%s': a password needs a username".formatted(name));
        }
        if (clientIdPrefix == null || clientIdPrefix.isBlank()) {
            throw new IllegalArgumentException("MQTT broker '%s': clientIdPrefix must not be blank".formatted(name));
        }
        positive(name, "connectTimeout", connectTimeout);
        positive(name, "publishTimeout", publishTimeout);
        positive(name, "keepAlive", keepAlive);
        positive(name, "recoveryInterval", recoveryInterval);
        if (sessionExpiry == null || sessionExpiry.isNegative()) {
            throw new IllegalArgumentException("MQTT broker '%s': sessionExpiry must not be negative".formatted(name));
        }
        if (keepAlive.toSeconds() < 1 || keepAlive.toSeconds() > 65535) {
            throw new IllegalArgumentException(
                    "MQTT broker '%s': keepAlive must be 1 to 65535 seconds".formatted(name));
        }
        if (sessionExpiry.toSeconds() > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("MQTT broker '%s': sessionExpiry is too long".formatted(name));
        }
    }

    private static void positive(String name, String what, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("MQTT broker '%s': %s must be positive".formatted(name, what));
        }
    }

    /** A builder for broker {@code name} on {@code host}. */
    public static Builder builder(String name, String host) {
        return new Builder(name, host);
    }

    /** {@code 'name' (host:port, version)}, for log and error messages. */
    public String describe() {
        return "'%s' (%s:%d, MQTT %s%s)"
                .formatted(name, host, port, version == MqttVersion.V5 ? "5" : "3.1.1", tls.enabled() ? ", TLS" : "");
    }

    @Override
    public String toString() {
        return "BrokerConfig[" + describe() + (username == null ? "" : ", user " + username) + "]";
    }

    /**
     * TLS settings. Without a CA certificate or trust store the JVM's default trust store is used; the server
     * certificate and its host name are always verified (there is no switch to turn the host name check off). Passwords
     * are never part of {@link #toString()}, {@link BrokerConfig#describe()} or an error message.
     *
     * @param enabled whether to connect over TLS
     * @param caCertificate path of a PEM file with the CA certificate(s) that sign the server certificate; {@code null}
     *     for the JVM default; not combinable with {@code trustStore}
     * @param trustStore path of a trust store (alternative to {@code caCertificate}); {@code null} for the JVM default
     * @param trustStorePassword password of the trust store; {@code null} when it has none
     * @param keyStore path of a key store with the client certificate and key for mutual TLS (for example AWS IoT
     *     Core); {@code null} for none
     * @param keyStorePassword password of the key store; the key in it must have the same password (there is no separate
     *     key password); {@code null} when it has none
     * @param storeType the type of both stores (one setting: a trust store and a key store of different types cannot be
     *     configured), {@code PKCS12} by default, or {@code JKS}
     */
    public record Tls(
            boolean enabled,
            String caCertificate,
            String trustStore,
            String trustStorePassword,
            String keyStore,
            String keyStorePassword,
            String storeType) {

        public static final String DEFAULT_STORE_TYPE = "PKCS12";

        public Tls {
            caCertificate = blankToNull(caCertificate);
            trustStore = blankToNull(trustStore);
            keyStore = blankToNull(keyStore);
            storeType = blankToNull(storeType) == null ? DEFAULT_STORE_TYPE : storeType.trim();
        }

        /** TLS switched off. */
        public static Tls disabled() {
            return new Tls(false, null, null, null, null, null, DEFAULT_STORE_TYPE);
        }

        /** TLS switched on with the JVM's default trust store. */
        public static Tls defaults() {
            return new Tls(true, null, null, null, null, null, DEFAULT_STORE_TYPE);
        }

        /** TLS switched on, trusting the CA certificate(s) in the PEM file. */
        public static Tls withCaCertificate(String pemFile) {
            return new Tls(true, pemFile, null, null, null, null, DEFAULT_STORE_TYPE);
        }

        private static String blankToNull(String text) {
            return text == null || text.isBlank() ? null : text;
        }

        void validate(String brokerName) {
            if (!enabled && (caCertificate != null || trustStore != null || keyStore != null)) {
                throw new IllegalArgumentException(
                        "MQTT broker '%s': a CA certificate, trust store or key store is configured, but TLS is not enabled"
                                .formatted(brokerName));
            }
            if (trustStorePassword != null && trustStore == null) {
                throw new IllegalArgumentException(
                        "MQTT broker '%s': TLS: a trust store password is set, but no trustStore"
                                .formatted(brokerName));
            }
            if (keyStorePassword != null && keyStore == null) {
                throw new IllegalArgumentException(
                        "MQTT broker '%s': TLS: a key store password is set, but no keyStore".formatted(brokerName));
            }
            if (caCertificate != null && trustStore != null) {
                throw new IllegalArgumentException(
                        "MQTT broker '%s': TLS: set either caCertificate or trustStore, not both"
                                .formatted(brokerName));
            }
            if (!"PKCS12".equalsIgnoreCase(storeType) && !"JKS".equalsIgnoreCase(storeType)) {
                throw new IllegalArgumentException("MQTT broker '%s': TLS: storeType must be PKCS12 or JKS, got '%s'"
                        .formatted(brokerName, storeType));
            }
        }

        @Override
        public String toString() {
            return "Tls[enabled=%s, caCertificate=%s, trustStore=%s, keyStore=%s, storeType=%s]"
                    .formatted(enabled, caCertificate, trustStore, keyStore, storeType);
        }
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String name;
        private final String host;
        private Integer port;
        private Tls tls = Tls.disabled();
        private MqttVersion version = MqttVersion.V5;
        private String username;
        private String password;
        private String clientIdPrefix = DEFAULT_CLIENT_ID_PREFIX;
        private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
        private Duration publishTimeout = DEFAULT_PUBLISH_TIMEOUT;
        private Duration keepAlive = DEFAULT_KEEP_ALIVE;
        private Duration sessionExpiry = DEFAULT_SESSION_EXPIRY;
        private Duration recoveryInterval = DEFAULT_RECOVERY_INTERVAL;

        private Builder(String name, String host) {
            this.name = name;
            this.host = host;
        }

        public Builder port(int port) {
            this.port = port;
            return this;
        }

        /** TLS with the JVM's default trust store ({@code true}) or no TLS ({@code false}). */
        public Builder tls(boolean tls) {
            this.tls = tls ? Tls.defaults() : Tls.disabled();
            return this;
        }

        /** TLS with a CA certificate or trust store and optionally a client key store. */
        public Builder tls(Tls tls) {
            this.tls = Objects.requireNonNull(tls, "tls");
            return this;
        }

        public Builder version(MqttVersion version) {
            this.version = version;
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

        public Builder clientIdPrefix(String clientIdPrefix) {
            this.clientIdPrefix = clientIdPrefix;
            return this;
        }

        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
            return this;
        }

        public Builder publishTimeout(Duration publishTimeout) {
            this.publishTimeout = publishTimeout;
            return this;
        }

        public Builder keepAlive(Duration keepAlive) {
            this.keepAlive = keepAlive;
            return this;
        }

        public Builder sessionExpiry(Duration sessionExpiry) {
            this.sessionExpiry = sessionExpiry;
            return this;
        }

        public Builder recoveryInterval(Duration recoveryInterval) {
            this.recoveryInterval = recoveryInterval;
            return this;
        }

        public BrokerConfig build() {
            return new BrokerConfig(
                    name,
                    host,
                    port != null ? port : tls.enabled() ? 8883 : 1883,
                    tls,
                    version,
                    username,
                    password,
                    clientIdPrefix,
                    connectTimeout,
                    publishTimeout,
                    keepAlive,
                    sessionExpiry,
                    recoveryInterval);
        }
    }
}
