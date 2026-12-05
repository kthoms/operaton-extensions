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
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A failed send of an unrelated engine call (the broker refuses it) must not roll back the consumer's JMS
 * transaction: the inbound message is processed exactly once.
 */
class ConnectionIsolationTest {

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

    @Test
    @Deployment(resources = "bpmn/send-refused.bpmn")
    void refusedSendInsideAnInboundEngineCallDoesNotRedeliverTheInboundMessage() {
        String full = ArtemisBroker.unique("full");
        ArtemisBroker.limitAddress(full, 100);
        // fill the address so that the next send is refused (a plain JMSRuntimeException)
        ArtemisBroker.send(full, "x".repeat(512));
        SendRefusedDelegate.reset(PLUGIN.getBrokers().get("main"));
        String queue = ArtemisBroker.unique("isolation");
        consumer = JmsProcessConsumer.create(
                JmsSubscription.builder("isolation")
                        .queue(queue)
                        .startProcess("send-refused")
                        .businessKey("$.orderId")
                        .variable("fullQueue", "$.fullQueue")
                        .initialBackoff(Duration.ofMillis(100))
                        .maxBackoff(Duration.ofMillis(200))
                        .build(),
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(10));
        consumer.start();

        ArtemisBroker.send(queue, "{\"orderId\":\"once\",\"fullQueue\":\"" + full + "\"}");

        await().atMost(Duration.ofSeconds(10)).until(() -> SendRefusedDelegate.CALLS.get() >= 1);
        // a redelivery would call the delegate again; the consumer reconnects within the recovery interval (500 ms)
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(8)).until(() -> true);

        assertThat(SendRefusedDelegate.REFUSALS).hasSize(1);
        // Artemis reports a full address as a plain JMSRuntimeException, which counts as a connection failure
        assertThat(SendRefusedDelegate.REFUSALS.get(0).getCause())
                .isInstanceOf(jakarta.jms.JMSRuntimeException.class)
                .hasMessageContaining("is full");
        assertThat(SendRefusedDelegate.CALLS).hasValue(1);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("once")
                        .count())
                .isEqualTo(1);
        assertThat(ArtemisBroker.ready(queue)).isZero();
        assertThat(consumer.failures()).isEmpty();
        // the shared publisher connection is usable afterwards
        PLUGIN.getBrokers()
                .get("main")
                .publisher()
                .sendNow(OutboundMessage.builder(queue + "-after").text("ok").build());
    }
}
