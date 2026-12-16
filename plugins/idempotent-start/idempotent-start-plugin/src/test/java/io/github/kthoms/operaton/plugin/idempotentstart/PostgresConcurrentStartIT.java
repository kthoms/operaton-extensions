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
package io.github.kthoms.operaton.plugin.idempotentstart;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.idempotentstart.Engines.OpenEngine;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.persistence.StrongUuidGenerator;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The concurrency scenario of {@link ConcurrentStartTest} against a real PostgreSQL, whose locking differs from
 * H2's: a transaction that inserts a key another transaction holds uncommitted waits for that transaction and fails
 * with a unique violation when it commits. Every round races sixteen threads spread over two engines on the one
 * database, as two nodes of a cluster, in both modes.
 */
@Testcontainers
class PostgresConcurrentStartIT {

    private static final int THREADS = 16;
    private static final int ROUNDS = 10;

    @Container
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    private static OpenEngine engine(IdempotentStartPlugin plugin) {
        return Engines.open(plugin, c -> {
            c.setJdbcUrl(postgres.getJdbcUrl());
            c.setJdbcUsername(postgres.getUsername());
            c.setJdbcPassword(postgres.getPassword());
            c.setJdbcDriver("org.postgresql.Driver");
            c.setJdbcMaxActiveConnections(THREADS + 4);
            // a cluster node: the default id generator's shared id block row would fail concurrent starts of two
            // engines with the engine's own OptimisticLockingException
            c.setIdGenerator(new StrongUuidGenerator());
        });
    }

    @Test
    void manyThreadsOnTwoEnginesCreateOneInstancePerBusinessKey() throws Exception {
        IdempotentStartPlugin firstPlugin = ConcurrentStarts.plugin();
        IdempotentStartPlugin secondPlugin = ConcurrentStarts.plugin();
        try (OpenEngine first = engine(firstPlugin);
                OpenEngine second = engine(secondPlugin)) {
            ConcurrentStarts.deploy(first.engine());
            List<ProcessEngine> both = List.of(first.engine(), second.engine());

            assertThat(ConcurrentStarts.rejectRounds(both, THREADS, ROUNDS))
                    .as("duplicates the primary key detected")
                    .isPositive();
            ConcurrentStarts.returnRounds(both, THREADS, ROUNDS);
            assertThat(firstPlugin.interceptor().resolvedAfterRace()
                            + secondPlugin.interceptor().resolvedAfterRace())
                    .as("duplicates the primary key detected and the lookup answered with the holder")
                    .isPositive();
            assertThat(Engines.guardRows(first.engine())).isEqualTo(2L * ROUNDS);
        }
    }
}
