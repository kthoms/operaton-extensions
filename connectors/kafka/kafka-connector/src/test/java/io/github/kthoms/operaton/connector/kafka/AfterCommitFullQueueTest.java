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

/** {@code THROW}, one sender thread, a queue of one, a broker that is down: a record that does not fit is thrown. */
@Deployment(resources = "bpmn/produce-connector.bpmn")
class AfterCommitFullQueueTest {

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

    private static void start(RuntimeService runtime, String topic) {
        runtime.startProcessInstanceByKey(
                "produce-connector", topic, Variables.putValue("topic", topic).putValue("payload", "x"));
    }

    @Test
    void aRecordThatCannotBeQueuedIsThrownToTheCallerAlthoughTheProcessCommitted() {
        RuntimeService runtime = engine.getRuntimeService();

        // one thread, a queue of one: the first record is being sent, the second waits, the third does not fit
        start(runtime, "full-1");
        start(runtime, "full-2");
        assertThatThrownBy(() -> start(runtime, "full-3"))
                .isInstanceOf(KafkaDeliveryException.class)
                .hasMessageContaining("topic 'full-3'")
                .hasMessageContaining("queue is full or closed");

        assertThat(REJECTED).containsExactly("full-3");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("full-3")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        // the two that were queued are still sent, and reported when the broker does not answer
        await().atMost(Duration.ofSeconds(90)).until(() -> FAILED.containsAll(List.of("full-1", "full-2")));
        assertThat(FAILED).doesNotContain("full-3");
        assertThat(HANDLER_THREW).isEmpty();
    }
}
