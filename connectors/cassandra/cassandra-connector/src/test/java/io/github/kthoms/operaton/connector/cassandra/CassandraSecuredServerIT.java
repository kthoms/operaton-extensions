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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.cassandra.CassandraContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * Password authentication and request time limits against a real server: a Cassandra 5 with the
 * {@code PasswordAuthenticator} switched on (the image's yaml has {@code AllowAllAuthenticator}; the container swaps it
 * before the server starts), and the same server paused in the middle of a call. TLS is not covered here: it needs a
 * keystore fixture, see the README.
 */
class CassandraSecuredServerIT {

    /** The default superuser of a fresh Cassandra with the password authenticator. */
    private static final String USER = "cassandra";

    private static final String PASSWORD = "cassandra";

    private static CassandraContainer container;

    @BeforeAll
    static void start() {
        container = new CassandraContainer(TestCluster.IMAGE)
                .withEnv("MAX_HEAP_SIZE", "512M")
                .withEnv("HEAP_NEWSIZE", "128M")
                .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint(
                        "sh",
                        "-c",
                        "sed -i 's/^authenticator:.*/authenticator: PasswordAuthenticator/' /etc/cassandra/cassandra.yaml"
                                + " && exec docker-entrypoint.sh cassandra -f"))
                // the default wait strategy logs in without credentials; the default role exists a few seconds later
                .waitingFor(Wait.forLogMessage(".*Created default superuser role.*", 1)
                        .withStartupTimeout(Duration.ofMinutes(5)));
        container.start();
    }

    @AfterAll
    static void stop() {
        container.stop();
    }

    private static CassandraConnectionProperties properties(String user, String password) {
        InetSocketAddress address = container.getContactPoint();
        CassandraConnectionProperties properties = new CassandraConnectionProperties();
        properties.setContactPoints(List.of(address.getHostString() + ":" + address.getPort()));
        properties.setLocalDatacenter(container.getLocalDatacenter());
        properties.setAllowInsecureTransport(true);
        properties.setUsername(user);
        properties.setPassword(password);
        return properties;
    }

    private static Map<String, Object> inputs(Object... keysAndValues) {
        return AbstractCassandraIT.in(keysAndValues);
    }

    private static Map<String, Object> run(CassandraOperations operations, Map<String, Object> inputs) {
        return operations.execute(
                CassandraOperation.SELECT,
                inputs,
                CassandraParameters.Lookup.of(CassandraParameters.namedValues(inputs)));
    }

    @Test
    void theConfiguredCredentialsLogInAndCallsRun() {
        try (CassandraSessionRegistry registry =
                new CassandraSessionRegistry(Map.of("default", properties(USER, PASSWORD)), Map.of())) {
            Map<String, Object> out = run(
                    new CassandraOperations(registry),
                    inputs("statement", "SELECT release_version FROM system.local", "resultFormat", "SINGLE_ROW"));

            assertThat(out.get("count")).isEqualTo(1);
        }
    }

    @Test
    void aWrongPasswordStopsTheConstructionWithoutTheCredentialsInTheMessage() {
        assertThatThrownBy(() -> new CassandraSessionRegistry(
                        Map.of("default", properties(USER, "wrong-password-value")), Map.of()))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("Connection 'default': cannot create the session")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("wrong-password-value"));
    }

    @Test
    void connectingWithoutCredentialsToAServerThatRequiresThemFails() {
        CassandraConnectionProperties anonymous = properties(USER, PASSWORD);
        anonymous.setUsername(null);
        anonymous.setPassword(null);

        assertThatThrownBy(() -> new CassandraSessionRegistry(Map.of("default", anonymous), Map.of()))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("Connection 'default': cannot create the session");
    }

    @Test
    void aServerThatStopsAnsweringEndsTheCallAtItsOwnTimeLimitAndNotAtTheSessionDefault() {
        CassandraConnectionProperties properties = properties(USER, PASSWORD);
        properties.setDefaultTimeout(Duration.ofSeconds(60));
        try (CassandraSessionRegistry registry =
                new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
            CassandraOperations operations = new CassandraOperations(registry);
            String warmUp = "SELECT release_version FROM system.local WHERE key = :key";
            assertThat(run(operations, inputs("statement", warmUp, "key", "local")))
                    .containsEntry("count", 1);
            // never prepared before the pause (a prepared statement would be answered from the driver's cache and
            // would not prove that the preparation itself is bound by the call's time limit)
            String statement = "SELECT cluster_name FROM system.local WHERE key = :key";

            container
                    .getDockerClient()
                    .pauseContainerCmd(container.getContainerId())
                    .exec();
            long start = System.nanoTime();
            try {
                // a statement with a marker is prepared first: the time limit of the call covers that round trip too
                assertThatThrownBy(() -> run(operations, inputs("statement", statement, "key", "local", "timeout", 1)))
                        .isExactlyInstanceOf(CassandraConnectorException.class)
                        .hasMessageContaining(
                                "cassandra-select on connection 'default' failed (DriverTimeoutException)");
                Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
                assertThat(elapsed).isLessThan(Duration.ofSeconds(20));
            } finally {
                container
                        .getDockerClient()
                        .unpauseContainerCmd(container.getContainerId())
                        .exec();
            }
        }
    }

    @Test
    void oneTimeLimitCoversEveryRoundTripOfACallFromTheFirstPreparationToTheExecution() {
        CassandraConnectionProperties properties = properties(USER, PASSWORD);
        properties.setDefaultTimeout(Duration.ofSeconds(60));
        try (CassandraSessionRegistry registry =
                new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
            CassandraOperations operations = new CassandraOperations(registry);
            operations.execute(
                    CassandraOperation.EXECUTE,
                    inputs(
                            "statement",
                            "CREATE KEYSPACE IF NOT EXISTS deadline WITH replication ="
                                    + " {'class': 'SimpleStrategy', 'replication_factor': 1}"),
                    CassandraParameters.Lookup.of(Map.of()));
            operations.execute(
                    CassandraOperation.EXECUTE,
                    inputs("statement", "CREATE TABLE IF NOT EXISTS deadline.t (k int PRIMARY KEY, v int)"),
                    CassandraParameters.Lookup.of(Map.of()));
            // two statements never prepared before (a cold prepare cache): each needs a round trip of its own
            List<Map<String, Object>> entries = List.of(
                    Map.of(
                            "statement",
                            "INSERT INTO deadline.t (k, v) VALUES (:k, :v)",
                            "parameters",
                            Map.of("k", 1, "v", 1)),
                    Map.of(
                            "statement",
                            "UPDATE deadline.t SET v = :v WHERE k = :k",
                            "parameters",
                            Map.of("k", 2, "v", 2)));

            container
                    .getDockerClient()
                    .pauseContainerCmd(container.getContainerId())
                    .exec();
            long start = System.nanoTime();
            try {
                assertThatThrownBy(() -> operations.execute(
                                CassandraOperation.BATCH,
                                inputs("statements", entries, "timeout", 1),
                                CassandraParameters.Lookup.of(Map.of())))
                        .isExactlyInstanceOf(CassandraConnectorException.class)
                        .hasMessageStartingWith(
                                "cassandra-batch on connection 'default' failed (DriverTimeoutException)");
                Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
                // the whole call ends at about its limit of 1 s, not 1 s per preparation plus 1 s for the batch
                assertThat(elapsed)
                        .isGreaterThanOrEqualTo(Duration.ofMillis(900))
                        .isLessThan(Duration.ofMillis(2500));
            } finally {
                container
                        .getDockerClient()
                        .unpauseContainerCmd(container.getContainerId())
                        .exec();
            }
        }
    }
}
