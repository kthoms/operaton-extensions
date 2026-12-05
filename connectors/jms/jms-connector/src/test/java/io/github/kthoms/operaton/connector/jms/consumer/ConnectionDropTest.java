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
package io.github.kthoms.operaton.connector.jms.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.jms.ArtemisBroker;
import io.github.kthoms.operaton.connector.jms.EngineSupport;
import io.github.kthoms.operaton.connector.jms.JmsConnectorPlugin;
import io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import jakarta.jms.JMSContext;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A live broker drops every connection (as a network failure or a broker restart would): the consumer reopens its
 * connection and goes on, the shared publisher connection is reopened by the next send, and nothing that was
 * committed is processed twice.
 */
class ConnectionDropTest {

    static final JmsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private JmsProcessConsumer consumer;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void consumerAndPublisherRecoverAfterTheBrokerDroppedEveryConnection() throws Exception {
        String queue = ArtemisBroker.unique("drop");
        String outbound = ArtemisBroker.unique("drop-out");
        consumer = JmsProcessConsumer.create(
                JmsSubscription.builder("drop")
                        .queue(queue)
                        .startProcess("wait-task")
                        .businessKey("$.orderId")
                        .build(),
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(10));
        consumer.start();
        ArtemisBroker.send(queue, "{\"orderId\":\"before\"}");
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(instances("before")).isEqualTo(1));
        // the shared publisher connection is open and healthy
        PLUGIN.getBrokers()
                .get("main")
                .publisher()
                .sendNow(OutboundMessage.builder(outbound).text("warm-up").build());
        // a probe on its own connection proves that the broker really dropped the connections
        CountDownLatch dropped = new CountDownLatch(1);
        try (JMSContext probe = ArtemisBroker.factory().createContext()) {
            probe.setExceptionListener(failure -> dropped.countDown());

            ArtemisBroker.dropAllConnections();

            assertThat(dropped.await(10, TimeUnit.SECONDS)).isTrue();
        }

        // the consumer reconnects (recovery interval 500 ms) and processes what arrives afterwards
        ArtemisBroker.send(queue, "{\"orderId\":\"after\"}");
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(instances("after")).isEqualTo(1));
        // the next send of the publisher fails at most while the failure is not yet noticed, then it succeeds
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            try {
                PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .sendNow(OutboundMessage.builder(outbound)
                                .text("after-drop")
                                .build());
            } catch (JmsDeliveryException e) {
                throw new AssertionError("the publisher has not recovered yet: " + e.getMessage(), e);
            }
        });

        // exactly once: the committed message was not redelivered, the later one was processed once
        assertThat(instances("before")).isEqualTo(1);
        assertThat(instances("after")).isEqualTo(1);
        assertThat(ArtemisBroker.ready(queue)).isZero();
        assertThat(ArtemisBroker.ready(queue + ".dlq")).isZero();
        assertThat(consumer.isRunning()).isTrue();
        assertThat(consumer.failures()).isEmpty();
        assertThat(ArtemisBroker.read(outbound, Duration.ofSeconds(1)))
                .extracting(r -> r.body())
                .contains("warm-up", "after-drop");
    }
}
