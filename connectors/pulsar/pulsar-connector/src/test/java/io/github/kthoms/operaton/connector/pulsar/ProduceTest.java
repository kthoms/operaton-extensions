/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pulsar.connector.PulsarProduceConnector;
import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import io.github.kthoms.operaton.connector.pulsar.producer.ProduceAction;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.pulsar.client.api.Message;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The outbound side against an embedded engine and a real broker. */
class ProduceTest {

    static final PulsarBroker BROKER = PulsarBroker.start();

    static final PulsarConnectorPlugin PLUGIN = EngineSupport.plugin(BROKER.serviceUrl());

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closeAll() {
        PLUGIN.close();
        BROKER.close();
    }

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    @Deployment(resources = "bpmn/produce-connector.bpmn")
    void connectorSendsAfterCommitWithProcessProperties() {
        String topic = PulsarBroker.topic("connector");
        RuntimeService runtime = engine.getRuntimeService();

        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "produce-connector",
                "order-4711",
                Variables.putValue("topic", topic)
                        .putValue("payload", "{\"orderId\":\"order-4711\"}")
                        .putValue("traceparent", TRACEPARENT));

        List<Message<byte[]>> messages = BROKER.read(topic, Duration.ofSeconds(2));
        assertThat(messages).hasSize(1);
        Message<byte[]> message = messages.get(0);
        assertThat(message.getKey()).isEqualTo("order-4711");
        assertThat(PulsarBroker.text(message)).isEqualTo("{\"orderId\":\"order-4711\"}");
        assertThat(message.getProperty(ProduceAction.PROPERTY_PROCESS_INSTANCE_ID))
                .isEqualTo(instance.getId());
        assertThat(message.getProperty(ProduceAction.PROPERTY_BUSINESS_KEY)).isEqualTo("order-4711");
        assertThat(message.getProperty(ProduceAction.PROPERTY_ACTIVITY_ID)).isEqualTo("send");
        assertThat(message.getProperty(ProduceAction.PROPERTY_PROCESS_DEFINITION_ID))
                .startsWith("produce-connector:");
        assertThat(message.getProperty(ProduceAction.TRACEPARENT)).isEqualTo(TRACEPARENT);
    }

    @Test
    @Deployment(resources = "bpmn/produce-connector.bpmn")
    void malformedTraceparentVariableIsNotPropagated() {
        String topic = PulsarBroker.topic("badtrace");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "produce-connector",
                        Variables.putValue("topic", topic)
                                .putValue("payload", "x")
                                .putValue("traceparent", "not-a-traceparent"));

        Message<byte[]> message = BROKER.read(topic, Duration.ofSeconds(2)).get(0);
        assertThat(message.getProperties()).doesNotContainKey(ProduceAction.TRACEPARENT);
    }

    @Test
    @Deployment(resources = "bpmn/produce-then-fail.bpmn")
    void nothingIsProducedWhenTheTransactionRollsBack() {
        String topic = PulsarBroker.topic("rollback");
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "produce-then-fail", Variables.putValue("topic", topic).putValue("payload", "never")))
                .hasMessageContaining("boom");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(BROKER.read(topic, Duration.ofSeconds(2))).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/produce-delegate.bpmn")
    void delegateSendsAfterCommit() {
        String topic = PulsarBroker.topic("delegate");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "produce-delegate",
                        "bk-1",
                        Variables.putValue("topic", topic).putValue("payload", "hello"));

        List<Message<byte[]>> messages = BROKER.read(topic, Duration.ofSeconds(2));
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).getKey()).isEqualTo("bk-1");
        assertThat(PulsarBroker.text(messages.get(0))).isEqualTo("hello");
        assertThat(messages.get(0).getProperty(ProduceAction.PROPERTY_PROCESS_INSTANCE_ID))
                .isEqualTo(instance.getId());
    }

    @Test
    @Deployment(resources = "bpmn/produce-immediate.bpmn")
    void immediateModeReportsTheMessageId() {
        String topic = PulsarBroker.topic("immediate");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "produce-immediate", Variables.putValue("topic", topic).putValue("payload", "now"));

        List<Message<byte[]>> messages = BROKER.read(topic, Duration.ofSeconds(1));
        assertThat(messages).hasSize(1);
        Object sent = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("sentMessageId")
                .singleResult()
                .getValue();
        assertThat(sent).isEqualTo(messages.get(0).getMessageId().toString());
    }

    @Test
    @Deployment(resources = "bpmn/produce-delayed.bpmn")
    void delayedDeliveryHidesTheMessageFromASharedSubscriptionUntilTheDelayPassed() throws Exception {
        String topic = PulsarBroker.topic("delayed");
        try (var consumer = BROKER.client()
                .newConsumer(org.apache.pulsar.client.api.Schema.BYTES)
                .topic(topic)
                .subscriptionName("delayed-test")
                .subscriptionType(org.apache.pulsar.client.api.SubscriptionType.Shared)
                .subscribe()) {
            long sentAt = System.nanoTime();

            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "produce-delayed",
                            "remind-1",
                            Variables.putValue("topic", topic)
                                    .putValue("payload", "reminder")
                                    .putValue("delayMs", 4000));

            assertThat(consumer.receive(2000, java.util.concurrent.TimeUnit.MILLISECONDS))
                    .as("not visible during the delay")
                    .isNull();
            Message<byte[]> message = consumer.receive(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(message).isNotNull();
            assertThat(PulsarBroker.text(message)).isEqualTo("reminder");
            assertThat(Duration.ofNanos(System.nanoTime() - sentAt)).isGreaterThanOrEqualTo(Duration.ofSeconds(3));
            consumer.acknowledge(message);
        }
    }

    @Test
    void connectorWithOwnClientSendsExplicitPropertiesKeyAndSerializesMapsAsJson() {
        String topic = PulsarBroker.topic("adhoc");
        PulsarProduceConnector connector = new PulsarProduceConnector();
        try {
            connector
                    .createRequest()
                    .with("serviceUrl", BROKER.serviceUrl())
                    .with("deliveryMode", "IMMEDIATE")
                    .topic(topic)
                    .key("k")
                    .value(Map.of("a", 1))
                    .properties(Map.of("x-custom", "yes", "x-number", 7))
                    .execute();
        } finally {
            connector.close();
        }

        Message<byte[]> message = BROKER.read(topic, Duration.ofSeconds(1)).get(0);
        assertThat(message.getKey()).isEqualTo("k");
        assertThat(PulsarBroker.text(message)).isEqualTo("{\"a\":1}");
        assertThat(message.getProperty("x-custom")).isEqualTo("yes");
        assertThat(message.getProperty("x-number")).isEqualTo("7");
        assertThat(message.getProperties()).doesNotContainKey(ProduceAction.PROPERTY_PROCESS_INSTANCE_ID);
    }

    @Test
    void connectorRejectsUnknownParametersAndMissingSender() {
        PulsarProduceConnector connector = new PulsarProduceConnector();

        assertThatThrownBy(() -> connector.createRequest().with("topik", "t").execute())
                .hasMessageContaining("Unknown parameter 'topik'");
        assertThatThrownBy(() -> connector.createRequest().topic("t").execute())
                .hasMessageContaining("No Pulsar client configured");
    }

    @Test
    void perRequestServiceUrlAndClientPropertiesAreRefusedWhileAClientIsConfigured() {
        PulsarProduceConnector wired =
                (PulsarProduceConnector) org.operaton.connect.Connectors.getConnector("pulsar-produce");

        assertThatThrownBy(() -> wired.createRequest()
                        .with("serviceUrl", "pulsar://elsewhere:6650")
                        .topic("t")
                        .execute())
                .hasMessageContaining("refused because the engine has a configured Pulsar client");
        assertThatThrownBy(() -> wired.createRequest()
                        .with("clientProperties", Map.of("operationTimeoutMs", "100"))
                        .topic("t")
                        .execute())
                .hasMessageContaining("refused because the engine has a configured Pulsar client");
    }

    @Test
    void perRequestClientsAreLimitedToSafeKeysAndBounded() {
        PulsarProduceConnector connector = new PulsarProduceConnector();
        try {
            assertThatThrownBy(() -> connector
                            .createRequest()
                            .with("serviceUrl", "pulsar://localhost:1")
                            .with("clientProperties", Map.of("tlsAllowInsecureConnection", "true", "authParams", "x"))
                            .topic("t")
                            .execute())
                    .hasMessageContaining("[authParams, tlsAllowInsecureConnection] are not allowed per request");

            for (int i = 0; i < PulsarProduceConnector.MAX_AD_HOC_CLIENTS; i++) {
                int port = i + 1;
                assertThatThrownBy(() -> connector
                                .createRequest()
                                .with("serviceUrl", "pulsar://localhost:" + port)
                                .topic("t")
                                .execute())
                        .hasMessageContaining("no engine command is active");
            }
            assertThatThrownBy(() -> connector
                            .createRequest()
                            .with("serviceUrl", "pulsar://localhost:99")
                            .topic("t")
                            .execute())
                    .hasMessageContaining("more than 8 distinct per-request clients");
        } finally {
            connector.close();
        }
    }

    @Test
    void closingThePluginDetachesTheConnectorFromTheClosedSender() {
        PulsarConnectorPlugin own = EngineSupport.plugin(BROKER.serviceUrl());
        var sender = own.getSender();
        PulsarProduceConnector connector = new PulsarProduceConnector();
        connector.setSender(sender);

        connector.clearSender(sender);

        assertThatThrownBy(() -> connector.createRequest().topic("t").execute()).hasMessageContaining("is closed");
        assertThatThrownBy(() -> connector
                        .createRequest()
                        .with("serviceUrl", BROKER.serviceUrl())
                        .topic("t")
                        .execute())
                .hasMessageContaining("is closed");
        own.close();
    }

    @Test
    void noPerRequestClientIsBuiltAfterTheConnectorWasClosed() {
        PulsarProduceConnector connector = new PulsarProduceConnector();
        connector.close();

        assertThatThrownBy(() -> connector
                        .createRequest()
                        .with("serviceUrl", BROKER.serviceUrl())
                        .topic("t")
                        .execute())
                .hasMessageContaining("is closed");
    }

    @Test
    void afterCommitOutsideAnEngineCommandFails() {
        assertThatThrownBy(() -> PLUGIN.getSender()
                        .sendAfterCommit(OutboundMessage.builder("t").build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no engine command is active");
    }
}
