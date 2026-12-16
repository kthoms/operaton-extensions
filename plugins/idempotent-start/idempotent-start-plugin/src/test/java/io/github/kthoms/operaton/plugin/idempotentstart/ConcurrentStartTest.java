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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.persistence.StrongUuidGenerator;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * Concurrent starts with one business key on H2, from sixteen threads spread over two engines on one database (two
 * nodes of a cluster): exactly one instance is created, every other start is rejected (or receives that instance).
 * The same scenario runs against PostgreSQL in {@link PostgresConcurrentStartIT}.
 */
class ConcurrentStartTest {

    private static final int THREADS = 16;
    private static final int ROUNDS = 10;

    /**
     * One node of a cluster: the engines' default id generator hands out id blocks from one database row, which
     * fails two nodes' concurrent starts with the engine's own OptimisticLockingException; clusters use UUIDs.
     */
    private static void cluster(ProcessEngineConfigurationImpl configuration, String url) {
        configuration.setJdbcUrl(url);
        configuration.setIdGenerator(new StrongUuidGenerator());
    }

    @Test
    void manyThreadsOnTwoEnginesStartingOneBusinessKeyCreateOneInstance() throws Exception {
        String url = Engines.h2Url();
        try (OpenEngine first = Engines.open(ConcurrentStarts.plugin(), c -> cluster(c, url));
                OpenEngine second = Engines.open(ConcurrentStarts.plugin(), c -> cluster(c, url))) {
            ConcurrentStarts.deploy(first.engine());
            assertThat(ConcurrentStarts.rejectRounds(List.of(first.engine(), second.engine()), THREADS, ROUNDS))
                    .as("duplicates the primary key detected")
                    .isPositive();
        }
    }

    @Test
    void manyThreadsOnTwoEnginesStartingOneBusinessKeyAllReceiveTheOneInstance() throws Exception {
        String url = Engines.h2Url();
        IdempotentStartPlugin firstPlugin = ConcurrentStarts.plugin();
        IdempotentStartPlugin secondPlugin = ConcurrentStarts.plugin();
        try (OpenEngine first = Engines.open(firstPlugin, c -> cluster(c, url));
                OpenEngine second = Engines.open(secondPlugin, c -> cluster(c, url))) {
            ConcurrentStarts.deploy(first.engine());
            ConcurrentStarts.returnRounds(List.of(first.engine(), second.engine()), THREADS, ROUNDS);
            assertThat(firstPlugin.interceptor().resolvedAfterRace()
                            + secondPlugin.interceptor().resolvedAfterRace())
                    .as("duplicates the primary key detected and the lookup answered with the holder")
                    .isPositive();
        }
    }

    /** The control: without the plugin the same race creates one instance per thread, so the race is real. */
    @Test
    void withoutThePluginTheSameRaceCreatesAnInstancePerThread() throws Exception {
        try (OpenEngine open = Engines.open(null)) {
            ConcurrentStarts.deploy(open.engine());
            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            try {
                List<Object> outcomes = ConcurrentStarts.race(
                        pool, List.of(open.engine()), ConcurrentStarts.REJECTING, "4711", THREADS, true);
                assertThat(outcomes).hasSize(THREADS).allMatch(ProcessInstance.class::isInstance);
            } finally {
                pool.shutdownNow();
            }
            assertThat(open.engine()
                            .getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceBusinessKey("4711")
                            .count())
                    .isEqualTo(THREADS);
        }
    }
}
