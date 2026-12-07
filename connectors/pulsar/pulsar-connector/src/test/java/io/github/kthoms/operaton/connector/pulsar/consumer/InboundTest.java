/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.pulsar.EngineSupport;
import io.github.kthoms.operaton.connector.pulsar.PulsarBroker;
import io.github.kthoms.operaton.connector.pulsar.PulsarConnectorPlugin;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.pulsar.client.api.Message;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The inbound side against an embedded engine and a real broker. */
class InboundTest {

    static final PulsarBroker BROKER = PulsarBroker.start();

    static final PulsarConnectorPlugin PLUGIN = EngineSupport.plugin(BROKER.serviceUrl());

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private PulsarProcessConsumer consumer;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closeAll() {
        PLUGIN.close();
        BROKER.close();
    }

    private PulsarProcessConsumer start(InboundSubscription subscription) {
        consumer = PulsarProcessConsumer.create(
                subscription,
                PLUGIN.getSender().client(),
                engine.getRuntimeService(),
                PLUGIN.getSender(),
                Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private InboundSubscription.Builder startOrders(String name, String topic) {
        return InboundSubscription.builder(name)
                .topics(topic)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name")
                .variable("trace", "property:traceparent?")
                .variable("key", "key")
                .retryBackoff(Duration.ofMillis(200));
    }

    private static void awaitBacklog(String topic, String subscription, long expected) {
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(
                        () -> assertThat(BROKER.backlog(topic, subscription)).isEqualTo(expected));
    }

    private static long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessWithMappedBusinessKeyAndVariablesAndIsAcknowledged() {
        String topic = PulsarBroker.topic("start");
        InboundSubscription sub = startOrders("start", topic).build();
        start(sub);

        BROKER.send(
                topic,
                "kk",
                "{\"orderId\":\"o-1\",\"amount\":99,\"customer\":{\"name\":\"Ada\"}}",
                Map.of("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(instances("o-1")).isEqualTo(1));
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        Map<String, Object> vars = engine.getRuntimeService().getVariables(instance.getId());
        assertThat(vars)
                .containsEntry("amount", 99L)
                .containsEntry("customer", "Ada")
                .containsEntry("key", "kk")
                .containsEntry("trace", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        awaitBacklog(topic, sub.subscriptionName(), 0L);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageCorrelatesByBusinessKeyAndVariable() {
        String topic = PulsarBroker.topic("correlate");
        ProcessInstance target = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "pay-1", Variables.putValue("orderId", "A-9"));
        ProcessInstance other = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "pay-1", Variables.putValue("orderId", "B-9"));
        start(InboundSubscription.builder("correlate")
                .topics(topic)
                .correlateMessage("payment-received")
                .businessKey("key")
                .correlationKey("orderId", "$.orderId")
                .variable("paidAmount", "$.amount")
                .retryBackoff(Duration.ofMillis(200))
                .build());

        BROKER.send(topic, "pay-1", "{\"orderId\":\"A-9\",\"amount\":5}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(target.getId())
                                .count())
                        .isZero());
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(other.getId())
                        .count())
                .isEqualTo(1);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(target.getId())
                        .variableName("paidAmount")
                        .singleResult()
                        .getValue())
                .isEqualTo(5L);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageIsNotAcknowledgedWhileCorrelationFailsAndIsRedelivered() {
        String topic = PulsarBroker.topic("nocorr");
        InboundSubscription sub = InboundSubscription.builder("nocorr")
                .topics(topic)
                .correlateMessage("payment-received")
                .businessKey("key")
                .maxAttempts(0)
                .retryBackoff(Duration.ofMillis(200))
                .build();
        start(sub);
        BROKER.send(topic, "late-1", "{}");

        // no process waits for the message: the engine call fails again and again, the message stays unacknowledged
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(consumer.isRunning()).isTrue();
            assertThat(BROKER.backlog(topic, sub.subscriptionName())).isEqualTo(1L);
        });

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "late-1");
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .count())
                        .isZero());
        awaitBacklog(topic, sub.subscriptionName(), 0L);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessageIsDeadLetteredAndTheNextMessageIsProcessed() {
        String topic = PulsarBroker.topic("poison");
        String dlt = PulsarBroker.topic("poison-dlt");
        InboundSubscription sub =
                startOrders("poison", topic).deadLetterTopic(dlt).build();
        start(sub);

        BROKER.send(topic, "bad", "{\"secret\": hunter2}", Map.of("x-keep", "me"));
        BROKER.send(topic, "good", "{\"orderId\":\"o-2\",\"amount\":1,\"customer\":{\"name\":\"Bob\"}}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(instances("o-2")).isEqualTo(1));
        awaitBacklog(topic, sub.subscriptionName(), 0L);
        List<Message<byte[]>> dead = BROKER.read(dlt, Duration.ofSeconds(1));
        assertThat(dead).hasSize(1);
        Message<byte[]> message = dead.get(0);
        assertThat(message.getKey()).isEqualTo("bad");
        assertThat(PulsarBroker.text(message)).isEqualTo("{\"secret\": hunter2}");
        assertThat(message.getProperty("x-keep")).isEqualTo("me");
        assertThat(message.getProperty(PulsarProcessConsumer.DLT_REASON))
                .contains("not valid JSON")
                .contains("JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
        assertThat(message.getProperty(PulsarProcessConsumer.DLT_ORIGINAL_TOPIC))
                .isEqualTo(topic);
        assertThat(message.getProperty(PulsarProcessConsumer.DLT_SUBSCRIPTION)).isEqualTo("poison");
        assertThat(message.getProperty(PulsarProcessConsumer.DLT_ORIGINAL_MESSAGE_ID))
                .isNotBlank();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessageCanBeSkipped() {
        String topic = PulsarBroker.topic("skip");
        InboundSubscription sub =
                startOrders("skip", topic).onPoison(PoisonHandling.SKIP).build();
        start(sub);

        BROKER.send(topic, "bad", "{\"amount\":1}");

        awaitBacklog(topic, sub.subscriptionName(), 0L);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void messageThatKeepsFailingInTheEngineBecomesPoisonAfterMaxAttempts() {
        String topic = PulsarBroker.topic("maxattempts");
        String dlt = PulsarBroker.topic("maxattempts-dlt");
        InboundSubscription sub = InboundSubscription.builder("maxattempts")
                .topics(topic)
                .startProcess("does-not-exist")
                .deadLetterTopic(dlt)
                .maxAttempts(3)
                .retryBackoff(Duration.ofMillis(100))
                .build();
        start(sub);

        BROKER.send(topic, "k", "{}");

        awaitBacklog(topic, sub.subscriptionName(), 0L);
        List<Message<byte[]>> dead = BROKER.read(dlt, Duration.ofSeconds(1));
        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).getProperty(PulsarProcessConsumer.DLT_REASON))
                .contains("Exception")
                .doesNotContain("does-not-exist");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void keySharedSubscriptionWithTwoConsumersProcessesEveryMessageOnce() {
        String topic = PulsarBroker.topic("keyshared");
        InboundSubscription sub = startOrders("keyshared", topic)
                .kind(SubscriptionKind.KEY_SHARED)
                .concurrency(2)
                .build();
        start(sub);

        for (int i = 0; i < 6; i++) {
            BROKER.send(
                    topic,
                    "key-" + i,
                    "{\"orderId\":\"ks-%d\",\"amount\":1,\"customer\":{\"name\":\"C\"}}".formatted(i));
        }

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKeyLike("ks-%")
                                .count())
                        .isEqualTo(6));
        awaitBacklog(topic, sub.subscriptionName(), 0L);
        assertThat(consumer.failures()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void failoverSubscriptionProcessesMessages() {
        String topic = PulsarBroker.topic("failover");
        InboundSubscription sub = startOrders("failover", topic)
                .kind(SubscriptionKind.FAILOVER)
                .initialPosition(InitialPosition.LATEST)
                .build();
        start(sub);

        BROKER.send(topic, "fo-key", "{\"orderId\":\"fo-1\",\"amount\":1,\"customer\":{\"name\":\"C\"}}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(instances("fo-1")).isEqualTo(1));
        awaitBacklog(topic, sub.subscriptionName(), 0L);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void gracefulShutdownAcknowledgesProcessedMessagesAndStopsTheThreads() {
        String topic = PulsarBroker.topic("shutdown");
        InboundSubscription sub = startOrders("shutdown", topic).build();
        start(sub);
        BROKER.send(topic, "k", "{\"orderId\":\"o-3\",\"amount\":1,\"customer\":{\"name\":\"C\"}}");
        await().atMost(Duration.ofSeconds(30)).until(() -> instances("o-3") == 1);

        consumer.close();

        assertThat(consumer.isRunning()).isFalse();
        assertThat(consumer.failures()).isEmpty();
        awaitBacklog(topic, sub.subscriptionName(), 0L);
    }

    @Test
    void payloadThatIsNotUtf8IsDeadLetteredWithItsOriginalBytes() {
        String topic = PulsarBroker.topic("binary");
        String dlt = PulsarBroker.topic("binary-dlt");
        InboundSubscription sub =
                startOrders("binary", topic).deadLetterTopic(dlt).build();
        start(sub);
        byte[] binary = {(byte) 0xff, (byte) 0xfe, 0x00, (byte) 0xc3, 0x28};

        BROKER.sendBytes(topic, "bin", binary);

        awaitBacklog(topic, sub.subscriptionName(), 0L);
        List<Message<byte[]>> dead = BROKER.read(dlt, Duration.ofSeconds(1));
        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).getData()).isEqualTo(binary);
        assertThat(dead.get(0).getProperty(PulsarProcessConsumer.DLT_REASON))
                .startsWith("DecodingException")
                .contains("not valid UTF-8");
    }

    @Test
    void messageStaysUnacknowledgedWhenTheDeadLetterPublishFails() throws Exception {
        String topic = PulsarBroker.topic("dltdown");
        InboundSubscription sub = startOrders("dltdown", topic).build();
        PulsarMessageSender unreachable = PulsarMessageSender.create(
                "pulsar://localhost:1",
                null,
                Map.of("operationTimeoutMs", "300"),
                Map.of(),
                Duration.ofSeconds(1),
                DeliveryFailureHandler.logging());
        try {
            consumer = PulsarProcessConsumer.create(
                    sub, PLUGIN.getSender().client(), engine.getRuntimeService(), unreachable, Duration.ofSeconds(10));
            consumer.start();

            BROKER.send(topic, "bad", "not json");

            await().pollDelay(Duration.ofSeconds(4))
                    .atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> {
                        assertThat(BROKER.backlog(topic, sub.subscriptionName()))
                                .isEqualTo(1L);
                        assertThat(consumer.isHealthy()).isTrue();
                        assertThat(consumer.failures()).isEmpty();
                    });
        } finally {
            consumer.close();
            unreachable.close();
        }
    }

    @Test
    void failedWorkerIsVisibleThroughFailuresAndHealth() throws Exception {
        String topic = PulsarBroker.topic("workerdown");
        InboundSubscription sub = startOrders("workerdown", topic).build();
        org.apache.pulsar.client.api.PulsarClient own = org.apache.pulsar.client.api.PulsarClient.builder()
                .serviceUrl(BROKER.serviceUrl())
                .build();
        consumer = PulsarProcessConsumer.create(
                sub, own, engine.getRuntimeService(), PLUGIN.getSender(), Duration.ofSeconds(10));
        consumer.start();
        assertThat(consumer.isHealthy()).isTrue();

        own.close();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(consumer.failures()).isNotEmpty();
            assertThat(consumer.isHealthy()).isFalse();
            assertThat(consumer.isRunning())
                    .as("the worker keeps trying to recover")
                    .isTrue();
        });
    }

    @Test
    void consumerLifecycleIsValidated() {
        InboundSubscription sub =
                startOrders("lifecycle", PulsarBroker.topic("lifecycle")).build();

        assertThatThrownBy(() -> PulsarProcessConsumer.create(
                        sub, PLUGIN.getSender().client(), engine.getRuntimeService(), null, Duration.ofSeconds(1)))
                .hasMessageContaining("needs a sender");

        start(sub);
        assertThatThrownBy(consumer::start).isInstanceOf(IllegalStateException.class);
        consumer.close();
        consumer.close();
        assertThat(consumer.isHealthy()).isFalse();
        assertThatThrownBy(consumer::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failoverSubscriptionDeadLettersAfterMaxAttemptsOfNegativeAcknowledgements() {
        String topic = PulsarBroker.topic("failovermax");
        String dlt = PulsarBroker.topic("failovermax-dlt");
        InboundSubscription sub = InboundSubscription.builder("failovermax")
                .topics(topic)
                .startProcess("does-not-exist")
                .kind(SubscriptionKind.FAILOVER)
                .deadLetterTopic(dlt)
                .maxAttempts(3)
                .retryBackoff(Duration.ofMillis(100))
                .build();
        start(sub);

        BROKER.send(topic, "k", "{}");

        awaitBacklog(topic, sub.subscriptionName(), 0L);
        assertThat(BROKER.read(dlt, Duration.ofSeconds(1))).hasSize(1);
    }

    @Test
    void exclusiveSubscriptionRefusesASecondConsumerLoudly() {
        String topic = PulsarBroker.topic("exclusive");
        InboundSubscription sub = InboundSubscription.builder("exclusive")
                .topics(topic)
                .startProcess("wait-task")
                .kind(SubscriptionKind.EXCLUSIVE)
                .build();
        start(sub);

        PulsarProcessConsumer second = PulsarProcessConsumer.create(
                sub,
                PLUGIN.getSender().client(),
                engine.getRuntimeService(),
                PLUGIN.getSender(),
                Duration.ofSeconds(5));

        assertThatThrownBy(second::start).hasMessageContaining("cannot subscribe");
        assertThat(second.isRunning()).isFalse();
    }
}
