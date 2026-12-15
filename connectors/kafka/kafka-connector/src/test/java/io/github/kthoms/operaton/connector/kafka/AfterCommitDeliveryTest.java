/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Against a real broker: closing the plugin sends the queued records before the producer closes, and the default single
 * sender thread sends them in the order they were committed, within a transaction and across transactions.
 */
@Deployment(resources = "bpmn/produce-three.bpmn")
class AfterCommitDeliveryTest {

    /** The default settings: one sender thread. */
    static final KafkaConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    void closeDrainsTheQueuedRecordsInCommitOrderWithTheDefaultSettings() {
        String topic = KafkaBroker.topic("drain");
        int transactions = 15;
        for (int i = 0; i < transactions; i++) {
            // three records in one transaction: they must reach the broker in the order of the process
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "produce-three",
                            "bk-" + i,
                            Variables.putValue("topic1", topic)
                                    .putValue("value1", "n-" + i + "-1")
                                    .putValue("topic2", topic)
                                    .putValue("value2", "n-" + i + "-2")
                                    .putValue("topic3", topic)
                                    .putValue("value3", "n-" + i + "-3"));
        }

        // the sends are still on the sender thread (or queued); closing waits for them, then closes the producer
        PLUGIN.close();

        List<ConsumerRecord<String, String>> records =
                KafkaBroker.awaitRecords(topic, transactions * 3, Duration.ofSeconds(30));
        assertThat(records)
                .extracting(ConsumerRecord::value)
                .containsExactlyElementsOf(IntStream.range(0, transactions)
                        .boxed()
                        .flatMap(i -> IntStream.rangeClosed(1, 3).mapToObj(k -> "n-" + i + "-" + k))
                        .toList());
    }
}
