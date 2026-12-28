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

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.config.DefaultDriverOption;
import com.datastax.oss.driver.api.core.config.DriverConfigLoader;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.testcontainers.cassandra.CassandraContainer;

/**
 * One real Cassandra 5 for all integration tests of the module, started on first use and stopped with the JVM by the
 * Testcontainers resource reaper. Tests never share tables: each uses a keyspace of its own.
 */
final class TestCluster {

    static final String IMAGE = "cassandra:5";

    private static CassandraContainer container;

    private TestCluster() {}

    static synchronized CassandraContainer container() {
        if (container == null) {
            CassandraContainer started = new CassandraContainer(IMAGE)
                    .withEnv("MAX_HEAP_SIZE", "512M")
                    .withEnv("HEAP_NEWSIZE", "128M");
            started.start();
            container = started;
        }
        return container;
    }

    /** Connection settings for the container; loopback or not, the throwaway container needs no TLS. */
    static CassandraConnectionProperties properties() {
        InetSocketAddress address = container().getContactPoint();
        CassandraConnectionProperties properties = new CassandraConnectionProperties();
        properties.setContactPoints(List.of(address.getHostString() + ":" + address.getPort()));
        properties.setLocalDatacenter(container().getLocalDatacenter());
        properties.setAllowInsecureTransport(true);
        return properties;
    }

    /** A session of the test itself, not of the connector, to prepare and check the data. */
    static CqlSession admin() {
        InetSocketAddress address = container().getContactPoint();
        return CqlSession.builder()
                .addContactPoint(address)
                .withLocalDatacenter(container().getLocalDatacenter())
                // schema changes on a small test node take far longer than the driver's 2 s default
                .withConfigLoader(DriverConfigLoader.programmaticBuilder()
                        .withDuration(DefaultDriverOption.REQUEST_TIMEOUT, Duration.ofMinutes(2))
                        .build())
                .build();
    }

    /** Creates a keyspace with a random name and the given replication factor and returns its name. */
    static String newKeyspace(CqlSession admin, int replicationFactor) {
        String name = "ks_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        admin.execute("CREATE KEYSPACE " + name + " WITH replication = {'class': 'SimpleStrategy',"
                + " 'replication_factor': " + replicationFactor + "}");
        return name;
    }
}
