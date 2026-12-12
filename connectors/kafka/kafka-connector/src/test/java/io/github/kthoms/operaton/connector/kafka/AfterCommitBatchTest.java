/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.kafka.producer.KafkaDeliveryException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Three records in one transaction, {@code THROW}, a queue of one that is already taken by an earlier send: the engine
 * stops firing the listeners of a transaction at the first that throws, so every record must be handled before the
 * first failure is thrown. One record is queued, two are rejected and both reported; nothing is dropped silently.
 */
@Deployment(resources = {"bpmn/produce-connector.bpmn", "bpmn/produce-three.bpmn"})
class AfterCommitBatchTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> HANDLER_THREW = new CopyOnWriteArrayList<>();

    static final KafkaConnectorPlugin PLUGIN = DownBroker.plugin(FAILED, REJECTED, HANDLER_THREW);

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    void everyRecordOfATransactionIsHandledBeforeTheFirstFailureIsThrown() {
        RuntimeService runtime = engine.getRuntimeService();
        // the only sender thread is busy for seconds with this one
        runtime.startProcessInstanceByKey(
                "produce-connector", "busy", Variables.putValue("topic", "busy").putValue("payload", "x"));
        // wait until the sender thread picked it up: the queue is empty again and the thread is busy for seconds
        await().atMost(Duration.ofSeconds(10))
                .until(() -> PLUGIN.getSender().dispatcher().queued() == 0);

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "produce-three",
                        "batch",
                        Variables.putValue("topic1", "b-1")
                                .putValue("value1", "x")
                                .putValue("topic2", "b-2")
                                .putValue("value2", "x")
                                .putValue("topic3", "b-3")
                                .putValue("value3", "x")))
                .isInstanceOf(KafkaDeliveryException.class)
                .hasMessageContaining("topic 'b-2'")
                .hasMessageContaining("queue is full or closed")
                .satisfies(e -> assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessageContaining("topic 'b-3'")));

        assertThat(REJECTED).containsExactly("b-2", "b-3");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("batch")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        // the record that fitted is still sent
        await().atMost(Duration.ofSeconds(90)).until(() -> FAILED.containsAll(List.of("busy", "b-1")));
        assertThat(FAILED).doesNotContain("b-2", "b-3");
        assertThat(HANDLER_THREW).isEmpty();
    }
}
