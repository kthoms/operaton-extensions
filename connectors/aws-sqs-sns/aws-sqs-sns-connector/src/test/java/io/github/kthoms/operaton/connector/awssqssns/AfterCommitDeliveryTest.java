/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Against LocalStack: closing the plugin sends the queued messages before the AWS clients close, and a single sender
 * thread sends them in the order they were committed.
 */
@Deployment(resources = "bpmn/sqs-send-three.bpmn")
class AfterCommitDeliveryTest {

    /** The default settings: one sender thread. */
    static final AwsSqsSnsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    void closeDrainsTheQueuedMessagesInCommitOrder() {
        String url = LocalStackSupport.createFifoQueue("drain");
        int transactions = 10;
        int count = transactions * 3;
        for (int i = 0; i < transactions; i++) {
            // three messages in one transaction, all to the same FIFO group: they must keep the order of the process
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sqs-send-three",
                            Variables.putValue("groupId", "g")
                                    .putValue("queue1", url)
                                    .putValue("body1", "n-" + i + "-1")
                                    .putValue("queue2", url)
                                    .putValue("body2", "n-" + i + "-2")
                                    .putValue("queue3", url)
                                    .putValue("body3", "n-" + i + "-3"));
        }

        // the sends are still on the sender thread (or queued); closing waits for them, then closes the AWS clients
        PLUGIN.close();

        List<Message> messages = LocalStackSupport.drain(url, count);
        assertThat(messages)
                .extracting(Message::body)
                .containsExactlyElementsOf(IntStream.range(0, transactions)
                        .boxed()
                        .flatMap(i -> IntStream.rangeClosed(1, 3).mapToObj(k -> "n-" + i + "-" + k))
                        .toList());
    }
}
