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

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.REJECT;
import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.RETURN_EXISTING;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * The concurrency scenario, shared by the H2 test and the PostgreSQL integration test: many threads start the same
 * guarded process with the same business key at the same moment (released together by a barrier), round after
 * round. In half of the rounds the start holds its transaction open for a while after the guard row was inserted
 * ({@link Hold}), so the other threads are certainly inside their own start at the same time and must wait on the
 * row: the outcome then depends on the database's uniqueness guarantee, not on timing.
 */
final class ConcurrentStarts {

    static final String REJECTING = "order-reject";
    static final String RETURNING = "order-return";

    private ConcurrentStarts() {}

    static IdempotentStartPlugin plugin() {
        return Engines.plugin(StartRule.of(REJECTING, REJECT), StartRule.of(RETURNING, RETURN_EXISTING));
    }

    static void deploy(ProcessEngine engine) {
        Engines.deploy(engine, holding(REJECTING), holding(RETURNING));
    }

    /** Start, a service task that holds the transaction when the variable "hold" is true, user task, end. */
    private static BpmnModelInstance holding(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("hold")
                .operatonClass(Hold.class)
                .userTask(Models.TASK)
                .endEvent()
                .done();
    }

    /**
     * Runs the rounds in reject mode and asserts exactly one start and only duplicates for the rest.
     *
     * @return how many duplicates the primary key detected (the start had inserted its row while the winner's was
     *     uncommitted, waited for the winner and failed when it committed): proof that the race really happened
     */
    static int rejectRounds(List<ProcessEngine> engines, int threads, int rounds) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        int detectedByTheDatabase = 0;
        try {
            for (int round = 0; round < rounds; round++) {
                String businessKey = "reject-" + round;
                List<Object> outcomes = race(pool, engines, REJECTING, businessKey, threads, round % 2 == 0);

                List<ProcessInstance> started = new ArrayList<>();
                List<DuplicateProcessInstanceException> rejected = new ArrayList<>();
                for (Object outcome : outcomes) {
                    if (outcome instanceof ProcessInstance instance) {
                        started.add(instance);
                    } else if (outcome instanceof DuplicateProcessInstanceException duplicate) {
                        rejected.add(duplicate);
                    } else {
                        throw new AssertionError("unexpected outcome in round " + round, (Throwable) outcome);
                    }
                }
                assertThat(started).as("round %d", round).hasSize(1);
                assertThat(rejected).as("round %d", round).hasSize(threads - 1).allSatisfy(d -> {
                    assertThat(d.getBusinessKey()).isEqualTo(businessKey);
                    // either read from the committed row, or detected by the primary key after waiting for it
                    assertThat(d.getExistingProcessInstanceId())
                            .isIn(started.get(0).getId(), null);
                });
                assertThat(instances(engines.get(0), REJECTING, businessKey))
                        .as("round %d", round)
                        .isEqualTo(1);
                detectedByTheDatabase += (int) rejected.stream()
                        .filter(d -> d.getExistingProcessInstanceId() == null)
                        .count();
            }
        } finally {
            pool.shutdownNow();
        }
        return detectedByTheDatabase;
    }

    /** Runs the rounds in return-existing mode and asserts that every thread received the one instance. */
    static void returnRounds(List<ProcessEngine> engines, int threads, int rounds) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < rounds; round++) {
                String businessKey = "return-" + round;
                List<Object> outcomes = race(pool, engines, RETURNING, businessKey, threads, round % 2 == 0);

                List<ProcessInstance> instances = new ArrayList<>();
                for (Object outcome : outcomes) {
                    if (outcome instanceof ProcessInstance instance) {
                        instances.add(instance);
                    } else {
                        throw new AssertionError("unexpected outcome in round " + round, (Throwable) outcome);
                    }
                }
                assertThat(instances)
                        .as("round %d", round)
                        .filteredOn(i -> !(i instanceof ExistingProcessInstance))
                        .hasSize(1);
                assertThat(instances)
                        .as("round %d", round)
                        .extracting(ProcessInstance::getId)
                        .containsOnly(instances.get(0).getId());
                assertThat(instances(engines.get(0), RETURNING, businessKey))
                        .as("round %d", round)
                        .isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static long instances(ProcessEngine engine, String key, String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(key)
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    /** Each element is the started {@link ProcessInstance} or the throwable of one thread. */
    static List<Object> race(
            ExecutorService pool,
            List<ProcessEngine> engines,
            String key,
            String businessKey,
            int threads,
            boolean hold)
            throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<ProcessInstance>> starts = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            // the threads alternate between the engines: in a cluster the duplicate arrives at another node
            ProcessEngine engine = engines.get(t % engines.size());
            starts.add(pool.submit(() -> {
                barrier.await(30, TimeUnit.SECONDS);
                return engine.getRuntimeService()
                        .createProcessInstanceByKey(key)
                        .businessKey(businessKey)
                        .setVariable("hold", hold)
                        .execute();
            }));
        }
        List<Object> outcomes = new ArrayList<>();
        for (Future<ProcessInstance> start : starts) {
            try {
                outcomes.add(start.get(60, TimeUnit.SECONDS));
            } catch (ExecutionException e) {
                outcomes.add(e.getCause());
            } catch (TimeoutException e) {
                throw new AssertionError("a start did not finish within 60 s (a lock that is never released?)", e);
            }
        }
        return outcomes;
    }

    /** Holds the start transaction open after the guard row was inserted, when the variable "hold" is true. */
    public static class Hold implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) throws InterruptedException {
            if (Boolean.TRUE.equals(execution.getVariable("hold"))) {
                // a deliberate delay inside the test double (not a wait for a result): keeps the winner's
                // transaction, and its uncommitted guard row, open while the other threads try to insert theirs
                Thread.sleep(200);
            }
        }
    }
}
