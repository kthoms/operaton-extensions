/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.producer.Callback;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.TransactionState;

/**
 * Class-level invariants of the after-commit delivery (issue 127), against a real embedded engine: the committing
 * thread never talks to Kafka, a transaction that cannot be queued is reported, and the throw in that case is
 * explicit about skipping the remaining {@code COMMITTED} listeners.
 */
class AfterCommitDeliveryTest {

    /** A broker that does not answer: send blocks until released (or interrupted). */
    static final class StalledProducer extends MockProducer<String, String> {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch entered = new CountDownLatch(1);
        final AtomicReference<String> senderThread = new AtomicReference<>();

        StalledProducer() {
            super(
                    true,
                    (org.apache.kafka.clients.producer.Partitioner) null,
                    new StringSerializer(),
                    new StringSerializer());
        }

        @Override
        public Future<RecordMetadata> send(ProducerRecord<String, String> record, Callback callback) {
            senderThread.set(Thread.currentThread().getName());
            entered.countDown();
            try {
                if (!release.await(30, TimeUnit.SECONDS)) {
                    throw new KafkaException("test broker never released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new KafkaException("interrupted while the broker was stalled", e);
            }
            return super.send(record, callback);
        }
    }

    private ProcessEngine engine;
    private StalledProducer producer;

    @AfterEach
    void close() {
        if (producer != null) {
            producer.release.countDown();
        }
        if (engine != null) {
            engine.close();
        }
    }

    private HistoryKafkaPlugin start(FailurePolicy policy, int queueCapacity, long sendTimeoutMillis) {
        producer = new StalledProducer();
        HistoryKafkaPlugin plugin = new HistoryKafkaPlugin();
        plugin.setProducer(producer);
        plugin.setFailurePolicy(policy);
        plugin.setAfterCommitQueueCapacity(queueCapacity);
        plugin.setSendTimeoutMillis(sendTimeoutMillis);
        plugin.setEventTypes(List.of("process-instance"));
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("ac-" + UUID.randomUUID());
        cfg.setJdbcUrl("jdbc:h2:mem:ac" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("full");
        cfg.getProcessEnginePlugins().add(plugin);
        engine = cfg.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/simple.bpmn")
                .deploy();
        return plugin;
    }

    /** Starts an instance and registers a COMMITTED listener behind the plugin's own; returns whether it ran. */
    private boolean startWithFollowingListener() {
        AtomicBoolean followingListenerRan = new AtomicBoolean();
        try {
            ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                    .getCommandExecutorTxRequired()
                    .execute(context -> {
                        engine.getRuntimeService().startProcessInstanceByKey("simple");
                        context.getTransactionContext()
                                .addTransactionListener(
                                        TransactionState.COMMITTED, ctx -> followingListenerRan.set(true));
                        return null;
                    });
        } catch (HistoryKafkaException e) {
            assertThat(followingListenerRan).isFalse();
            throw e;
        }
        return followingListenerRan.get();
    }

    @Test
    void theCommittingThreadNeverWaitsForTheBroker() throws Exception {
        HistoryKafkaPlugin plugin = start(FailurePolicy.FAIL, 10, 5000);

        // returns although the broker is stalled: a send in the listener would block here until released
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            engine.getRuntimeService().startProcessInstanceByKey("simple");
        });

        assertThat(producer.entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(producer.senderThread.get())
                .startsWith("history-kafka-after-commit-")
                .isNotEqualTo(Thread.currentThread().getName());
        assertThat(plugin.getHandler().getPublishedCount()).isZero();

        producer.release.countDown();
        plugin.getHandler().flush(Duration.ofSeconds(10));
        assertThat(producer.history()).hasSize(1);
        assertThat(plugin.getHandler().getPublishedCount()).isEqualTo(1);
    }

    @Test
    void aFullQueueRejectsWithFailAndSkipsTheRemainingCommittedListenersExplicitly() throws Exception {
        HistoryKafkaPlugin plugin = start(FailurePolicy.FAIL, 1, 5000);
        engine.getRuntimeService().startProcessInstanceByKey("simple"); // taken by the stalled sender thread
        assertThat(producer.entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(startWithFollowingListener()).isTrue(); // waits in the queue of 1

        assertThatThrownBy(this::startWithFollowingListener)
                .isInstanceOf(HistoryKafkaException.class)
                .hasMessageContaining("queue is full")
                .hasMessageContaining("NOT rolled back")
                .hasMessageContaining("skips the remaining COMMITTED transaction listeners");
        // the command threw after the commit: the engine then fires ROLLED_BACK, which must not discard or recount it
        assertThat(plugin.getHandler().getDiscardedCount()).isZero();
        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(1);
        // the committed process instance is there although the command threw
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(3);
    }

    @Test
    void aFullQueueIsOnlyLoggedAndCountedWithLogAndCountAndTheRemainingListenersRun() throws Exception {
        HistoryKafkaPlugin plugin = start(FailurePolicy.LOG_AND_COUNT, 1, 5000);
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        assertThat(producer.entered.await(10, TimeUnit.SECONDS)).isTrue();
        engine.getRuntimeService().startProcessInstanceByKey("simple");

        assertThat(startWithFollowingListener()).isTrue();

        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(1);
    }

    @Test
    void closingReportsTheStalledAndTheQueuedEventsInsteadOfLosingThemSilently() throws Exception {
        HistoryKafkaPlugin plugin = start(FailurePolicy.LOG_AND_COUNT, 10, 300);
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        assertThat(producer.entered.await(10, TimeUnit.SECONDS)).isTrue();
        engine.getRuntimeService().startProcessInstanceByKey("simple"); // queued behind the stalled send

        plugin.close();

        // the interrupted send of the first transaction and the abandoned second one
        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(2);
        assertThat(producer.history()).isEmpty();
        // abandoned tasks no longer count as pending: flush after close returns at once
        plugin.getHandler().flush(Duration.ofSeconds(2));
        // a transaction committed after the close is rejected, logged and counted too
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(3);
    }

    @Test
    void flushTimesOutLoudlyWhileTheBrokerIsStalled() throws Exception {
        HistoryKafkaPlugin plugin = start(FailurePolicy.FAIL, 10, 5000);
        engine.getRuntimeService().startProcessInstanceByKey("simple");

        assertThatThrownBy(() -> plugin.getHandler().flush(Duration.ofMillis(100)))
                .isInstanceOf(HistoryKafkaException.class)
                .hasMessageContaining("did not drain");
    }
}
