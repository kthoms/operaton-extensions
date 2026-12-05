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

import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The inbound side over MQTT 5 against an embedded engine and a real broker. */
class InboundTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private final List<MqttProcessConsumer> consumers = new ArrayList<>();

    @AfterEach
    void stop() {
        consumers.forEach(MqttProcessConsumer::close);
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private MqttProcessConsumer start(MqttSubscription subscription) {
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(10));
        consumer.start();
        consumers.add(consumer);
        return consumer;
    }

    private static MqttSubscription.Builder startOrders(String name, String filter) {
        return MqttSubscription.builder(name)
                .topicFilter(filter)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name")
                .variable("trace", "property:traceparent?")
                .variable("topic", "topic")
                .variable("region", "topic:1?")
                .variable("qos", "qos")
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(400));
    }

    private static MqttSubscription.Builder correlate(String name, String filter) {
        return MqttSubscription.builder(name)
                .topicFilter(filter)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200));
    }

    private void awaitInstance(String businessKey) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey(businessKey)
                                .count())
                        .isEqualTo(1));
    }

    private void awaitFinished(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
    }

    private static List<Mqtt5Publish> awaitMessages(Collector collector, int count) {
        await().atMost(Duration.ofSeconds(10)).until(() -> collector.messages().size() >= count);
        return collector.messages();
    }

    private long instances() {
        return engine.getRuntimeService().createProcessInstanceQuery().count();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessWithMappedBusinessKeyAndVariablesAndIsAcknowledged() {
        String base = MosquittoBroker.unique("start");
        MqttSubscription subscription = startOrders("start", base + "/+/new").build();
        start(subscription);

        MosquittoBroker.publish(
                base + "/EU/new",
                "{\"orderId\":\"o-1\",\"amount\":250,\"customer\":{\"name\":\"alice\"}}",
                1,
                false,
                Map.of("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

        awaitInstance("o-1");
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("amount", 250L)
                .containsEntry("customer", "alice")
                .containsEntry("topic", base + "/EU/new")
                .containsEntry("region", "EU")
                .containsEntry("qos", 1L)
                .containsEntry("trace", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

        // acknowledged: a consumer that takes over the session gets no redelivery
        consumers.get(0).close();
        start(subscription);
        await().during(Duration.ofSeconds(2))
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(instances()).isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageCorrelatesWithBusinessKeyAndCorrelationKeys() {
        String topic = MosquittoBroker.unique("correlate");
        start(correlate("correlate", topic)
                .correlationKey("customer", "$.customer")
                .variable("paid", "$.amount")
                .build());
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "o-9", Variables.putValue("customer", "alice"));

        MosquittoBroker.publish(topic, "{\"orderId\":\"o-9\",\"customer\":\"alice\",\"amount\":12}");

        awaitFinished(waiting);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageStaysUnacknowledgedWhileTheEngineCallFailsAndIsRedeliveredToTheNextConsumer() {
        String topic = MosquittoBroker.unique("nocommit");
        // nobody waits for the message, so the engine call fails on every attempt
        MqttSubscription subscription =
                correlate("nocommit", topic).maxAttempts(1000).build();
        MqttProcessConsumer first = start(subscription);
        MosquittoBroker.publish(topic, "{\"orderId\":\"later\"}");
        // let it fail a few times, then stop: the message was delivered but never acknowledged
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).until(first::isRunning);
        first.close();

        ProcessInstance waiting = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "later");
        start(subscription);

        awaitFinished(waiting);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void retryWithBackoffSucceedsOnceTheProcessIsWaiting() {
        String topic = MosquittoBroker.unique("retry");
        start(correlate("retry", topic).maxAttempts(50).build());
        MosquittoBroker.publish(topic, "{\"orderId\":\"late\"}");
        await().during(Duration.ofMillis(800)).atMost(Duration.ofSeconds(3)).until(() -> instances() == 0);

        ProcessInstance waiting = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "late");

        awaitFinished(waiting);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void exhaustedRetriesDeadLetterTheMessageWithTheReasonAndAcknowledgeTheOriginal() {
        String topic = MosquittoBroker.unique("exhaust");
        String dlt = MosquittoBroker.unique("exhaust-dlt");
        MqttSubscription subscription =
                correlate("exhaust", topic).maxAttempts(2).deadLetterTopic(dlt).build();
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            start(subscription);

            MosquittoBroker.publish(topic, "{\"orderId\":\"nobody\"}", 1, false, Map.of("tag", "x"));

            Mqtt5Publish message = awaitMessages(dead, 1).get(0);
            assertThat(Collector.text(message)).isEqualTo("{\"orderId\":\"nobody\"}");
            assertThat(Collector.property(message, MqttProcessConsumer.DLT_REASON))
                    .contains("the engine call failed 2 times");
            assertThat(Collector.property(message, MqttProcessConsumer.DLT_SUBSCRIPTION))
                    .isEqualTo("exhaust");
            assertThat(Collector.property(message, MqttProcessConsumer.DLT_ORIGINAL_TOPIC))
                    .isEqualTo(topic);
            assertThat(Collector.property(message, "tag")).isEqualTo("x");

            // acknowledged: the next consumer does not get it again
            consumers.get(0).close();
            start(subscription);
            await().during(Duration.ofSeconds(2))
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(dead.messages()).hasSize(1));
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aMessageThatDoesNotFitTheMappingIsDeadLetteredAtOnce() {
        String topic = MosquittoBroker.unique("mapping");
        String dlt = MosquittoBroker.unique("mapping-dlt");
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            start(startOrders("mapping", topic).deadLetterTopic(dlt).build());

            // $.customer.name is missing
            MosquittoBroker.publish(topic, "{\"orderId\":\"o-map\",\"amount\":7}");

            Mqtt5Publish message = awaitMessages(dead, 1).get(0);
            assertThat(Collector.property(message, MqttProcessConsumer.DLT_REASON))
                    .contains("yields no value");
            assertThat(instances()).isZero();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void payloadThatIsNotUtf8TextIsDeadLettered() {
        String topic = MosquittoBroker.unique("binary");
        String dlt = MosquittoBroker.unique("binary-dlt");
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            start(startOrders("binary", topic).deadLetterTopic(dlt).build());

            MosquittoBroker.publishBytes(topic, new byte[] {(byte) 0xFF, (byte) 0xFE, 0x01}, 1, false, Map.of());

            Mqtt5Publish message = awaitMessages(dead, 1).get(0);
            assertThat(message.getPayloadAsBytes()).containsExactly((byte) 0xFF, (byte) 0xFE, 0x01);
            assertThat(Collector.property(message, MqttProcessConsumer.DLT_REASON))
                    .contains("not valid UTF-8");
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void payloadAboveTheLimitIsDeadLetteredWithoutItsPayload() {
        String topic = MosquittoBroker.unique("large");
        String dlt = MosquittoBroker.unique("large-dlt");
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            start(startOrders("large", topic)
                    .deadLetterTopic(dlt)
                    .maxBodyBytes(16)
                    .build());

            MosquittoBroker.publish(topic, "{\"orderId\":\"o-large\",\"amount\":1,\"customer\":{\"name\":\"a\"}}");

            Mqtt5Publish message = awaitMessages(dead, 1).get(0);
            assertThat(message.getPayloadAsBytes()).isEmpty();
            assertThat(Collector.property(message, MqttProcessConsumer.DLT_REASON))
                    .contains("maxBodyBytes (16)");
            assertThat(instances()).isZero();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void discardAcknowledgesAPoisonMessageAndLosesIt() {
        String topic = MosquittoBroker.unique("discard");
        MqttSubscription subscription =
                startOrders("discard", topic).onPoison(PoisonHandling.DISCARD).build();
        start(subscription);

        MosquittoBroker.publish(topic, "not json");

        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).until(() -> instances() == 0);
        consumers.get(0).close();
        start(subscription);
        // a good message afterwards is processed: the poison one did not block the subscription
        MosquittoBroker.publish(topic, "{\"orderId\":\"o-ok\",\"amount\":1,\"customer\":{\"name\":\"a\"}}");
        awaitInstance("o-ok");
        assertThat(instances()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void retainedMessagesAreIgnoredByDefaultAndProcessedOnRequest() {
        String topic = MosquittoBroker.unique("retained");
        MosquittoBroker.publish(
                topic, "{\"orderId\":\"o-r\",\"amount\":1,\"customer\":{\"name\":\"a\"}}", 1, true, Map.of());
        try {
            start(startOrders("retained-ignore", topic).build());
            await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).until(() -> instances() == 0);

            start(startOrders("retained-process", topic)
                    .retainedMessages(RetainedHandling.PROCESS)
                    .build());
            awaitInstance("o-r");
        } finally {
            consumers.forEach(MqttProcessConsumer::close);
            MosquittoBroker.clearRetained(topic);
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void qosZeroSubscriptionProcessesMessages() {
        String topic = MosquittoBroker.unique("qos0");
        start(startOrders("qos0", topic).qos(QosLevel.AT_MOST_ONCE).build());

        MosquittoBroker.publish(
                topic, "{\"orderId\":\"o-q0\",\"amount\":1,\"customer\":{\"name\":\"a\"}}", 0, false, Map.of());

        awaitInstance("o-q0");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void exactlyOnceSubscriptionProcessesMessages() {
        String topic = MosquittoBroker.unique("qos2");
        start(startOrders("qos2", topic).qos(QosLevel.EXACTLY_ONCE).build());

        MosquittoBroker.publish(
                topic, "{\"orderId\":\"o-q2\",\"amount\":1,\"customer\":{\"name\":\"a\"}}", 2, false, Map.of());

        awaitInstance("o-q2");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void consumerReconnectsAfterTheBrokerClosedItsConnection() {
        String topic = MosquittoBroker.unique("drop");
        MqttProcessConsumer consumer = start(startOrders("drop", topic).build());
        assertThat(consumer.connections()).isEqualTo(1);

        MosquittoBroker.dropConnectionOf(consumer.clientId());

        await().atMost(Duration.ofSeconds(10)).until(() -> consumer.connections() >= 2 && consumer.isConnected());
        MosquittoBroker.publish(topic, "{\"orderId\":\"o-drop\",\"amount\":1,\"customer\":{\"name\":\"a\"}}");
        awaitInstance("o-drop");
        assertThat(consumer.isRunning()).isTrue();
        assertThat(consumer.failures()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messagesPublishedWhileTheConsumerIsStoppedAreDeliveredWithThePersistentSession() {
        String topic = MosquittoBroker.unique("offline");
        MqttSubscription subscription = startOrders("offline", topic).build();
        start(subscription).close();

        MosquittoBroker.publish(topic, "{\"orderId\":\"o-off\",\"amount\":1,\"customer\":{\"name\":\"a\"}}");
        start(subscription);

        awaitInstance("o-off");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void sharedSubscriptionDeliversToTheGroup() {
        String topic = MosquittoBroker.unique("shared");
        start(startOrders("shared", "$share/engines/" + topic).build());

        MosquittoBroker.publish(topic, "{\"orderId\":\"o-sh\",\"amount\":1,\"customer\":{\"name\":\"a\"}}");

        awaitInstance("o-sh");
    }
}
