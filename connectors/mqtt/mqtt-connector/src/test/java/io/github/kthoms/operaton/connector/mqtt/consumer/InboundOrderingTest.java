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
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The documented guarantee: the messages of one subscription are handled in the order the broker delivered them. */
class InboundOrderingTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messagesAreHandledInTheOrderTheyWerePublished() {
        String topic = MosquittoBroker.unique("order");
        int count = 25;
        // published before the consumer exists: the persistent session delivers them in publish order
        MqttSubscription subscription = MqttSubscription.builder("order")
                .topicFilter(topic)
                .startProcess("wait-task")
                .businessKey("$.n")
                .prefetch(4)
                .build();
        // (a consumer that connected once and closed leaves the persistent session behind, so the broker queues)
        MqttProcessConsumer warm = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(5));
        warm.start();
        warm.close();
        IntStream.range(0, count).forEach(n -> MosquittoBroker.publish(topic, "{\"n\":" + n + "}", 1, false, Map.of()));

        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(5));
        consumer.start();
        try {
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .count()
                            == count);

            // the engine's id generator hands out increasing numeric ids, so id order is start order
            List<String> startedInOrder = engine.getRuntimeService().createProcessInstanceQuery().list().stream()
                    .sorted(Comparator.comparingLong((ProcessInstance p) -> Long.parseLong(p.getId())))
                    .map(ProcessInstance::getBusinessKey)
                    .toList();
            assertThat(startedInOrder)
                    .containsExactlyElementsOf(IntStream.range(0, count)
                            .mapToObj(Integer::toString)
                            .toList());
        } finally {
            consumer.close();
        }
    }
}
