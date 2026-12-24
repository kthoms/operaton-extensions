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
package io.github.kthoms.operaton.connector.cassandra.spring;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.config.DefaultDriverOption;
import com.datastax.oss.driver.api.core.config.DriverConfigLoader;
import java.net.InetSocketAddress;
import java.time.Duration;
import org.testcontainers.cassandra.CassandraContainer;

/** One real Cassandra 5 for the integration tests of the starter, started on first use and stopped with the JVM. */
final class StarterCluster {

    private static CassandraContainer container;

    private StarterCluster() {}

    static synchronized CassandraContainer container() {
        if (container == null) {
            CassandraContainer started = new CassandraContainer("cassandra:5")
                    .withEnv("MAX_HEAP_SIZE", "512M")
                    .withEnv("HEAP_NEWSIZE", "128M");
            started.start();
            container = started;
        }
        return container;
    }

    /** {@code host:port} of the container's CQL port. */
    static String contactPoint() {
        InetSocketAddress address = container().getContactPoint();
        return address.getHostString() + ":" + address.getPort();
    }

    static CqlSession session(String keyspace) {
        var builder = CqlSession.builder()
                .addContactPoint(container().getContactPoint())
                .withLocalDatacenter(container().getLocalDatacenter())
                .withConfigLoader(DriverConfigLoader.programmaticBuilder()
                        .withDuration(DefaultDriverOption.REQUEST_TIMEOUT, Duration.ofMinutes(2))
                        .build());
        if (keyspace != null) {
            builder.withKeyspace(keyspace);
        }
        return builder.build();
    }

    /** Creates the keyspace (replication factor 1) and a table {@code greetings(id int primary key, text text)}. */
    static void createGreetings(String keyspace) {
        try (CqlSession session = session(null)) {
            session.execute("CREATE KEYSPACE IF NOT EXISTS " + keyspace
                    + " WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1}");
            session.execute("CREATE TABLE IF NOT EXISTS " + keyspace + ".greetings (id int PRIMARY KEY, text text)");
            session.execute("INSERT INTO " + keyspace + ".greetings (id, text) VALUES (1, 'hello')");
        }
    }
}
