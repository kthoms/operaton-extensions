/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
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

/** The outbound side against the Service Bus emulator. */
class SendTest {

    static final AzureServiceBusConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private Object historic(ProcessInstance instance, String variable) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult()
                .getValue();
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send.bpmn")
    void connectorSendsToAQueueAfterCommitWithPropertiesAndMessageFields() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send",
                        "order-9",
                        Variables.putValue("queue", "send-after-commit")
                                .putValue("payload", Map.of("status", "confirmed"))
                                .putValue("properties", Map.of("status", "confirmed", "amount", 12))
                                .putValue("subject", "order.confirmed")
                                .putValue("messageId", "business-id-1")
                                .putValue("timeToLive", "PT10M"));

        ServiceBusReceivedMessage message = EmulatorSupport.receiveFromQueue(
                        "send-after-commit", 1, Duration.ofSeconds(30))
                .get(0);
        assertThat(message.getBody().toString()).isEqualTo("{\"status\":\"confirmed\"}");
        assertThat(message.getMessageId()).isEqualTo("business-id-1");
        assertThat(message.getSubject()).isEqualTo("order.confirmed");
        assertThat(message.getTimeToLive()).isEqualTo(Duration.ofMinutes(10));
        assertThat(message.getApplicationProperties())
                .containsEntry("status", "confirmed")
                .containsEntry("amount", "12")
                .containsEntry("operaton-business-key", "order-9")
                .containsEntry("operaton-activity-id", "send")
                .containsKeys("operaton-process-instance-id", "operaton-process-definition-id");
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send.bpmn")
    void connectorSendsToATopicAndTheSubscriptionReceivesIt() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send",
                        Variables.putValue("topic", "send-topic").putValue("payload", "to-the-topic"));

        ServiceBusReceivedMessage message = EmulatorSupport.receiveFromSubscription(
                        "send-topic", "send-topic-sub", 1, Duration.ofSeconds(30))
                .get(0);
        assertThat(message.getBody().toString()).isEqualTo("to-the-topic");
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send.bpmn")
    void aSessionIdIsSentAndSessionEntitiesAreServed() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send",
                        Variables.putValue("queue", "send-session")
                                .putValue("payload", "in-session")
                                .putValue("sessionId", "customer-1"));

        com.azure.messaging.servicebus.ServiceBusSessionReceiverClient sessions =
                new com.azure.messaging.servicebus.ServiceBusClientBuilder()
                        .connectionString(EmulatorSupport.connectionString())
                        .sessionReceiver()
                        .queueName("send-session")
                        .buildClient();
        try (sessions;
                com.azure.messaging.servicebus.ServiceBusReceiverClient receiver =
                        sessions.acceptSession("customer-1")) {
            List<ServiceBusReceivedMessage> received =
                    receiver.receiveMessages(1, Duration.ofSeconds(20)).stream().toList();
            assertThat(received).singleElement().satisfies(m -> {
                assertThat(m.getBody().toString()).isEqualTo("in-session");
                assertThat(m.getSessionId()).isEqualTo("customer-1");
            });
        }
    }

    /**
     * Several after-commit sends of one transaction to one session arrive in the order the process sent them (each is
     * handed to Service Bus after the previous one was confirmed).
     */
    @Test
    @Deployment(resources = "bpmn/servicebus-send-sequence.bpmn")
    void theAfterCommitSendsOfOneTransactionKeepTheirOrderInTheSession() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send-sequence",
                        Variables.putValue("queue", "send-session-order")
                                .putValue("sessionId", "order-77")
                                .putValue("count", 8));

        com.azure.messaging.servicebus.ServiceBusSessionReceiverClient sessions =
                new com.azure.messaging.servicebus.ServiceBusClientBuilder()
                        .connectionString(EmulatorSupport.connectionString())
                        .sessionReceiver()
                        .queueName("send-session-order")
                        .buildClient();
        List<String> bodies = new java.util.ArrayList<>();
        try (sessions;
                com.azure.messaging.servicebus.ServiceBusReceiverClient receiver = sessions.acceptSession("order-77")) {
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (bodies.size() < 8 && System.nanoTime() < deadline) {
                for (ServiceBusReceivedMessage m : receiver.receiveMessages(8 - bodies.size(), Duration.ofSeconds(3))) {
                    receiver.complete(m);
                    bodies.add(m.getBody().toString());
                }
            }
        }
        assertThat(bodies).containsExactly("m-0", "m-1", "m-2", "m-3", "m-4", "m-5", "m-6", "m-7");
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-then-fail.bpmn")
    void nothingIsSentWhenTheTransactionRollsBack() {
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "servicebus-send-then-fail",
                        Variables.putValue("queue", "send-rollback").putValue("payload", "never")))
                .hasMessageContaining("boom");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(EmulatorSupport.queueStaysEmpty("send-rollback", Duration.ofSeconds(4)))
                .isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-immediate.bpmn")
    void immediateModeConfirmsAndReturnsTheMessageId() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send-immediate",
                        Variables.putValue("queue", "send-immediate").putValue("payload", "now"));

        ServiceBusReceivedMessage message = EmulatorSupport.receiveFromQueue(
                        "send-immediate", 1, Duration.ofSeconds(30))
                .get(0);
        assertThat(message.getBody().toString()).isEqualTo("now");
        assertThat(historic(instance, "sentId")).isEqualTo(message.getMessageId());
        assertThat(historic(instance, "sentConfirmed")).isEqualTo(true);
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-class-delegate.bpmn")
    void delegateByClassNameFindsTheConnectionsThroughTheEngineAndWritesTheMessageId() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send-class-delegate",
                        Variables.putValue("queue", "send-delegate")
                                .putValue("payload", "hello")
                                .putValue("deliveryMode", "IMMEDIATE"));

        List<ServiceBusReceivedMessage> messages =
                EmulatorSupport.receiveFromQueue("send-delegate", 1, Duration.ofSeconds(30));
        assertThat(messages).singleElement().satisfies(message -> {
            assertThat(message.getBody().toString()).isEqualTo("hello");
            assertThat(historic(instance, "serviceBusMessageId")).isEqualTo(message.getMessageId());
        });
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send.bpmn")
    void invalidParametersFailTheProcessStepBeforeAnythingIsSent() {
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(
                        () -> runtime.startProcessInstanceByKey("servicebus-send", Variables.putValue("payload", "x")))
                .hasMessageContaining("exactly one of the parameters 'queue' and 'topic'");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "servicebus-send",
                        Variables.putValue("queue", "q").putValue("topic", "t").putValue("payload", "x")))
                .hasMessageContaining("exactly one of the parameters 'queue' and 'topic'");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "servicebus-send",
                        Variables.putValue("queue", "send-props")
                                .putValue("payload", "x")
                                .putValue("timeToLive", "soon")))
                .hasMessageContaining("ISO-8601 duration")
                .hasMessageNotContaining("soon");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "servicebus-send",
                        Variables.putValue("queue", "send-props")
                                .putValue("payload", "x")
                                .putValue("messageId", "m".repeat(129))))
                .hasMessageContaining("messageId is longer than 128");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(EmulatorSupport.queueStaysEmpty("send-props", Duration.ofSeconds(3)))
                .isTrue();
    }

    @Test
    void aBodyLargerThanTheConnectionAllowsFailsTheProcessStep() {
        AzureConnectionConfig small = EmulatorSupport.connectionConfig();
        small.setMaxBodyBytes(10);
        try (AzureConnectionRegistry registry = new AzureConnectionRegistry(
                Map.of("small", small),
                null,
                io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler.logging())) {
            var connection = registry.connection("small");
            var message = new io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage(
                    AzureConnection.Destination.queue("send-props"),
                    "i",
                    "01234567890",
                    Map.of(),
                    null,
                    null,
                    null,
                    null,
                    null);
            assertThatThrownBy(() -> registry.sender().sendNow(connection, message))
                    .hasMessageContaining("the body has 11 bytes, the limit of connection 'small' is 10");
        }
    }

    /** The limit counts bytes, not characters, and a body of exactly the limit is sent. */
    @Test
    void aBodyOfExactlyTheLimitIsSentAndOneByteMoreFailsEvenWithFewerCharacters() {
        AzureConnectionConfig small = EmulatorSupport.connectionConfig();
        small.setMaxBodyBytes(10);
        try (AzureConnectionRegistry registry = new AzureConnectionRegistry(
                Map.of("small", small),
                null,
                io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler.logging())) {
            var connection = registry.connection("small");
            registry.sender().sendNow(connection, bodyMessage("send-body-limit", "0123456789"));
            // 6 characters, 12 bytes in UTF-8
            assertThatThrownBy(() ->
                            registry.sender().sendNow(connection, bodyMessage("send-body-limit", "\u00e9".repeat(6))))
                    .hasMessageContaining("the body has 12 bytes, the limit of connection 'small' is 10");
        }
        List<ServiceBusReceivedMessage> received =
                EmulatorSupport.receiveFromQueue("send-body-limit", 2, Duration.ofSeconds(10));
        assertThat(received)
                .singleElement()
                .satisfies(m -> assertThat(m.getBody().toString()).isEqualTo("0123456789"));
    }

    private static io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage bodyMessage(
            String queue, String body) {
        return new io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage(
                AzureConnection.Destination.queue(queue), "i", body, Map.of(), null, null, null, null, null);
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send.bpmn")
    void anUnknownEntityIsReportedAsAFailedImmediateSend() {
        try (AzureConnectionRegistry registry = new AzureConnectionRegistry(
                Map.of("c", EmulatorSupport.connectionConfig()),
                null,
                io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler.logging())) {
            var connection = registry.connection("c");
            var message = new io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage(
                    AzureConnection.Destination.queue("does-not-exist"),
                    "i",
                    "x",
                    Map.of(),
                    null,
                    null,
                    null,
                    null,
                    null);
            assertThatThrownBy(() -> registry.sender().sendNow(connection, message))
                    .isInstanceOf(
                            io.github.kthoms.operaton.connector.azureservicebus.outbound.AzureDeliveryException.class)
                    .hasMessageContaining("queue 'does-not-exist'")
                    .hasMessageContaining("Service Bus error");
        }
    }
}
