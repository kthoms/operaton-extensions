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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.datastax.oss.driver.api.core.loadbalancing.NodeDistance;
import com.datastax.oss.driver.api.core.metadata.EndPoint;
import com.datastax.oss.driver.api.core.metadata.Node;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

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
        assertThatThrownBy(() -> registry.connection("default"))
                .hasMessage("No Cassandra connection named 'default'; configured: []");
        registry.close();
        registry.close();
    }

    @Test
    void anEmptyOrNullConnectionNameFailsInsteadOfPickingTheDefault() {
        CassandraSessionRegistry registry = new CassandraSessionRegistry(Map.of(), Map.of());

        for (String name : new String[] {null, "", "  "}) {
            assertThatThrownBy(() -> registry.connection(name))
                    .isExactlyInstanceOf(CassandraConnectorException.class)
                    .hasMessage("The connection name is empty; leave the 'connection' input out to use the connection"
                            + " 'default'");
        }
    }

    @Test
    void theCeilingsOfTheLimitsAreCheckedAtTheirExactBoundary() {
        CassandraConnectionProperties batch = valid();
        batch.setMaxBatchStatements(65_536);
        assertRejected(batch, "max-batch-statements must be at least 1 and at most 65535, but is 65536");
        CassandraConnectionProperties noBatch = valid();
        noBatch.setMaxBatchStatements(0);
        assertRejected(noBatch, "max-batch-statements must be at least 1 and at most 65535, but is 0");

        CassandraConnectionProperties timeout = valid();
        timeout.setDefaultTimeout(Duration.ofHours(1).plusMillis(1));
        assertRejected(timeout, "default-timeout must be positive and at most 60 minutes");

        CassandraConnectionProperties connect = valid();
        connect.setConnectTimeout(Duration.ofHours(1).plusSeconds(1));
        assertRejected(connect, "connect-timeout must be positive and at most 60 minutes");

        CassandraConnectionProperties noTimeout = valid();
        noTimeout.setDefaultTimeout(null);
        assertRejected(noTimeout, "default-timeout is required");

        CassandraConnectionProperties small = valid();
        small.setMaxResponseBytes(65_535);
        assertRejected(small, "max-response-bytes must be at least 65536 (64 KiB) and at most 268435456 (256 MiB)");
        CassandraConnectionProperties large = valid();
        large.setMaxResponseBytes(256 * 1024 * 1024 + 1);
        assertRejected(large, "max-response-bytes must be at least 65536 (64 KiB) and at most 268435456 (256 MiB)");
    }

    @Test
    void theLegalBoundariesOfTheCeilingsPassValidation() {
        // these pass validation and fail only at connecting (nothing listens on port 1): the message proves which
        CassandraConnectionProperties properties = valid();
        properties.setContactPoints(List.of("127.0.0.1:1"));
        properties.setMaxBatchStatements(65_535);
        properties.setDefaultTimeout(Duration.ofHours(1));
        properties.setConnectTimeout(Duration.ofSeconds(1));
        properties.setMaxResponseBytes(64 * 1024);

        assertRejected(properties, "Connection 'default': cannot create the session");

        CassandraConnectionProperties upper = valid();
        upper.setContactPoints(List.of("127.0.0.1:1"));
        upper.setConnectTimeout(Duration.ofHours(1));
        upper.setMaxResponseBytes(256 * 1024 * 1024);
        upper.setDefaultTimeout(Duration.ofSeconds(1));
        assertRejected(upper, "Connection 'default': cannot create the session");
    }

    @Test
    void theFrameLimitOfABuiltSessionIsTheResponseLimitPlusHeadroom() {
        assertThat(CassandraSessionRegistry.frameLength(16 * 1024 * 1024)).isEqualTo(17L * 1024 * 1024);
        assertThat(CassandraSessionRegistry.frameLength(256 * 1024 * 1024)).isEqualTo(257L * 1024 * 1024);
    }

    @Test
    void aBeanNameWithoutASessionFailsBecauseOnlyTheStarterResolvesIt() {
        CassandraConnectionProperties properties = new CassandraConnectionProperties();
        properties.setBeanName("appSession");

        assertThatThrownBy(() -> new CassandraSessionRegistry(Map.of("shared", properties), Map.of()))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("Connection 'shared': bean-name is resolved by the Spring Boot starter only; without it,"
                        + " pass the session in 'sessions'");
    }

    @Test
    void aBlankDefaultConsistencyLevelFailsInsteadOfMeaningTheDriverDefault() {
        CassandraConnectionProperties properties = valid();
        properties.setDefaultConsistencyLevel(" ");

        assertRejected(properties, "default-consistency-level is empty; leave it out for the default");
    }

    @ParameterizedTest
    @CsvSource({
        "127.0.0.1, true",
        "127.9.8.7, true",
        "::1, true",
        "10.0.0.5, false",
        "192.0.2.7, false",
        "2001:db8::1, false"
    })
    void withoutTlsOnlyLoopbackNodesAreUsedAndEachIgnoredNodeIsLoggedOnce(String ip, boolean used) throws Exception {
        CassandraSessionRegistry.LoopbackOnlyEvaluator evaluator =
                new CassandraSessionRegistry.LoopbackOnlyEvaluator("events");
        Node node = node(new InetSocketAddress(InetAddress.getByName(ip), 9042));
        Logger logger = (Logger) LoggerFactory.getLogger(CassandraSessionRegistry.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
        try {
            NodeDistance first = evaluator.evaluateDistance(node, "dc1");
            NodeDistance second = evaluator.evaluateDistance(node, "dc1");

            if (used) {
                // left to the load balancing policy
                assertThat(first).isNull();
                assertThat(second).isNull();
                assertThat(log.list).isEmpty();
            } else {
                assertThat(first).isEqualTo(NodeDistance.IGNORED);
                assertThat(second).isEqualTo(NodeDistance.IGNORED);
                assertThat(log.list).singleElement().satisfies(event -> {
                    assertThat(event.getLevel()).hasToString("WARN");
                    assertThat(event.getFormattedMessage())
                            .startsWith("Cassandra connection 'events' ignores the node")
                            .contains("without tls only loopback nodes are used");
                });
            }
        } finally {
            logger.detachAppender(log);
        }
    }

    @Test
    void anUnresolvedLoopbackNameCountsAsLoopback() {
        assertThat(CassandraSessionRegistry.isLoopback(InetSocketAddress.createUnresolved("localhost", 9042)))
                .isTrue();
        assertThat(CassandraSessionRegistry.isLoopback(InetSocketAddress.createUnresolved("db.example.org", 9042)))
                .isFalse();
    }

    /** A node of the driver's metadata at {@code address}; only its end point is read by the evaluator. */
    private static Node node(InetSocketAddress address) {
        EndPoint endPoint = (EndPoint) Proxy.newProxyInstance(
                CassandraSessionRegistryTest.class.getClassLoader(),
                new Class<?>[] {EndPoint.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "resolve":
                            return address;
                        case "toString":
                            return address.toString();
                        default:
                            throw new UnsupportedOperationException("not implemented: " + method.getName());
                    }
                });
        return (Node) Proxy.newProxyInstance(
                CassandraSessionRegistryTest.class.getClassLoader(),
                new Class<?>[] {Node.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getEndPoint")) {
                        return endPoint;
                    }
                    throw new UnsupportedOperationException("not implemented: " + method.getName());
                });
    }

    @Test
    void theCopyTheRegistryValidatesHoldsEverySetting() throws Exception {
        CassandraConnectionProperties properties = new CassandraConnectionProperties();
        properties.setContactPoints(List.of("a:1"));
        properties.setLocalDatacenter("dc9");
        properties.setKeyspace("ks");
        properties.setUsername("u");
        properties.setPassword("p");
        properties.setTls(true);
        properties.setTlsCaFile("/ca.pem");
        properties.setTlsAllowInvalidHostnames(true);
        properties.setAllowInsecureTransport(true);
        properties.setConnectTimeout(Duration.ofSeconds(3));
        properties.setDefaultConsistencyLevel("QUORUM");
        properties.setDefaultMaxRows(7);
        properties.setMaxRowsLimit(8);
        properties.setDefaultTimeout(Duration.ofSeconds(9));
        properties.setMaxBatchStatements(10);
        properties.setMaxResponseBytes(70_000);
        properties.setBeanName("bean");

        CassandraConnectionProperties copy = properties.copy();

        // every field, so a setting added later without a line in copy() fails here
        for (java.lang.reflect.Field field : CassandraConnectionProperties.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object original = field.get(properties);
            assertThat(field.get(copy)).as(field.getName()).isEqualTo(original);
            assertThat(field.get(copy))
                    .as(field.getName() + " differs from a fresh bean, so the copy is checked")
                    .isNotEqualTo(field.get(new CassandraConnectionProperties()));
        }
    }
}
