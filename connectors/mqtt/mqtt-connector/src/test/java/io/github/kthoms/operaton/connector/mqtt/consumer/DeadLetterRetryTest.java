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

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * A dead-letter publish that fails for a reason other than a refusal (here: the broker has no free connection for the
 * publish connection) is retried with the message unacknowledged; the consumer keeps running and its connection stays.
 */
class DeadLetterRetryTest {

    /** Room for the subscription, the collector and one more client: the publish connection finds none. */
    @SuppressWarnings("resource")
    private static final GenericContainer<?> BROKER = new GenericContainer<>(MosquittoBroker.IMAGE)
            .withExposedPorts(1883)
            .withCopyToContainer(
                    Transferable.of("listener 1883\nallow_anonymous true\nmax_connections 3\n"),
                    "/mosquitto/config/mosquitto.conf")
            .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));

    static {
        BROKER.start();
    }

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin(BrokerConfig.builder("main", BROKER.getHost())
            .port(BROKER.getMappedPort(1883))
            .clientIdPrefix(MosquittoBroker.unique("retry"))
            .connectTimeout(Duration.ofSeconds(2))
            .publishTimeout(Duration.ofSeconds(2))
            .recoveryInterval(Duration.ofMillis(300))
            .build());

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static Mqtt5BlockingClient client(String prefix) {
        return MqttClient.builder()
                .useMqttVersion5()
                .identifier(MosquittoBroker.unique(prefix))
                .serverHost(BROKER.getHost())
                .serverPort(BROKER.getMappedPort(1883))
                .buildBlocking();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aDeadLetterPublishThatCannotConnectIsRetriedAndTheConsumerKeepsRunning() {
        String topic = MosquittoBroker.unique("retry");
        String dlt = MosquittoBroker.unique("retry-dlt");
        List<Mqtt5Publish> dead = new CopyOnWriteArrayList<>();
        Mqtt5BlockingClient collector = client("collector");
        collector.connect();
        collector
                .toAsync()
                .subscribeWith()
                .topicFilter(dlt)
                .qos(MqttQos.AT_LEAST_ONCE)
                .callback(dead::add)
                .send()
                .join();
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                MqttSubscription.builder("retry")
                        .topicFilter(topic)
                        .startProcess("wait-task")
                        .businessKey("$.orderId")
                        .deadLetterTopic(dlt)
                        .build(),
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));
        consumer.start();
        // this client takes the last free connection and publishes the poison message with it
        Mqtt5BlockingClient blocker = client("blocker");
        blocker.connect();
        try {
            blocker.publishWith()
                    .topic(topic)
                    .payload("not json".getBytes(StandardCharsets.UTF_8))
                    .qos(MqttQos.AT_LEAST_ONCE)
                    .send();

            // the dead-letter publish cannot connect: it keeps trying, the consumer neither stops nor reconnects
            await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(consumer.failures()).isEmpty();
                assertThat(consumer.isRunning()).isTrue();
                assertThat(dead).isEmpty();
            });

            blocker.disconnect();

            await().atMost(Duration.ofSeconds(15)).until(() -> dead.size() == 1);
            assertThat(new String(dead.get(0).getPayloadAsBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("not json");
            assertThat(consumer.failures()).isEmpty();
            assertThat(consumer.isRunning()).isTrue();
            assertThat(consumer.connections())
                    .as("the subscription never lost its connection")
                    .isEqualTo(1);
            // acknowledged after the retry: it is not delivered again
            await().during(Duration.ofSeconds(2))
                    .atMost(Duration.ofSeconds(4))
                    .untilAsserted(() -> assertThat(dead).hasSize(1));
        } finally {
            consumer.close();
            collector.disconnect();
            if (blocker.getState().isConnected()) {
                blocker.disconnect();
            }
        }
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }
}
