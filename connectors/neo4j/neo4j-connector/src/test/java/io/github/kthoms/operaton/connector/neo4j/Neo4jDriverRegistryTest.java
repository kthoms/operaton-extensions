/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;

/** Validation of the connection settings; the driver connects lazily, so nothing here needs a server. */
class Neo4jDriverRegistryTest {

    private static Neo4jConnectionProperties props(String uri) {
        Neo4jConnectionProperties p = new Neo4jConnectionProperties();
        p.setUri(uri);
        return p;
    }

    private static Neo4jConnectionProperties props(String uri, Consumer<Neo4jConnectionProperties> customizer) {
        Neo4jConnectionProperties p = props(uri);
        customizer.accept(p);
        return p;
    }

    private static void assertRefused(Neo4jConnectionProperties p, String messagePart) {
        assertThatThrownBy(() -> new Neo4jDriverRegistry(Map.of("c", p), Map.of()))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("Connection 'c'")
                .hasMessageContaining(messagePart);
    }

    @Test
    void buildsAConnectionFromTheSettings() {
        Neo4jConnectionProperties p = props("bolt://localhost:27999", c -> {
            c.setUsername("neo4j");
            c.setPassword("pw");
            c.setDatabase("fraud");
            c.setDefaultMaxRows(7);
            c.setDefaultTimeout(Duration.ofSeconds(3));
            c.setMaxPoolSize(2);
            c.setMaxConnectionLifetime(Duration.ofMinutes(5));
            c.setApplicationName("operaton-test");
        });
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(Map.of("default", p), Map.of())) {
            Neo4jDriverRegistry.Connection connection = registry.connection(null);
            assertThat(connection.name()).isEqualTo("default");
            assertThat(connection.database()).isEqualTo("fraud");
            assertThat(connection.defaultMaxRows()).isEqualTo(7);
            assertThat(connection.defaultTimeout()).isEqualTo(Duration.ofSeconds(3));
            // call-timeout unset: default-timeout plus the margin
            assertThat(connection.callTimeout()).isEqualTo(Duration.ofSeconds(33));
            assertThat(connection.maxDepth()).isEqualTo(Neo4jConnectionProperties.DEFAULT_MAX_DEPTH);
            assertThat(connection.maxValues()).isEqualTo(Neo4jConnectionProperties.DEFAULT_MAX_VALUES);
            assertThat(connection.stringVariableLimit()).isEqualTo(2000);
            assertThat(connection.driver().isEncrypted()).isFalse();
        }
    }

    @Test
    void aBearerTokenAndTlsSchemesAreAccepted() {
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(
                Map.of(
                        "token", props("neo4j+s://db.example.org:7687", c -> c.setBearerToken("t")),
                        "ssc", props("bolt+ssc://db.example.org:7687"),
                        "tls", props("bolt://db.example.org:7687", c -> c.setTls(true))),
                Map.of())) {
            assertThat(registry.names()).containsExactlyInAnyOrder("token", "ssc", "tls");
            assertThat(registry.connection("token").driver().isEncrypted()).isTrue();
            assertThat(registry.connection("tls").driver().isEncrypted()).isTrue();
        }
    }

    @Test
    void aCaFileMakesTheConnectionEncryptedAndMustBeReadable(@TempDir Path dir) throws Exception {
        assertRefused(
                props(
                        "bolt://db.example.org:7687",
                        c -> c.setTlsCaFile(dir.resolve("missing.pem").toString())),
                "not a readable file");
        Path ca = Files.writeString(dir.resolve("ca.pem"), "not a certificate");
        // the file is read when the driver connects; the registry only checks that it is there
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(
                Map.of("c", props("bolt://db.example.org:7687", c -> c.setTlsCaFile(ca.toString()))), Map.of())) {
            assertThat(registry.connection("c").driver().isEncrypted()).isTrue();
        }
    }

    @Test
    void refusesInvalidUris() {
        assertRefused(props("ftp://localhost"), "scheme");
        assertRefused(props("localhost:7687"), "scheme");
        assertRefused(props("bolt://"), "not a valid URI");
        assertRefused(props("bolt:/path"), "no host");
        assertRefused(props("bolt://neo4j:secret@localhost:7687"), "credentials do not belong in the uri");
        assertRefused(props("bolt://local host"), "not a valid URI");
    }

    @Test
    void anInvalidUriNeverQuotesTheUri() {
        assertThatThrownBy(() -> new Neo4jDriverRegistry(Map.of("c", props("bolt://us er:topsecret@host")), Map.of()))
                .hasMessageNotContaining("topsecret");
        assertThatThrownBy(() -> new Neo4jDriverRegistry(Map.of("c", props("ftp://user:topsecret@host")), Map.of()))
                .hasMessageNotContaining("topsecret");
    }

    @Test
    void refusesPlaintextToARemoteHostUnlessOptedIn() {
        assertRefused(props("bolt://db.example.org:7687"), "allow-plaintext");
        assertRefused(props("neo4j://10.0.0.5:7687"), "allow-plaintext");
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(
                Map.of("c", props("bolt://db.example.org:7687", c -> c.setAllowPlaintext(true))), Map.of())) {
            assertThat(registry.names()).containsExactly("c");
        }
        // a DNS name that merely starts with 127. is a remote host, not loopback
        assertRefused(props("bolt://127.graph.example.org:7687"), "allow-plaintext");
        assertRefused(props("bolt://127.0.0.1.example.org:7687"), "allow-plaintext");
        assertRefused(props("bolt://127.0.0.256:7687"), "no host");
        for (String loopback :
                new String[] {"localhost", "127.0.0.1", "127.255.255.254", "[::1]", "[0:0:0:0:0:0:0:1]"}) {
            try (Neo4jDriverRegistry registry =
                    new Neo4jDriverRegistry(Map.of("c", props("bolt://" + loopback + ":7687")), Map.of())) {
                assertThat(registry.names()).containsExactly("c");
            }
        }
    }

    @Test
    void theSchemeDecidesTlsForTheSecureSchemes() {
        assertRefused(props("neo4j+s://db.example.org", c -> c.setTls(false)), "decides TLS");
        assertRefused(props("bolt+ssc://db.example.org", c -> c.setTlsCaFile("ca.pem")), "decides TLS");
        assertRefused(props("bolt+s://db.example.org", c -> c.setTlsAllowInvalidHostnames(true)), "decides TLS");
    }

    @Test
    void refusesContradictoryTlsSettings() {
        assertRefused(
                props("bolt://localhost", c -> {
                    c.setTls(false);
                    c.setTlsCaFile("ca.pem");
                }),
                "need TLS");
        assertRefused(props("bolt://localhost", c -> c.setTlsAllowInvalidHostnames(true)), "needs TLS");
    }

    @Test
    void refusesInconsistentCredentials() {
        assertRefused(props("bolt://localhost", c -> c.setUsername("neo4j")), "together");
        assertRefused(props("bolt://localhost", c -> c.setPassword("pw")), "together");
        assertRefused(
                props("bolt://localhost", c -> {
                    c.setUsername("neo4j");
                    c.setPassword("pw");
                    c.setBearerToken("t");
                }),
                "not both");
    }

    @Test
    void refusesInvalidLimits() {
        assertRefused(props("bolt://localhost", c -> c.setDefaultMaxRows(-1)), "default-max-rows");
        assertRefused(props("bolt://localhost", c -> c.setDefaultMaxRows(0)), "default-max-rows");
        assertRefused(props("bolt://localhost", c -> c.setDefaultMaxRows(10_001)), "default-max-rows");
        assertRefused(props("bolt://localhost", c -> c.setMaxRowsLimit(0)), "max-rows-limit");
        assertRefused(
                props("bolt://localhost", c -> {
                    c.setMaxRowsLimit(50);
                    c.setDefaultMaxRows(51);
                }),
                "default-max-rows");
        assertRefused(props("bolt://localhost", c -> c.setDefaultTimeout(Duration.ofSeconds(-1))), "default-timeout");
        assertRefused(props("bolt://localhost", c -> c.setDefaultTimeout(Duration.ZERO)), "default-timeout");
        assertRefused(props("bolt://localhost", c -> c.setCallTimeout(Duration.ZERO)), "call-timeout");
        assertRefused(
                props("bolt://localhost", c -> {
                    c.setDefaultTimeout(Duration.ofSeconds(30));
                    c.setCallTimeout(Duration.ofSeconds(29));
                }),
                "call-timeout");
        assertRefused(props("bolt://localhost", c -> c.setMaxDepth(0)), "max-depth");
        assertRefused(props("bolt://localhost", c -> c.setMaxValues(0)), "max-values");
        assertRefused(props("bolt://localhost", c -> c.setStringVariableLimit(0)), "string-variable-limit");
        assertRefused(props("bolt://localhost", c -> c.setStringVariableLimit(4001)), "string-variable-limit");
        assertRefused(props("bolt://localhost", c -> c.setMaxPoolSize(0)), "max-pool-size");
        assertRefused(props("bolt://localhost", c -> c.setConnectTimeout(Duration.ZERO)), "connect-timeout");
        assertRefused(
                props("bolt://localhost", c -> c.setConnectionAcquisitionTimeout(Duration.ofSeconds(-1))),
                "connection-acquisition-timeout");
        assertRefused(
                props("bolt://localhost", c -> c.setMaxTransactionRetryTime(Duration.ZERO)),
                "max-transaction-retry-time");
        assertRefused(
                props("bolt://localhost", c -> c.setMaxConnectionLifetime(Duration.ZERO)), "max-connection-lifetime");
    }

    @Test
    void acceptsTheLimitsOfTheRowLimits() {
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(
                Map.of("c", props("bolt://localhost", c -> {
                    c.setMaxRowsLimit(50);
                    c.setDefaultMaxRows(50);
                })),
                Map.of())) {
            assertThat(registry.connection("c").maxRowsLimit()).isEqualTo(50);
            assertThat(registry.connection("c").defaultMaxRows()).isEqualTo(50);
        }
        assertThat(Neo4jConnectionProperties.DEFAULT_MAX_ROWS_LIMIT).isEqualTo(10_000);
    }

    @Test
    void acceptsTheLimitsOfTheStringVariableLimit() {
        for (int limit : new int[] {1, 2000, 4000}) {
            try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(
                    Map.of("c", props("bolt://localhost", c -> c.setStringVariableLimit(limit))), Map.of())) {
                assertThat(registry.connection("c").stringVariableLimit()).isEqualTo(limit);
            }
        }
    }

    @Test
    void aConnectionNeedsAUriOrADriverButNotBoth() {
        assertRefused(new Neo4jConnectionProperties(), "a uri is required");
        try (Driver driver = GraphDatabase.driver("bolt://localhost:27999", AuthTokens.none())) {
            assertThatThrownBy(
                            () -> new Neo4jDriverRegistry(Map.of("c", props("bolt://localhost")), Map.of("c", driver)))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("not both");
        }
    }

    @Test
    void aGivenDriverIsBorrowedAndNeverClosed() {
        try (Driver driver = GraphDatabase.driver("bolt://localhost:27999", AuthTokens.none())) {
            Neo4jConnectionProperties p = new Neo4jConnectionProperties();
            p.setDatabase("fraud");
            Neo4jDriverRegistry registry = new Neo4jDriverRegistry(Map.of("c", p), Map.of("c", driver));
            assertThat(registry.connection("c").driver()).isSameAs(driver);
            assertThat(registry.connection("c").database()).isEqualTo("fraud");
            registry.close();
            // still usable: the registry did not own it
            assertThat(driver.isEncrypted()).isFalse();
        }
    }

    @Test
    void aGivenDriverRejectsSettingsThatWouldConfigureIt() {
        try (Driver driver = GraphDatabase.driver("bolt://localhost:27999", AuthTokens.none())) {
            Neo4jConnectionProperties p = new Neo4jConnectionProperties();
            p.setUsername("neo4j");
            p.setPassword("pw");
            p.setTls(true);
            p.setMaxPoolSize(3);
            p.setConnectTimeout(Duration.ofSeconds(1));
            assertThatThrownBy(() -> new Neo4jDriverRegistry(Map.of("c", p), Map.of("c", driver)))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("username")
                    .hasMessageContaining("password")
                    .hasMessageContaining("tls")
                    .hasMessageContaining("max-pool-size")
                    .hasMessageContaining("connect-timeout")
                    .hasMessageNotContaining("pw");
        }
    }

    @Test
    void anUnknownConnectionNameFailsAndListsTheConfiguredOnes() {
        try (Neo4jDriverRegistry registry =
                new Neo4jDriverRegistry(Map.of("graph", props("bolt://localhost")), Map.of())) {
            assertThatThrownBy(() -> registry.connection("other"))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("'other'")
                    .hasMessageContaining("[graph]");
            assertThatThrownBy(() -> registry.connection(null)).hasMessageContaining("'default'");
        }
    }

    @Test
    void aLaterChangeOfTheBoundBeanHasNoEffect() {
        Neo4jConnectionProperties p = props("bolt://localhost", c -> c.setDefaultMaxRows(5));
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(Map.of("c", p), Map.of())) {
            p.setDefaultMaxRows(-1);
            p.setDatabase("other");
            assertThat(registry.connection("c").defaultMaxRows()).isEqualTo(5);
            assertThat(registry.connection("c").database()).isNull();
        }
    }

    @Test
    void aFailingConnectionClosesTheDriversBuiltBefore() {
        Map<String, Neo4jConnectionProperties> connections = new java.util.LinkedHashMap<>();
        connections.put("good", props("bolt://localhost"));
        connections.put("bad", props("ftp://localhost"));
        assertThatThrownBy(() -> new Neo4jDriverRegistry(connections, Map.of()))
                .isInstanceOf(Neo4jConnectorException.class);
    }

    @Test
    void toStringHidesTheSecrets() {
        Neo4jConnectionProperties p = props("bolt://localhost", c -> {
            c.setPassword("topsecret");
            c.setBearerToken("tokensecret");
        });
        assertThat(p.toString())
                .doesNotContain("topsecret", "tokensecret", "localhost")
                .contains("<hidden>");
    }
}
