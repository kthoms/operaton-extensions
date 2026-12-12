/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.amqp.RabbitBroker.Received;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Against a real broker: closing the plugin publishes the queued messages before the connection closes, and a single
 * sender thread publishes them in the order they were committed.
 */
@Deployment(resources = "bpmn/publish-three.bpmn")
class AfterCommitDeliveryTest {

    /** The default settings: one sender thread. */
    static final AmqpConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    void closeDrainsTheQueuedMessagesInCommitOrder() {
        String queue = RabbitBroker.queue("drain");
        int transactions = 15;
        int count = transactions * 3;
        for (int i = 0; i < transactions; i++) {
            // three messages in one transaction: they must reach the queue in the order of the process
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "publish-three",
                            "bk-" + i,
                            Variables.putValue("exchange", "")
                                    .putValue("key1", queue)
                                    .putValue("body1", "n-" + i + "-1")
                                    .putValue("key2", queue)
                                    .putValue("body2", "n-" + i + "-2")
                                    .putValue("key3", queue)
                                    .putValue("body3", "n-" + i + "-3"));
        }

        // the publishes are still on the sender thread (or queued); closing waits for them, then closes the brokers
        PLUGIN.close();

        List<Received> messages = RabbitBroker.await(queue, count, Duration.ofSeconds(30));
        assertThat(messages)
                .extracting(Received::body)
                .containsExactlyElementsOf(IntStream.range(0, transactions)
                        .boxed()
                        .flatMap(i -> IntStream.rangeClosed(1, 3).mapToObj(k -> "n-" + i + "-" + k))
                        .toList());
    }
}
