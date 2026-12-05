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
package io.github.kthoms.operaton.connector.mqtt.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The cold-chain process end to end: MQTT in, process on PostgreSQL, MQTT out. */
@SpringBootTest
@Testcontainers
class ColdChainIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> mosquitto = new GenericContainer<>("eclipse-mosquitto:2.1.4-alpine")
            .withExposedPorts(1883)
            .withCopyToContainer(
                    Transferable.of("listener 1883\nallow_anonymous true\n"), "/mosquitto/config/mosquitto.conf")
            .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));

    @DynamicPropertySource
    static void mqttProperties(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.mqtt.brokers.main.host", mosquitto::getHost);
        registry.add("operaton.extensions.connector.mqtt.brokers.main.port", () -> mosquitto.getMappedPort(1883));
    }

    private static Mqtt5AsyncClient client;
    private static final List<Mqtt5Publish> RECEIVED = new CopyOnWriteArrayList<>();

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    /** One client for the whole class, subscribed to what the process publishes and to the dead letters. */
    @BeforeAll
    static void connectClient() {
        client = MqttClient.builder()
                .useMqttVersion5()
                .identifier("cold-chain-it-" + UUID.randomUUID())
                .serverHost(mosquitto.getHost())
                .serverPort(mosquitto.getMappedPort(1883))
                .buildAsync();
        client.connect().join();
        client.subscribeWith()
                .topicFilter("coldchain/alerts")
                .qos(MqttQos.AT_LEAST_ONCE)
                .callback(RECEIVED::add)
                .send()
                .join();
        client.subscribeWith()
                .topicFilter("deadletter/#")
                .qos(MqttQos.AT_LEAST_ONCE)
                .callback(RECEIVED::add)
                .send()
                .join();
    }

    @AfterAll
    static void disconnectClient() {
        client.disconnect().join();
    }

    @Test
    void readingWithinLimitsEndsWithoutAnAlarm() {
        String readingId = "r-" + UUID.randomUUID();

        publish("coldchain/freezer-1/reading", "{\"readingId\":\"%s\",\"celsius\":-18.2}".formatted(readingId));

        assertThat(endedAt(readingId)).isEqualTo("End_WithinLimits");
        assertThat(alertsFor(readingId)).isEmpty();
    }

    @Test
    void readingAboveTheLimitPublishesAnAlarmAndWaitsForTheAcknowledgement() {
        String readingId = "r-" + UUID.randomUUID();

        publish("coldchain/dock-2/reading", "{\"readingId\":\"%s\",\"celsius\":9.7}".formatted(readingId));

        Mqtt5Publish alarm = await().atMost(Duration.ofSeconds(30))
                .until(() -> alertsFor(readingId).stream().findFirst().orElse(null), a -> a != null);
        assertThat(text(alarm))
                .contains("\"readingId\":\"%s\"".formatted(readingId))
                .contains("\"sensor\":\"dock-2\"")
                .contains("\"celsius\":9.7");
        assertThat(alarm.getContentType().orElseThrow().toString()).isEqualTo("application/json");
        assertThat(property(alarm, "operatonBusinessKey")).isEqualTo(readingId);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey(readingId)
                        .count())
                .as("the process waits for the acknowledgement")
                .isEqualTo(1);

        publish("coldchain/ack", "{\"readingId\":\"%s\"}".formatted(readingId));

        assertThat(endedAt(readingId)).isEqualTo("End_AlarmClosed");
    }

    @Test
    void messageThatIsNotAReadingGoesToTheDeadLetterTopic() {
        String marker = "bad-" + UUID.randomUUID();

        publish("coldchain/dock-3/reading", "temperature is high " + marker);

        Mqtt5Publish dead = await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> RECEIVED.stream()
                                .filter(m -> m.getTopic().toString().equals("deadletter/readings"))
                                .filter(m -> text(m).contains(marker))
                                .findFirst()
                                .orElse(null),
                        m -> m != null);
        assertThat(property(dead, "dltReason")).contains("not valid JSON");
        assertThat(property(dead, "dltOriginalTopic")).isEqualTo("coldchain/dock-3/reading");
    }

    private static void publish(String topic, String payload) {
        client.publishWith()
                .topic(topic)
                .qos(MqttQos.AT_LEAST_ONCE)
                .payload(payload.getBytes(StandardCharsets.UTF_8))
                .send()
                .join();
    }

    private static List<Mqtt5Publish> alertsFor(String readingId) {
        return RECEIVED.stream()
                .filter(m -> m.getTopic().toString().equals("coldchain/alerts"))
                .filter(m -> text(m).contains(readingId))
                .toList();
    }

    private static String text(Mqtt5Publish message) {
        return new String(message.getPayloadAsBytes(), StandardCharsets.UTF_8);
    }

    private static String property(Mqtt5Publish message, String name) {
        return message.getUserProperties().asList().stream()
                .filter(p -> p.getName().toString().equals(name))
                .map(p -> p.getValue().toString())
                .findFirst()
                .orElse(null);
    }

    private String endedAt(String businessKey) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(businessKey)
                                .finished()
                                .count()
                        == 1);
        String instanceId = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .singleResult()
                .getId();
        return historyService.createHistoricActivityInstanceQuery().processInstanceId(instanceId).list().stream()
                .filter(a -> "noneEndEvent".equals(a.getActivityType()))
                .findFirst()
                .orElseThrow()
                .getActivityId();
    }
}
