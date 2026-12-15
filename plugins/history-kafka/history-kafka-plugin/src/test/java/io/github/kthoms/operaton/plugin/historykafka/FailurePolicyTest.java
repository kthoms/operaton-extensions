/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.Future;
import org.apache.kafka.clients.producer.Callback;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

class FailurePolicyTest {

    /** A producer whose broker is down: send fails immediately. */
    static final class DownProducer extends MockProducer<String, String> {
        DownProducer(boolean autoComplete) {
            super(
                    autoComplete,
                    (org.apache.kafka.clients.producer.Partitioner) null,
                    new StringSerializer(),
                    new StringSerializer());
        }

        @Override
        public synchronized Future<RecordMetadata> send(ProducerRecord<String, String> record, Callback callback) {
            throw new KafkaException("broker down");
        }
    }

    private ProcessEngine engine;

    @AfterEach
    void close() {
        if (engine != null) {
            engine.close();
        }
    }

    private HistoryKafkaPlugin start(MockProducer<String, String> producer, FailurePolicy policy, SendMode mode) {
        HistoryKafkaPlugin plugin = new HistoryKafkaPlugin();
        plugin.setProducer(producer);
        plugin.setFailurePolicy(policy);
        plugin.setSendMode(mode);
        plugin.setSendTimeoutMillis(300);
        plugin.setEventTypes(java.util.List.of("process-instance"));
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("fp-" + java.util.UUID.randomUUID());
        cfg.setJdbcUrl("jdbc:h2:mem:fp" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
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

    @Test
    void failPolicyDoesNotThrowForAFailedSendOnTheSenderThread() throws Exception {
        HistoryKafkaPlugin plugin = start(new DownProducer(true), FailurePolicy.FAIL, SendMode.ASYNC);

        // the command returned: a failed send happens later, on the sender thread, and cannot reach the caller
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        plugin.getHandler().flush(Duration.ofSeconds(10));

        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(1);
        // after commit: the transaction is not rolled back
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void logAndCountDoesNotThrow() throws Exception {
        HistoryKafkaPlugin plugin = start(new DownProducer(true), FailurePolicy.LOG_AND_COUNT, SendMode.ASYNC);

        engine.getRuntimeService().startProcessInstanceByKey("simple");
        plugin.getHandler().flush(Duration.ofSeconds(10));

        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(1);
        assertThat(plugin.getHandler().getPublishedCount()).isZero();
    }

    @Test
    void syncSendTimesOutOnTheSenderThread() throws Exception {
        MockProducer<String, String> silent = new MockProducer<>(
                false,
                (org.apache.kafka.clients.producer.Partitioner) null,
                new StringSerializer(),
                new StringSerializer());
        HistoryKafkaPlugin plugin = start(silent, FailurePolicy.FAIL, SendMode.SYNC);

        // the command returns (it would throw here if it waited for the acknowledgement); the timeout is counted later
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        plugin.getHandler().flush(Duration.ofSeconds(10));

        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(1);
    }

    @Test
    void asyncFlushWaitsForTheBrokerAcknowledgement() throws Exception {
        MockProducer<String, String> silent = new MockProducer<>(
                false,
                (org.apache.kafka.clients.producer.Partitioner) null,
                new StringSerializer(),
                new StringSerializer());
        HistoryKafkaPlugin plugin = start(silent, FailurePolicy.FAIL, SendMode.ASYNC);
        engine.getRuntimeService().startProcessInstanceByKey("simple");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> plugin.getHandler().flush(Duration.ofMillis(200)))
                .isInstanceOf(HistoryKafkaException.class)
                .hasMessageContaining("not acknowledged");
        silent.completeNext();
        plugin.getHandler().flush(Duration.ofSeconds(10));

        assertThat(plugin.getHandler().getPublishedCount()).isEqualTo(1);
    }

    @Test
    void syncSendCountsAcknowledgedEvents() throws Exception {
        MockProducer<String, String> producer = new MockProducer<>(
                true,
                (org.apache.kafka.clients.producer.Partitioner) null,
                new StringSerializer(),
                new StringSerializer());
        HistoryKafkaPlugin plugin = start(producer, FailurePolicy.FAIL, SendMode.SYNC);

        engine.getRuntimeService().startProcessInstanceByKey("simple");
        plugin.getHandler().flush(Duration.ofSeconds(10));

        assertThat(plugin.getHandler().getPublishedCount()).isEqualTo(1);
        assertThat(producer.history()).hasSize(1);
    }

    @Test
    void producerSuppliedByTheCallerIsNotClosedWithTheEngine() {
        MockProducer<String, String> producer = new MockProducer<>(
                true,
                (org.apache.kafka.clients.producer.Partitioner) null,
                new StringSerializer(),
                new StringSerializer());
        start(producer, FailurePolicy.FAIL, SendMode.ASYNC);

        engine.close();
        engine = null;

        assertThat(producer.closed()).isFalse();
    }
}
