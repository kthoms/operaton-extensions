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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Validation of connection settings; nothing here reaches a server (every invalid setting fails before connecting). */
class CassandraSessionRegistryTest {

    private static CassandraConnectionProperties valid() {
        CassandraConnectionProperties properties = new CassandraConnectionProperties();
        properties.setContactPoints(List.of("localhost:9042"));
        properties.setLocalDatacenter("dc1");
        return properties;
    }

    private static void assertRejected(CassandraConnectionProperties properties, String message) {
        assertThatThrownBy(() -> new CassandraSessionRegistry(Map.of("default", properties), Map.of()))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining(message);
    }

    @Test
    void contactPointsAreRequired() {
        CassandraConnectionProperties properties = valid();
        properties.setContactPoints(List.of());

        assertRejected(
                properties,
                "Connection 'default': contact-points are required"
                        + " (operaton.extensions.connector.cassandra.connections.default.contact-points)");
    }

    @Test
    void theLocalDatacenterIsRequired() {
        CassandraConnectionProperties properties = valid();
        properties.setLocalDatacenter(" ");

        assertRejected(properties, "Connection 'default': local-datacenter is required");
    }

    @Test
    void usernameAndPasswordComeTogether() {
        CassandraConnectionProperties properties = valid();
        properties.setUsername("app");

        assertRejected(properties, "username and password must be given together");
    }

    @Test
    void tlsOptionsNeedTls() {
        CassandraConnectionProperties properties = valid();
        properties.setTlsCaFile("/etc/ca.pem");
        assertRejected(properties, "tls-ca-file / tls-allow-invalid-hostnames need tls=true");

        CassandraConnectionProperties hostnames = valid();
        hostnames.setTlsAllowInvalidHostnames(true);
        assertRejected(hostnames, "tls-ca-file / tls-allow-invalid-hostnames need tls=true");
    }

    @ParameterizedTest
    @CsvSource({"cassandra.example.org", "10.0.0.5:9042", "[2001:db8::1]:9042", "localhost.example.org"})
    void clearTextTransportToAnotherHostIsRefusedUnlessOptedIn(String contactPoint) {
        CassandraConnectionProperties properties = valid();
        properties.setContactPoints(List.of("localhost", contactPoint));

        assertRejected(properties, "contact points other than loopback need tls=true");
    }

    @ParameterizedTest
    @CsvSource({"localhost", "LOCALHOST:9043", "127.0.0.1", "127.1.2.3:9042", "[::1]:9042"})
    void loopbackHostsMayUseClearText(String contactPoint) {
        assertThat(CassandraSessionRegistry.isLoopback(CassandraSessionRegistry.address("default", contactPoint)
                        .getHostString()))
                .isTrue();
    }

    @Test
    void theLimitsAreChecked() {
        CassandraConnectionProperties rows = valid();
        rows.setDefaultMaxRows(0);
        assertRejected(rows, "default-max-rows must be at least 1, but is 0");

        CassandraConnectionProperties timeout = valid();
        timeout.setDefaultTimeout(Duration.ZERO);
        assertRejected(timeout, "default-timeout must be positive");

        CassandraConnectionProperties negative = valid();
        negative.setDefaultTimeout(Duration.ofSeconds(-1));
        assertRejected(negative, "default-timeout must be positive");

        CassandraConnectionProperties connect = valid();
        connect.setConnectTimeout(Duration.ZERO);
        assertRejected(connect, "connect-timeout must be positive");
    }

    @Test
    void anUnknownConsistencyLevelIsRefusedWithTheSupportedOnes() {
        CassandraConnectionProperties properties = valid();
        properties.setDefaultConsistencyLevel("MOST");

        assertRejected(properties, "default-consistency-level: unknown consistency level; supported: [ANY, ONE");
    }

    @Test
    void theKeyspaceMustBeACqlIdentifier() {
        CassandraConnectionProperties properties = valid();
        properties.setKeyspace("not valid; drop");

        assertRejected(properties, "keyspace is not a valid CQL identifier");
    }

    @ParameterizedTest
    @CsvSource({"host:0", "host:65536", "host:abc", "host:", ":9042", "[::1", "a:b:c"})
    void malformedContactPointsAreRefused(String contactPoint) {
        CassandraConnectionProperties properties = valid();
        properties.setContactPoints(List.of(contactPoint));

        assertRejected(properties, "contact point");
    }

    @Test
    void contactPointsParseToUnresolvedAddresses() {
        InetSocketAddress plain = CassandraSessionRegistry.address("c", "db.example.org");
        InetSocketAddress port = CassandraSessionRegistry.address("c", " db.example.org:9142 ");
        InetSocketAddress ipv6 = CassandraSessionRegistry.address("c", "[2001:db8::1]:9043");

        assertThat(plain.getHostString()).isEqualTo("db.example.org");
        assertThat(plain.getPort()).isEqualTo(9042);
        assertThat(plain.isUnresolved()).isTrue();
        assertThat(port.getPort()).isEqualTo(9142);
        assertThat(ipv6.getHostString()).isEqualTo("2001:db8::1");
        assertThat(ipv6.getPort()).isEqualTo(9043);
    }

    @Test
    void aNamedConnectionWithoutConfigurationFails() {
        java.util.HashMap<String, CassandraConnectionProperties> properties = new java.util.HashMap<>();
        properties.put("broken", null);

        assertThatThrownBy(() -> new CassandraSessionRegistry(properties, Map.of()))
                .hasMessage("Connection 'broken' has no configuration");
    }

    @Test
    void anUnreachableClusterStopsTheConstructionWithAMessageThatNamesTheConnectionButNotTheCredentials() {
        CassandraConnectionProperties properties = valid();
        properties.setContactPoints(List.of("127.0.0.1:1"));
        properties.setUsername("app-user");
        properties.setPassword("s3cr3t-value");

        assertThatThrownBy(() -> new CassandraSessionRegistry(Map.of("events", properties), Map.of()))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("Connection 'events': cannot create the session")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cr3t-value"));
    }

    @Test
    void closingClosesEverySessionEvenWhenOneFailsAndRethrowsTheFirstFailureWithTheOthersSuppressed() {
        // a session that fails to close cannot be provoked on a real one: these stand in for it, the registry's own
        // behaviour (closing the rest, the failure order) is what is checked
        List<String> closed = new java.util.ArrayList<>();
        List<com.datastax.oss.driver.api.core.CqlSession> sessions = List.of(
                session("one", closed, new IllegalStateException("first")),
                session("two", closed, null),
                session("three", closed, new IllegalArgumentException("third")));

        assertThatThrownBy(() -> CassandraSessionRegistry.closeAll(sessions))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("first")
                .satisfies(e ->
                        assertThat(e.getSuppressed()).singleElement().isInstanceOf(IllegalArgumentException.class));
        assertThat(closed).containsExactly("one", "two", "three");
    }

    private static com.datastax.oss.driver.api.core.CqlSession session(
            String name, List<String> closed, RuntimeException failure) {
        return (com.datastax.oss.driver.api.core.CqlSession) java.lang.reflect.Proxy.newProxyInstance(
                CassandraSessionRegistryTest.class.getClassLoader(),
                new Class<?>[] {com.datastax.oss.driver.api.core.CqlSession.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("close")) {
                        closed.add(name);
                        if (failure != null) {
                            throw failure;
                        }
                        return null;
                    }
                    throw new UnsupportedOperationException("not implemented: " + method.getName());
                });
    }

    @Test
    void theRowLimitCeilingIsValidatedAndBoundsTheDefault() {
        CassandraConnectionProperties zero = valid();
        zero.setMaxRowsLimit(0);
        assertRejected(zero, "max-rows-limit must be at least 1 and below");

        CassandraConnectionProperties unbounded = valid();
        unbounded.setMaxRowsLimit(Integer.MAX_VALUE);
        assertRejected(unbounded, "max-rows-limit must be at least 1 and below");

        CassandraConnectionProperties below = valid();
        below.setMaxRowsLimit(50);
        below.setDefaultMaxRows(51);
        assertRejected(below, "default-max-rows (51) is above max-rows-limit (50)");
    }

    @Test
    void toStringHidesTheCredentials() {
        CassandraConnectionProperties properties = valid();
        properties.setUsername("app-user");
        properties.setPassword("s3cr3t-value");

        assertThat(properties.toString()).doesNotContain("s3cr3t-value").doesNotContain("app-user");
    }

    @Test
    void anEmptyRegistryKnowsNoConnectionAndClosesTwice() {
        CassandraSessionRegistry registry = new CassandraSessionRegistry(Map.of(), Map.of());

        assertThat(registry.names()).isEmpty();
        assertThatThrownBy(() -> registry.connection(null))
                .hasMessage("No Cassandra connection named 'default'; configured: []");
        registry.close();
        registry.close();
    }
}
