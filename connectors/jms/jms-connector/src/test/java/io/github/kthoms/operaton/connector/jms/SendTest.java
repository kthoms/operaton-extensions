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
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jms.ArtemisBroker.Received;
import io.github.kthoms.operaton.connector.jms.connector.JmsSendConnector;
import io.github.kthoms.operaton.connector.jms.connector.SendAction;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import jakarta.jms.DeliveryMode;
import jakarta.jms.JMSConsumer;
import jakarta.jms.JMSContext;
import jakarta.jms.MapMessage;
import jakarta.jms.Message;
import jakarta.jms.TextMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The outbound side against an embedded engine and a real broker. */
class SendTest {

    static final JmsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void connectorSendsAfterCommitToAQueueWithHeadersAndProcessProperties() throws Exception {
        String queue = ArtemisBroker.unique("connector");
        RuntimeService runtime = engine.getRuntimeService();

        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "send-connector",
                "order-4711",
                Variables.putValue("destination", queue)
                        .putValue("destinationType", "QUEUE")
                        .putValue("payload", Map.of("orderId", "order-4711"))
                        .putValue("traceparent", TRACEPARENT));

        List<Received> messages = ArtemisBroker.read(queue, Duration.ofSeconds(1));
        assertThat(messages).hasSize(1);
        Received received = messages.get(0);
        assertThat(received.message()).isInstanceOf(TextMessage.class);
        assertThat(received.body()).isEqualTo("{\"orderId\":\"order-4711\"}");
        Message message = received.message();
        assertThat(message.getJMSCorrelationID()).isEqualTo("order-4711");
        assertThat(message.getJMSType()).isEqualTo("order-event");
        assertThat(message.getJMSPriority()).isEqualTo(7);
        assertThat(message.getJMSDeliveryMode()).isEqualTo(DeliveryMode.PERSISTENT);
        assertThat(message.getJMSExpiration()).isPositive();
        assertThat(received.property(SendAction.PROP_PROCESS_INSTANCE_ID)).isEqualTo(instance.getId());
        assertThat(received.property(SendAction.PROP_BUSINESS_KEY)).isEqualTo("order-4711");
        assertThat(received.property(SendAction.PROP_ACTIVITY_ID)).isEqualTo("send");
        assertThat(received.property(SendAction.PROP_PROCESS_DEFINITION_ID)).startsWith("send-connector:");
        assertThat(received.property(SendAction.TRACEPARENT)).isEqualTo(TRACEPARENT);
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void connectorPublishesToATopicSubscriber() {
        String topic = ArtemisBroker.unique("topic");
        try (JMSContext subscriber = ArtemisBroker.factory().createContext();
                JMSConsumer consumer = subscriber.createConsumer(subscriber.createTopic(topic))) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-connector",
                            Variables.putValue("destination", topic)
                                    .putValue("destinationType", "TOPIC")
                                    .putValue("payload", "status changed"));

            assertThat(consumer.receiveBody(String.class, 5000)).isEqualTo("status changed");
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void invalidTraceparentVariableIsNotPropagated() {
        String queue = ArtemisBroker.unique("badtrace");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-connector",
                        Variables.putValue("destination", queue)
                                .putValue("payload", "text")
                                .putValue("traceparent", "not-a-traceparent"));

        Received received = ArtemisBroker.read(queue, Duration.ofSeconds(1)).get(0);
        assertThat(received.property(SendAction.TRACEPARENT)).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/send-then-fail.bpmn")
    void nothingIsSentWhenTheTransactionRollsBack() {
        String queue = ArtemisBroker.unique("rollback");
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "send-then-fail",
                        Variables.putValue("destination", queue).putValue("payload", "never")))
                .hasMessageContaining("boom");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(ArtemisBroker.read(queue, Duration.ofSeconds(1))).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void delegateSendsAMapMessageWithTypedPropertiesNonPersistentAndImmediately() throws Exception {
        String queue = ArtemisBroker.unique("delegate");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-delegate",
                        "bk-1",
                        Variables.putValue("destination", queue)
                                .putValue("payload", Map.of("orderId", "o-1", "quantity", 3)));

        Received received = ArtemisBroker.read(queue, Duration.ofSeconds(1)).get(0);
        MapMessage map = (MapMessage) received.message();
        assertThat(map.getString("orderId")).isEqualTo("o-1");
        assertThat(map.getInt("quantity")).isEqualTo(3);
        assertThat(map.getJMSDeliveryMode()).isEqualTo(DeliveryMode.NON_PERSISTENT);
        assertThat(received.property("custom")).isEqualTo("yes");
        assertThat(received.rawProperty("number")).isEqualTo(7L);
        assertThat(received.property(SendAction.PROP_BUSINESS_KEY)).isEqualTo("bk-1");
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void unsupportedPropertyNameFailsTheProcessLoudly() {
        // 'bad-name' is not a JMS identifier
        assertThatThrownBy(() ->
                        OutboundMessage.builder("q").property("bad-name", "x").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a valid JMS identifier");
        assertThatThrownBy(
                        () -> OutboundMessage.builder("q").property("JMSX", "x").build())
                .hasMessageContaining("reserved");
        assertThatThrownBy(() ->
                        OutboundMessage.builder("q").property("n", new Object()).build())
                .hasMessageContaining("text, a number or a boolean");
    }

    @Test
    void connectorRejectsUnknownParametersAndMissingBrokers() {
        JmsSendConnector connector = new JmsSendConnector();

        assertThatThrownBy(
                        () -> connector.createRequest().with("destinatio", "q").execute())
                .hasMessageContaining("Unknown parameter 'destinatio'");
        assertThatThrownBy(() -> connector.createRequest().destination("q").execute())
                .hasMessageContaining("No JMS broker configured");
        connector.setBrokers(PLUGIN.getBrokers());
        assertThatThrownBy(() -> connector
                        .createRequest()
                        .with("broker", "other")
                        .destination("q")
                        .execute())
                .hasMessageContaining("unknown broker 'other'");
        assertThatThrownBy(() -> connector.createRequest().body("x").execute())
                .hasMessageContaining("parameter 'destination' is required");
        assertThatThrownBy(() -> connector
                        .createRequest()
                        .destination("q")
                        .with("destinationType", "STREAM")
                        .execute())
                .hasMessageContaining("QUEUE or TOPIC");
        assertThatThrownBy(() -> connector
                        .createRequest()
                        .destination("q")
                        .with("priority", 12)
                        .execute())
                .hasMessageContaining("priority must be 0 to 9");
    }

    @Test
    void connectorSendsBytesWithExplicitBrokerOutsideAProcess() {
        String queue = ArtemisBroker.unique("direct");
        JmsSendConnector connector = new JmsSendConnector();
        connector.setBrokers(PLUGIN.getBrokers());

        var response = connector
                .createRequest()
                .with("broker", "main")
                .with("deliveryMode", "IMMEDIATE")
                .destination(queue)
                .body(new byte[] {104, 105})
                .properties(Map.of("flag", true))
                .execute();

        assertThat((Object) response.getResponseParameter("confirmed")).isEqualTo(true);
        assertThat((Object) response.getResponseParameter("destinationType")).isEqualTo("QUEUE");
        Received received = ArtemisBroker.read(queue, Duration.ofSeconds(1)).get(0);
        assertThat(received.message()).isInstanceOf(jakarta.jms.BytesMessage.class);
        assertThat(received.body()).isEqualTo("hi");
        assertThat(received.rawProperty("flag")).isEqualTo(true);
    }

    @Test
    void aPropertyNumberThatWouldExpandPastTheLimitIsRefusedWithoutExpandingIt() {
        for (String text : new String[] {"1e500000000", "-1e500000000"}) {
            JmsSendConnector connector = new JmsSendConnector();
            connector.setBrokers(PLUGIN.getBrokers());
            var request = connector
                    .createRequest()
                    .with("broker", "main")
                    .destination(ArtemisBroker.unique("big"))
                    .body("x")
                    .properties(Map.of("big", new java.math.BigDecimal(text)));
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(1),
                    () -> assertThatThrownBy(request::execute)
                            .as(text)
                            .hasStackTraceContaining("property 'big'")
                            .hasStackTraceContaining("1000 digits")
                            .hasMessageNotContaining("500000000"));
        }
    }

    @Test
    void aPropertyNumberOfExactlyTheLimitIsEncodedExactly() throws ReflectiveOperationException {
        var method = SendAction.class.getDeclaredMethod("propertyValue", String.class, Object.class);
        method.setAccessible(true);

        assertThat(method.invoke(null, "big", new java.math.BigDecimal("1E+999")))
                .isEqualTo("1" + "0".repeat(999));
    }

    @Test
    void afterCommitOutsideAnEngineCommandFails() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .sendAfterCommit(OutboundMessage.builder("q").build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no engine command is active");
    }

    @Test
    void sendToATopicWithoutSubscribersIsAcceptedAndDropped() {
        PLUGIN.getBrokers()
                .get("main")
                .publisher()
                .sendNow(OutboundMessage.builder(ArtemisBroker.unique("nobody"))
                        .destinationType(DestinationType.TOPIC)
                        .text("x")
                        .build());
    }

    @Test
    void invalidReplyToOnARequestIsRejected() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .request(
                                OutboundMessage.builder("q")
                                        .replyTo("r", DestinationType.QUEUE)
                                        .build(),
                                Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("creates its own reply queue");
    }
}
