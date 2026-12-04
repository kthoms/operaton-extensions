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
package io.github.kthoms.operaton.connector.jms.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.jms.ArtemisBroker;
import io.github.kthoms.operaton.connector.jms.ArtemisBroker.Received;
import io.github.kthoms.operaton.connector.jms.EngineSupport;
import io.github.kthoms.operaton.connector.jms.JmsConnectorPlugin;
import jakarta.jms.JMSContext;
import jakarta.jms.MapMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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

    static final JmsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private JmsProcessConsumer consumer;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private JmsProcessConsumer start(JmsSubscription subscription) {
        consumer = JmsProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private JmsSubscription.Builder startOrders(String name, String queue) {
        return JmsSubscription.builder(name)
                .queue(queue)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name")
                .variable("trace", "property:traceparent?")
                .variable("destination", "destination")
                .variable("deliveryCount", "deliveryCount")
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(400));
    }

    private void awaitInstance(String businessKey) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey(businessKey)
                                .count())
                        .isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessWithMappedBusinessKeyAndVariablesAndIsCommitted() {
        String queue = ArtemisBroker.unique("start");
        start(startOrders("start", queue).build());

        ArtemisBroker.send(
                queue,
                "{\"orderId\":\"o-1\",\"amount\":250,\"customer\":{\"name\":\"alice\"}}",
                Map.of("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

        awaitInstance("o-1");
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        Map<String, Object> variables = engine.getRuntimeService().getVariables(instance.getId());
        assertThat(variables)
                .containsEntry("amount", 250L)
                .containsEntry("customer", "alice")
                .containsEntry("destination", queue)
                .containsEntry("deliveryCount", 1L)
                .containsEntry("trace", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        consumer.close();
        assertThat(ArtemisBroker.read(queue, Duration.ofMillis(500))).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void mapMessageBodyIsMappedAsAJsonObject() throws Exception {
        String queue = ArtemisBroker.unique("map");
        start(startOrders("map", queue).build());
        try (JMSContext context = ArtemisBroker.factory().createContext()) {
            MapMessage message = context.createMapMessage();
            message.setString("orderId", "o-map");
            message.setInt("amount", 7);
            message.setString("name", "ignored");
            context.createProducer().send(context.createQueue(queue), message);
        }
        // $.customer.name is missing in the map message: poison, not a process
        List<Received> dead = ArtemisBroker.read(queue + ".dlq", Duration.ofSeconds(5));
        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).message()).isInstanceOf(MapMessage.class);
        assertThat(((MapMessage) dead.get(0).message()).getString("orderId")).isEqualTo("o-map");
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_REASON)).contains("yields no value");
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageCorrelatesWithBusinessKeyAndCorrelationKeys() {
        String queue = ArtemisBroker.unique("correlate");
        start(JmsSubscription.builder("correlate")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .correlationKey("customer", "$.customer")
                .variable("paid", "$.amount")
                .build());
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "o-9", Variables.putValue("customer", "alice"));

        ArtemisBroker.send(queue, "{\"orderId\":\"o-9\",\"customer\":\"alice\",\"amount\":12}");

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageIsNotCommittedWhileTheEngineCallFailsAndIsRedeliveredOnShutdown() {
        String queue = ArtemisBroker.unique("nocommit");
        // nobody waits for the message, so the engine call fails on every attempt
        start(JmsSubscription.builder("nocommit")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(1000)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .build());

        ArtemisBroker.send(queue, "{\"orderId\":\"nobody\"}");

        // delivered to the consumer, not committed: not waiting in the queue, not dead-lettered
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(ArtemisBroker.ready(queue)).isZero());
        // and it stays that way: neither back in the queue nor dead-lettered
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(ArtemisBroker.ready(queue)).isZero();
            assertThat(ArtemisBroker.ready(queue + ".dlq")).isZero();
        });

        consumer.close();

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(ArtemisBroker.ready(queue)).isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void retryWithBackoffSucceedsOnceTheProcessIsWaiting() {
        String queue = ArtemisBroker.unique("retry");
        start(JmsSubscription.builder("retry")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(50)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .build());
        ArtemisBroker.send(queue, "{\"orderId\":\"late\"}");
        // the first attempt failed: the message was delivered to the consumer (not waiting in the queue any more)
        // and no process waits for it yet
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(ArtemisBroker.ready(queue)).isZero());
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();

        ProcessInstance waiting = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "late");

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        assertThat(ArtemisBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void exhaustedRetriesDeadLetterTheMessageWithTheReasonAndConsumeTheOriginal() {
        String queue = ArtemisBroker.unique("exhaust");
        String dlq = ArtemisBroker.unique("exhaust-dlq");
        start(JmsSubscription.builder("exhaust")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(2)
                .initialBackoff(Duration.ofMillis(50))
                .maxBackoff(Duration.ofMillis(100))
                .deadLetterQueue(dlq)
                .build());

        ArtemisBroker.send(queue, "{\"orderId\":\"nobody\"}", Map.of("keep", "me"));

        List<Received> dead = ArtemisBroker.read(dlq, Duration.ofSeconds(10));
        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).body()).isEqualTo("{\"orderId\":\"nobody\"}");
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_REASON)).contains("failed 2 times");
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_SUBSCRIPTION)).isEqualTo("exhaust");
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_ORIGINAL_DESTINATION))
                .isEqualTo(queue);
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_ORIGINAL_MESSAGE_ID))
                .startsWith("ID:");
        assertThat(dead.get(0).property("keep")).isEqualTo("me");
        assertThat(ArtemisBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessagesAreDeadLetteredImmediatelyAndTheStreamGoesOn() {
        String queue = ArtemisBroker.unique("poison");
        String dlq = ArtemisBroker.unique("poison-dlq");
        start(startOrders("poison", queue).deadLetterQueue(dlq).build());

        ArtemisBroker.send(queue, "this is not json");
        ArtemisBroker.send(queue, "{\"amount\":1}");
        ArtemisBroker.send(queue, "{\"orderId\":\"after\",\"amount\":2,\"customer\":{\"name\":\"bob\"}}");

        List<Received> dead = ArtemisBroker.read(dlq, Duration.ofSeconds(5));
        assertThat(dead).extracting(Received::body).containsExactly("this is not json", "{\"amount\":1}");
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_REASON)).contains("not valid JSON");
        assertThat(dead.get(1).property(JmsProcessConsumer.DLT_REASON)).contains("yields no value");
        awaitInstance("after");
        assertThat(ArtemisBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void bytesBodyThatIsNotUtf8IsDeadLetteredAsBytes() throws Exception {
        String queue = ArtemisBroker.unique("binary");
        String dlq = ArtemisBroker.unique("binary-dlq");
        start(startOrders("binary", queue).deadLetterQueue(dlq).build());
        try (JMSContext context = ArtemisBroker.factory().createContext()) {
            var message = context.createBytesMessage();
            message.writeBytes(new byte[] {(byte) 0xff, (byte) 0xfe, 0x01});
            context.createProducer().send(context.createQueue(queue), message);
        }

        List<Received> dead = ArtemisBroker.read(dlq, Duration.ofSeconds(5));

        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).message()).isInstanceOf(jakarta.jms.BytesMessage.class);
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_REASON)).contains("not valid UTF-8");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void rejectModeRollsBackSoTheBrokerRedeliversAndThenDeadLettersItItself() {
        String queue = ArtemisBroker.unique("reject");
        start(startOrders("reject", queue).onPoison(PoisonHandling.REJECT).build());

        ArtemisBroker.send(queue, "reject me " + queue);

        // never copied by the connector; Artemis moves it to its own dead-letter queue "DLQ" after
        // max-delivery-attempts (default 10) rollbacks
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(ArtemisBroker.read("DLQ", Duration.ofMillis(300)))
                        .extracting(Received::body)
                        .contains("reject me " + queue));
        assertThat(ArtemisBroker.ready(queue + ".dlq")).isZero();
        assertThat(ArtemisBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void durableTopicSubscriptionKeepsMessagesWhileTheConsumerIsDown() {
        String topic = ArtemisBroker.unique("topic");
        JmsSubscription subscription = JmsSubscription.builder("durable")
                .topic(topic, "orders-sub")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .build();
        start(subscription).close();

        try (JMSContext context = ArtemisBroker.factory().createContext()) {
            context.createProducer().send(context.createTopic(topic), "{\"orderId\":\"while-down\"}");
        }
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        start(subscription);

        awaitInstance("while-down");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void concurrentConsumersShareOneTopicSubscription() {
        String topic = ArtemisBroker.unique("shared");
        start(JmsSubscription.builder("shared")
                .topic(topic, "shared-sub")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .concurrency(3)
                .build());

        try (JMSContext context = ArtemisBroker.factory().createContext()) {
            for (int i = 0; i < 10; i++) {
                context.createProducer().send(context.createTopic(topic), "{\"orderId\":\"t-" + i + "\"}");
            }
        }

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .count())
                        .isEqualTo(10));
        // once per subscription, not once per consumer
        await().during(Duration.ofSeconds(1))
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .count())
                        .isEqualTo(10));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void selectorLimitsTheConsumedMessages() {
        String queue = ArtemisBroker.unique("selector");
        start(JmsSubscription.builder("selector")
                .queue(queue)
                .selector("region = 'EU'")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .build());

        ArtemisBroker.send(queue, "{\"orderId\":\"us\"}", Map.of("region", "US"));
        ArtemisBroker.send(queue, "{\"orderId\":\"eu\"}", Map.of("region", "EU"));

        awaitInstance("eu");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(1);
        assertThat(ArtemisBroker.ready(queue)).isEqualTo(1);
    }

    @Test
    void invalidSelectorFailsTheStartLoudly() {
        JmsProcessConsumer invalid = JmsProcessConsumer.create(
                JmsSubscription.builder("invalid")
                        .queue(ArtemisBroker.unique("invalid"))
                        .selector("this is ((( not a selector")
                        .startProcess("wait-task")
                        .build(),
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(1));

        assertThatThrownBy(invalid::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot consume queue");
        assertThat(invalid.isRunning()).isFalse();
    }

    @Test
    @Deployment(resources = "bpmn/blocking-task.bpmn")
    void shutdownWaitsForTheMessageInProgressAndCommitsIt() throws Exception {
        BlockingDelegate.reset();
        String queue = ArtemisBroker.unique("shutdown");
        start(JmsSubscription.builder("shutdown")
                .queue(queue)
                .startProcess("blocking-task")
                .build());
        ArtemisBroker.send(queue, "first");
        ArtemisBroker.send(queue, "second");
        assertThat(BlockingDelegate.entered.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> closing = CompletableFuture.runAsync(consumer::close);
        await().during(Duration.ofMillis(500))
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(closing).isNotDone());
        BlockingDelegate.release.countDown();
        closing.get(10, TimeUnit.SECONDS);

        // the first message was processed and committed; the second one was not started and stays in the queue
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("blocking-task")
                        .finished()
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(ArtemisBroker.ready(queue)).isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void jsonErrorTextNeverQuotesTheBodyInTheDeadLetterReason() {
        String queue = ArtemisBroker.unique("secret");
        String dlq = ArtemisBroker.unique("secret-dlq");
        start(startOrders("secret", queue).deadLetterQueue(dlq).build());

        ArtemisBroker.send(queue, "s3cr3t-token-4711 {not json");

        List<Received> dead = ArtemisBroker.read(dlq, Duration.ofSeconds(5));
        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).property(JmsProcessConsumer.DLT_REASON))
                .contains("not valid JSON")
                .contains("JsonParseException at line 1, column ")
                .doesNotContain("s3cr3t")
                .doesNotContain("4711");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void objectMessageIsNeverDeserializedNorCopiedAndStaysOnTheBroker() throws Exception {
        NeverDeserialized.reset();
        String queue = ArtemisBroker.unique("object");
        start(startOrders("object", queue)
                .initialBackoff(Duration.ofMillis(300))
                .build());
        try (JMSContext context = ArtemisBroker.factory().createContext()) {
            context.createProducer()
                    .send(context.createQueue(queue), context.createObjectMessage(new NeverDeserialized()));
        }

        // delivered to the consumer (no longer ready in the queue) and rolled back, not consumed
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(ArtemisBroker.ready(queue)).isZero());
        consumer.close();

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(ArtemisBroker.ready(queue)).isEqualTo(1));
        assertThat(ArtemisBroker.ready(queue + ".dlq")).isZero();
        assertThat(NeverDeserialized.deserialized).isFalse();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void bodyOverMaxBodyBytesIsPoisonAndIsNeitherReadNorCopied() throws Exception {
        String queue = ArtemisBroker.unique("big");
        start(startOrders("big", queue)
                .maxBodyBytes(20)
                .initialBackoff(Duration.ofMillis(50))
                .maxBackoff(Duration.ofMillis(100))
                .build());
        try (JMSContext context = ArtemisBroker.factory().createContext()) {
            var message = context.createBytesMessage();
            message.writeBytes(
                    ("{\"orderId\":\"" + "x".repeat(40) + "\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            context.createProducer().send(context.createQueue(queue), message);
        }

        // never copied to <queue>.dlq; rolled back until the broker's own limit moves it to "DLQ"
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(ArtemisBroker.read("DLQ", Duration.ofMillis(300)))
                        .extracting(Received::body)
                        .anyMatch(body -> body != null && body.contains("xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx")));
        assertThat(ArtemisBroker.ready(queue + ".dlq")).isZero();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }
}
