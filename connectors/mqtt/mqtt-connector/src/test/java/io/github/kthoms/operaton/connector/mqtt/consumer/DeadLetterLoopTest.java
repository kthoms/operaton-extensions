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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** A dead-letter topic that the subscription's own wildcard filter matches must not feed itself. */
class DeadLetterLoopTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aDeadLetterTopicMatchedByTheOwnFilterIsRefusedOrDoesNotLoop() {
        String base = MosquittoBroker.unique("loop");
        String dlt = base + "/dlt";
        MqttSubscription subscription;
        try {
            subscription = MqttSubscription.builder("loop")
                    .topicFilter(base + "/#")
                    .startProcess("wait-task")
                    .businessKey("$.n")
                    .deadLetterTopic(dlt)
                    .build();
        } catch (IllegalArgumentException refused) {
            return; // refused at configuration time: the loop cannot happen
        }
        try (Collector dead = MosquittoBroker.collect(dlt);
                MqttProcessConsumer consumer = MqttProcessConsumer.create(
                        subscription,
                        PLUGIN.getBrokers().get("main"),
                        engine.getRuntimeService(),
                        Duration.ofSeconds(5))) {
            consumer.start();
            MosquittoBroker.publish(base + "/in", "not json");
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).until(() -> true);
            assertThat(dead.messages().size())
                    .as("dead letters after one poison message")
                    .isLessThanOrEqualTo(1);
        }
    }
}
