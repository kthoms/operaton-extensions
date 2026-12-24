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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * Connects the connector and the test's own session to the shared Cassandra (see {@link TestCluster}) and gives each
 * test class a keyspace of its own.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class AbstractCassandraIT {

    String keyspace;
    CqlSession admin;
    CassandraSessionRegistry registry;
    CassandraOperations operations;

    @BeforeAll
    void connect() {
        admin = TestCluster.admin();
        keyspace = TestCluster.newKeyspace(admin, 1);
        CassandraConnectionProperties properties = TestCluster.properties();
        properties.setKeyspace(keyspace);
        registry = new CassandraSessionRegistry(Map.of("default", properties), Map.of());
        operations = new CassandraOperations(registry);
    }

    @AfterAll
    void disconnect() {
        try {
            registry.close();
        } finally {
            try {
                admin.execute("DROP KEYSPACE " + keyspace);
            } finally {
                admin.close();
            }
        }
    }

    static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    Map<String, Object> call(CassandraOperation operation, Map<String, Object> inputs) {
        return operations.execute(
                operation, inputs, CassandraParameters.Lookup.of(CassandraParameters.namedValues(inputs)));
    }

    Map<String, Object> call(CassandraOperations operations, CassandraOperation operation, Map<String, Object> inputs) {
        return operations.execute(
                operation, inputs, CassandraParameters.Lookup.of(CassandraParameters.namedValues(inputs)));
    }

    /** Runs a statement through the connector, for the preparation of a test. */
    void ddl(String cql) {
        call(CassandraOperation.EXECUTE, in("statement", cql));
    }

    static List<?> list(Object... values) {
        return List.of(values);
    }
}
