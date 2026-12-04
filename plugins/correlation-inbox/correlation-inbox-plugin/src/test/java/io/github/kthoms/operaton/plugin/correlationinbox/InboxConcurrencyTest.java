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
package io.github.kthoms.operaton.plugin.correlationinbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;

/**
 * Concurrent delivery: two threads run the same job at the same time, and two engines with running job
 * executors share one database. Either way every message reaches its process instance exactly once.
 */
class InboxConcurrencyTest {

    private final List<ProcessEngine> engines = new ArrayList<>();

    @AfterEach
    void closeEngines() {
        engines.forEach(ProcessEngine::close);
        engines.clear();
    }

    private ProcessEngine engine(String jdbcUrl, boolean createSchema, boolean jobExecutor) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("inbox-" + UUID.randomUUID());
        configuration.setJdbcUrl(jdbcUrl);
        configuration.setDatabaseSchemaUpdate(createSchema ? "true" : "false");
        configuration.setJobExecutorActivate(jobExecutor);
        configuration.setHistory("none");
        if (jobExecutor) {
            DefaultJobExecutor executor = new DefaultJobExecutor();
            executor.setWaitTimeInMillis(50);
            executor.setMaxWait(200);
            configuration.setJobExecutor(executor);
        }
        CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
        plugin.setInitialDelay(Duration.ofMillis(100));
        plugin.setMaxDelay(Duration.ofMillis(200));
        plugin.setBackoffMultiplier(1.0);
        plugin.setMaxAttempts(1000);
        plugin.setCreateTable(true);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        engines.add(engine);
        return engine;
    }

    private static void deploy(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("order.bpmn", Models.waiting("order"))
                .deploy();
    }

    private static void startWaiting(ProcessEngine engine, long orderId) {
        var instance = engine.getRuntimeService().startProcessInstanceByKey("order", Map.of("orderId", orderId));
        engine.getTaskService()
                .complete(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .taskDefinitionKey("prepare")
                        .singleResult()
                        .getId());
    }

    @Test
    void twoThreadsRunningTheSameJobDeliverTheMessageOnce() throws Exception {
        ProcessEngine engine = engine("jdbc:h2:mem:race-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", true, false);
        deploy(engine);
        CorrelationInbox inbox = new CorrelationInbox(engine);
        Models.Deliveries.reset();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (long round = 1; round <= 20; round++) {
                startWaiting(engine, round);
                InboxEntry entry = inbox.submit(CorrelationRequest.message(Models.MESSAGE)
                                .correlationKey("orderId", round)
                                .build())
                        .entry();
                CyclicBarrier barrier = new CyclicBarrier(2);
                List<Future<?>> runs = new ArrayList<>();
                for (int thread = 0; thread < 2; thread++) {
                    runs.add(pool.submit(() -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        engine.getManagementService().executeJob(entry.jobId());
                        return null;
                    }));
                }
                int succeeded = 0;
                for (Future<?> run : runs) {
                    try {
                        run.get(30, TimeUnit.SECONDS);
                        succeeded++;
                    } catch (ExecutionException loser) {
                        // the other transaction won: this one was rolled back completely
                        assertThat(isLostRace(loser.getCause(), entry.jobId()))
                                .as("unexpected failure of the losing thread: %s", loser.getCause())
                                .isTrue();
                    }
                }

                assertThat(succeeded).as("round %d", round).isGreaterThanOrEqualTo(1);
                InboxEntry delivered = inbox.find(entry.id()).orElseThrow();
                assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
                assertThat(delivered.attempts()).isEqualTo(1);
                assertThat(Models.Deliveries.COUNT).as("round %d", round).hasValue((int) round);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean isLostRace(Throwable failure, String jobId) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof OptimisticLockingException
                    || (t.getMessage() != null && t.getMessage().contains(jobId))) {
                return true;
            }
        }
        return false;
    }

    private static void submit(CorrelationInbox via, long order) {
        via.submit(CorrelationRequest.message(Models.MESSAGE)
                .messageId("m-" + order)
                .correlationKey("orderId", order)
                .build());
    }

    @Test
    void twoEnginesWithJobExecutorsOnOneDatabaseDeliverEveryMessageOnce() {
        String url = "jdbc:h2:mem:cluster-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        ProcessEngine first = engine(url, true, true);
        ProcessEngine second = engine(url, false, true);
        deploy(first);
        CorrelationInbox inbox = new CorrelationInbox(first);
        Models.Deliveries.reset();
        int messages = 60;

        // the odd orders are submitted before their process instance exists, the even ones after it waits;
        // the submits alternate between the two engines (odd: second, even: first)
        for (long order = 1; order <= messages; order += 2) {
            submit(new CorrelationInbox(second), order);
        }
        for (long order = 1; order <= messages; order++) {
            startWaiting(order % 2 == 0 ? first : second, order);
        }
        for (long order = 2; order <= messages; order += 2) {
            submit(inbox, order);
        }

        await().atMost(Duration.ofSeconds(90))
                .untilAsserted(() ->
                        assertThat(inbox.count(InboxQuery.create().delivered())).isEqualTo(messages));

        assertThat(Models.Deliveries.BY_INSTANCE)
                .hasSize(messages)
                .allSatisfy((instance, count) -> assertThat(count)
                        .as(
                                "deliveries of %s (transactions that ran the listener: %d)",
                                instance, Models.Deliveries.RUNS.get())
                        .isEqualTo(1));
        assertThat(inbox.count(InboxQuery.create().dead())).isZero();
        assertThat(inbox.count(InboxQuery.create().pending())).isZero();
        assertThat(first.getTaskService()
                        .createTaskQuery()
                        .taskDefinitionKey("ship")
                        .count())
                .isEqualTo(messages);
        assertThat(inbox.list(InboxQuery.create().delivered().limit(messages)))
                .extracting(InboxEntry::processInstanceId)
                .doesNotHaveDuplicates();
    }
}
