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

import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.connector.PublishAction;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The outbound side over MQTT 5 against an embedded engine and a real broker. */
class PublishTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static List<Mqtt5Publish> awaitMessages(Collector collector, int count) {
        await().atMost(Duration.ofSeconds(10)).until(() -> collector.messages().size() >= count);
        return collector.messages();
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void connectorPublishesAfterCommitWithProcessProperties() {
        String topic = MosquittoBroker.unique("orders");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            RuntimeService runtime = engine.getRuntimeService();

            ProcessInstance instance = runtime.startProcessInstanceByKey(
                    "send-connector",
                    "order-4711",
                    Variables.putValue("topic", topic)
                            .putValue("payload", Map.of("orderId", "order-4711"))
                            .putValue("qos", 1)
                            .putValue("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

            Mqtt5Publish message = awaitMessages(collector, 1).get(0);
            assertThat(Collector.text(message)).isEqualTo("{\"orderId\":\"order-4711\"}");
            assertThat(message.getQos()).isEqualTo(MqttQos.AT_LEAST_ONCE);
            assertThat(message.isRetain()).isFalse();
            // a map body is JSON, and says so
            assertThat(message.getContentType())
                    .hasValueSatisfying(c -> assertThat(c.toString()).isEqualTo("application/json"));
            assertThat(Collector.property(message, PublishAction.PROP_PROCESS_INSTANCE_ID))
                    .isEqualTo(instance.getId());
            assertThat(Collector.property(message, PublishAction.PROP_BUSINESS_KEY))
                    .isEqualTo("order-4711");
            assertThat(Collector.property(message, PublishAction.PROP_ACTIVITY_ID))
                    .isEqualTo("send");
            assertThat(Collector.property(message, PublishAction.PROP_PROCESS_DEFINITION_ID))
                    .startsWith("send-connector:");
            assertThat(Collector.property(message, PublishAction.TRACEPARENT))
                    .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-connector-v5.bpmn")
    void mqtt5PropertiesAreSent() {
        String topic = MosquittoBroker.unique("props");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-connector-v5",
                            "key-1",
                            Variables.putValue("topic", topic).putValue("payload", "hello"));

            Mqtt5Publish message = awaitMessages(collector, 1).get(0);
            assertThat(Collector.text(message)).isEqualTo("hello");
            assertThat(message.getContentType().orElseThrow().toString()).isEqualTo("text/plain");
            assertThat(message.getMessageExpiryInterval().orElseThrow()).isPositive();
            assertThat(message.getResponseTopic().orElseThrow().toString()).isEqualTo("replies/order");
            assertThat(java.nio.charset.StandardCharsets.UTF_8
                            .decode(message.getCorrelationData().orElseThrow().duplicate())
                            .toString())
                    .isEqualTo("key-1");
            assertThat(Collector.property(message, "source")).isEqualTo("operaton");
            assertThat(Collector.property(message, "number")).isEqualTo("7");
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void everyQosIsDeliveredAtThatQos() {
        String topic = MosquittoBroker.unique("qos");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            for (int qos = 0; qos <= 2; qos++) {
                engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "send-connector",
                                Variables.putValue("topic", topic)
                                        .putValue("payload", "q" + qos)
                                        .putValue("qos", qos));
            }

            List<Mqtt5Publish> messages = awaitMessages(collector, 3);
            assertThat(messages)
                    .extracting(Collector::text, m -> m.getQos().getCode())
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("q0", 0),
                            org.assertj.core.groups.Tuple.tuple("q1", 1),
                            org.assertj.core.groups.Tuple.tuple("q2", 2));
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void retainedMessagesAreKeptByTheBroker() {
        String topic = MosquittoBroker.unique("retained");
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-connector",
                        Variables.putValue("topic", topic)
                                .putValue("payload", "last known")
                                .putValue("retain", true));

        try (Collector late = MosquittoBroker.collect(topic)) {
            Mqtt5Publish message = awaitMessages(late, 1).get(0);
            assertThat(Collector.text(message)).isEqualTo("last known");
            assertThat(message.isRetain()).isTrue();
        } finally {
            MosquittoBroker.clearRetained(topic);
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void delegateWithImmediateDeliveryPublishesInsideTheTransactionAndConfirms() {
        String topic = MosquittoBroker.unique("delegate");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-delegate",
                            Variables.putValue("topic", topic)
                                    .putValue("payload", "now")
                                    .putValue("qos", 2));

            assertThat(Collector.text(awaitMessages(collector, 1).get(0))).isEqualTo("now");
            List<HistoricVariableInstance> confirmed = engine.getHistoryService()
                    .createHistoricVariableInstanceQuery()
                    .processInstanceId(instance.getId())
                    .variableName("mqttConfirmed")
                    .list();
            assertThat(confirmed)
                    .singleElement()
                    .satisfies(v -> assertThat(v.getValue()).isEqualTo(true));
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-then-fail.bpmn")
    void nothingIsPublishedWhenTheTransactionRollsBack() {
        String topic = MosquittoBroker.unique("rollback");
        RuntimeService runtime = engine.getRuntimeService();
        try (Collector collector = MosquittoBroker.collect(topic)) {
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                            "send-then-fail", Variables.putValue("topic", topic).putValue("payload", "never")))
                    .hasMessageContaining("boom");

            assertThat(runtime.createProcessInstanceQuery().count()).isZero();
            await().during(Duration.ofSeconds(1))
                    .atMost(Duration.ofSeconds(3))
                    .untilAsserted(() -> assertThat(collector.messages()).isEmpty());
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void invalidParametersFailTheTaskLoudly() {
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "send-connector",
                        Variables.putValue("payload", "x")
                                .putValue("topic", "a/b")
                                .putValue("qos", 3)))
                .hasStackTraceContaining("QoS must be 0, 1 or 2, got 3");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "send-connector", Variables.putValue("payload", "x").putValue("topic", "sensors/+/temp")))
                .hasStackTraceContaining("contains a wildcard");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "send-connector", Variables.putValue("payload", "x").putValue("topic", "")))
                .hasStackTraceContaining("parameter 'topic' is required");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "send-connector",
                        Variables.putValue("payload", "x")
                                .putValue("topic", "a")
                                .putValue("qos", "maybe")))
                .hasStackTraceContaining("must be 0, 1 or 2");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void unknownParameterIsRejected() {
        var connector = org.operaton.connect.Connectors.getConnector("mqtt-publish");
        var request = (io.github.kthoms.operaton.connector.mqtt.connector.MqttRequest) connector.createRequest();
        request.topic("a").with("qoss", 1);

        assertThatThrownBy(request::execute).hasMessageContaining("Unknown parameter 'qoss'");
    }

    @Test
    void aFractionalQosOrExpiryIsRejectedNotTruncated() {
        var connector = org.operaton.connect.Connectors.getConnector("mqtt-publish");
        for (Object fraction : new Object[] {1.7, 0.5f, new java.math.BigDecimal("1.5")}) {
            var request = (io.github.kthoms.operaton.connector.mqtt.connector.MqttRequest) connector.createRequest();
            request.topic("a").with("qos", fraction);
            assertThatThrownBy(request::execute)
                    .as("qos %s", fraction)
                    .hasMessageContaining("parameter 'qos' must be a whole number");
        }
        var request = (io.github.kthoms.operaton.connector.mqtt.connector.MqttRequest) connector.createRequest();
        request.topic("a").with("messageExpiryInterval", 2.5);
        assertThatThrownBy(request::execute).hasMessageContaining("parameter 'messageExpiryInterval' must be a whole");
    }

    @Test
    void aUserPropertyNumberThatWouldExpandPastTheLimitIsRefusedWithoutExpandingIt() {
        var connector = org.operaton.connect.Connectors.getConnector("mqtt-publish");
        for (String text : new String[] {"1e500000000", "-1e500000000"}) {
            var request = (io.github.kthoms.operaton.connector.mqtt.connector.MqttRequest) connector.createRequest();
            request.topic("a").with("userProperties", Map.of("big", new java.math.BigDecimal(text)));
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(1),
                    () -> assertThatThrownBy(request::execute)
                            .as(text)
                            .hasMessageContaining("user property 'big'")
                            .hasMessageContaining("1000 digits")
                            .hasMessageNotContaining("500000000"));
        }
    }

    @Test
    void aUserPropertyNumberOfExactlyTheLimitIsEncodedExactly() {
        String expected = "1" + "0".repeat(999);
        var properties = new java.util.HashMap<String, String>();
        invokeAddExplicitProperties(properties, Map.of("big", new java.math.BigDecimal("1E+999")));
        assertThat(properties).containsEntry("big", expected);
    }

    private static void invokeAddExplicitProperties(Map<String, String> properties, Object explicit) {
        try {
            var method = PublishAction.class.getDeclaredMethod("addExplicitProperties", Map.class, Object.class);
            method.setAccessible(true);
            method.invoke(null, properties, explicit);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void anOverlongContentTypeIsRejectedUpFrontAndNothingIsPublished() {
        String topic = MosquittoBroker.unique("ctype");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            var connector = org.operaton.connect.Connectors.getConnector("mqtt-publish");
            var request = (io.github.kthoms.operaton.connector.mqtt.connector.MqttRequest) connector.createRequest();
            request.topic(topic).with("contentType", "x".repeat(70000));

            assertThatThrownBy(request::execute).hasMessageContaining("content type");
            await().during(Duration.ofSeconds(1))
                    .atMost(Duration.ofSeconds(3))
                    .untilAsserted(() -> assertThat(collector.messages()).isEmpty());
        }
    }
}
