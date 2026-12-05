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
package io.github.kthoms.operaton.connector.mqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttProcessConsumer;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * A broker that refuses publishing outside {@code open/#} (an ACL): the documented behaviour when "the broker refuses
 * the message (for example not authorized)" and when "the copy cannot be published (for example the broker refuses
 * the topic)", against a real Mosquitto.
 */
class AclRefusalTest {

    /** Anonymous clients may read and write {@code open/#} only; everything else is denied. */
    private static final String ACL = "topic readwrite open/#\n";

    @SuppressWarnings("resource")
    private static final GenericContainer<?> BROKER = new GenericContainer<>(MosquittoBroker.IMAGE)
            .withExposedPorts(1883)
            .withCopyToContainer(
                    Transferable.of("listener 1883\nallow_anonymous true\nacl_file /mosquitto/config/acl\n"),
                    "/mosquitto/config/mosquitto.conf")
            .withCopyToContainer(Transferable.of(ACL), "/mosquitto/config/acl")
            .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));

    static {
        BROKER.start();
    }

    private static BrokerConfig.Builder builder(String name, MqttVersion version) {
        return BrokerConfig.builder(name, BROKER.getHost())
                .port(BROKER.getMappedPort(1883))
                .version(version)
                .clientIdPrefix(MosquittoBroker.unique("acl"))
                .connectTimeout(Duration.ofSeconds(5))
                .publishTimeout(Duration.ofSeconds(5))
                .recoveryInterval(Duration.ofMillis(300));
    }

    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of("v5", builder("v5", MqttVersion.V5).build()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    void publishToAForbiddenTopicWithQos1FailsLoudlyAndAnAllowedOneIsAcknowledged() {
        var publisher = PLUGIN.getBrokers().get("v5").publisher();

        publisher.publishNow(OutboundMessage.builder("open/ok").build());
        assertThatThrownBy(() -> publisher.publishNow(
                        OutboundMessage.builder("denied/topic").build()))
                .isInstanceOf(MqttDeliveryException.class)
                .hasMessageContaining("denied/topic")
                .hasMessageContaining("PUBACK NOT_AUTHORIZED")
                .satisfies(e -> assertThat(((MqttDeliveryException) e).isRefused())
                        .as("a refusal is not retried")
                        .isTrue());
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void whenTheDeadLetterCopyIsRefusedTheConsumerStopsWithAnErrorAndLeavesTheMessageUnacknowledged() {
        String in = "open/" + MosquittoBroker.unique("in");
        MqttSubscription subscription = MqttSubscription.builder("dlt-refused")
                .topicFilter(in)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .deadLetterTopic("denied/dlt")
                .build();
        MqttProcessConsumer first = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("v5"), engine.getRuntimeService(), Duration.ofSeconds(5));
        first.start();
        try {
            // poison (not JSON); the dead-letter publish to a forbidden topic is refused by the broker
            publishAnonymous(in, "not json");

            await().atMost(Duration.ofSeconds(10)).until(() -> !first.failures().isEmpty());
            assertThat(first.failures().get(0)).hasMessageContaining("dead-letter topic 'denied/dlt'");
            await().atMost(Duration.ofSeconds(5)).until(() -> !first.isRunning());
        } finally {
            first.close();
        }

        // not acknowledged: with the persistent session the broker redelivers it to the next consumer, which
        // stops again on the same poison message instead of losing it silently
        MqttProcessConsumer second = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("v5"), engine.getRuntimeService(), Duration.ofSeconds(5));
        second.start();
        try {
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> !second.failures().isEmpty());
        } finally {
            second.close();
        }
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void afterAFatalStopNothingWaitsForRoomInTheQueueAnyMore() {
        String in = "open/" + MosquittoBroker.unique("burst");
        MqttSubscription subscription = MqttSubscription.builder("burst")
                .topicFilter(in)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .deadLetterTopic("denied/dlt")
                .prefetch(1)
                .build();
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("v5"), engine.getRuntimeService(), Duration.ofSeconds(5));
        consumer.start();
        try {
            // twenty poison messages in one burst: the first one's dead letter is refused (fatal stop) while the
            // client library keeps delivering the others into a queue that holds one
            publishBurst(in, 20);

            await().atMost(Duration.ofSeconds(10))
                    .until(() -> !consumer.failures().isEmpty());
            await().atMost(Duration.ofSeconds(5)).until(() -> !consumer.isRunning());
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(ThreadProbe.waitingForRoom())
                            .as("callbacks that still wait for room in the queue of a consumer that is gone")
                            .isEmpty());
        } finally {
            consumer.close();
        }
    }

    private static void publishBurst(String topic, int count) {
        var client = com.hivemq.client.mqtt.MqttClient.builder()
                .useMqttVersion5()
                .identifier(MosquittoBroker.unique("burst-sender"))
                .serverHost(BROKER.getHost())
                .serverPort(BROKER.getMappedPort(1883))
                .buildAsync();
        client.connect().join();
        try {
            java.util.List<java.util.concurrent.CompletableFuture<?>> sent = new java.util.ArrayList<>();
            for (int i = 0; i < count; i++) {
                sent.add(client.publishWith()
                        .topic(topic)
                        .payload("not json".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        .qos(com.hivemq.client.mqtt.datatypes.MqttQos.AT_LEAST_ONCE)
                        .send());
            }
            for (var future : sent) {
                try {
                    future.get(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException("the burst was not acknowledged by the broker", e);
                }
            }
        } finally {
            client.disconnect();
        }
    }

    private static void publishAnonymous(String topic, String payload) {
        var client = com.hivemq.client.mqtt.MqttClient.builder()
                .useMqttVersion5()
                .identifier(MosquittoBroker.unique("sender"))
                .serverHost(BROKER.getHost())
                .serverPort(BROKER.getMappedPort(1883))
                .buildBlocking();
        client.connect();
        try {
            client.publishWith()
                    .topic(topic)
                    .payload(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .qos(com.hivemq.client.mqtt.datatypes.MqttQos.AT_LEAST_ONCE)
                    .send();
        } finally {
            client.disconnect();
        }
    }
}
