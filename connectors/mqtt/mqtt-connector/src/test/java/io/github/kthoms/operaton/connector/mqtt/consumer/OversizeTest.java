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
package io.github.kthoms.operaton.connector.mqtt.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * MQTT 5: {@code maxBodyBytes} goes to the broker as the CONNECT maximum packet size (plus room for the topic and the
 * properties), so the broker never delivers an oversize message to the client.
 */
class OversizeTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private MqttProcessConsumer consumer;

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

    private long instances() {
        return engine.getRuntimeService().createProcessInstanceQuery().count();
    }

    @Test
    void theAllowanceForHeadersIsAddedAndCapped() {
        assertThat(MqttProcessConsumer.maximumPacketSize(100)).isEqualTo(100 + MqttProcessConsumer.PACKET_OVERHEAD);
        assertThat(MqttProcessConsumer.maximumPacketSize(Long.MAX_VALUE / 2)).isEqualTo(268_435_460L);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aPayloadOfExactlyTheLimitIsProcessedAndALargerPacketIsNeverDelivered() {
        String topic = MosquittoBroker.unique("oversize");
        String dlt = MosquittoBroker.unique("oversize-dlt");
        int limit = 100_000;
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            consumer = MqttProcessConsumer.create(
                    MqttSubscription.builder("oversize")
                            .topicFilter(topic)
                            .startProcess("wait-task")
                            .maxBodyBytes(limit)
                            .variable("topic", "topic") // not the 100 kB payload: H2 limits are not the point here
                            .deadLetterTopic(dlt)
                            .build(),
                    PLUGIN.getBrokers().get("main"),
                    engine.getRuntimeService(),
                    Duration.ofSeconds(5));
            consumer.start();

            // exactly the limit (with a topic and the MQTT headers around it): processed
            MosquittoBroker.publish(topic, "x".repeat(limit));
            await().atMost(Duration.ofSeconds(10)).until(() -> instances() == 1);

            // far above the limit plus the allowance: the broker does not send it; no dead letter, no failure
            MosquittoBroker.publish(topic, "y".repeat(limit + 100_000));
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
                assertThat(instances()).isEqualTo(1);
                assertThat(dead.messages()).isEmpty();
                assertThat(consumer.failures()).isEmpty();
                assertThat(consumer.isRunning()).isTrue();
            });

            // still alive and on the same connection
            MosquittoBroker.publish(topic, "z");
            await().atMost(Duration.ofSeconds(10)).until(() -> instances() == 2);
            assertThat(consumer.connections()).isEqualTo(1);
            assertThat(dead.messages()).isEmpty();
        }
    }
}
