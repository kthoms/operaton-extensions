/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.amqp.AmqpConnectorPlugin;
import io.github.kthoms.operaton.connector.amqp.EngineSupport;
import io.github.kthoms.operaton.connector.amqp.RabbitBroker;
import io.github.kthoms.operaton.connector.amqp.RabbitBroker.Received;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The inbound side against an embedded engine and a real broker. */
class InboundTest {

    static final AmqpConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private AmqpProcessConsumer consumer;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    private static void pause(Duration duration) {
        await().pollDelay(duration).atMost(duration.plusSeconds(5)).until(() -> true);
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private AmqpProcessConsumer start(AmqpSubscription subscription) {
        consumer = AmqpProcessConsumer.create(
                subscription,
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private AmqpSubscription.Builder startOrders(String name, String queue) {
        return AmqpSubscription.builder(name)
                .queue(queue)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name")
                .variable("trace", "header:traceparent?")
                .variable("routingKey", "routingKey")
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(400));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessWithMappedBusinessKeyAndVariablesAndIsAcknowledged() {
        String queue = RabbitBroker.queue("start");
        start(startOrders("start", queue).build());

        RabbitBroker.publish(
                "",
                queue,
                "{\"orderId\":\"o-1\",\"amount\":250,\"customer\":{\"name\":\"alice\"}}",
                Map.of("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("o-1")
                                .count())
                        .isEqualTo(1));
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        Map<String, Object> variables = engine.getRuntimeService().getVariables(instance.getId());
        assertThat(variables)
                .containsEntry("amount", 250L)
                .containsEntry("customer", "alice")
                .containsEntry("routingKey", queue)
                .containsEntry("trace", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RabbitBroker.ready(queue)).isZero());
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageCorrelatesWithBusinessKeyAndCorrelationKeys() {
        String queue = RabbitBroker.queue("correlate");
        start(AmqpSubscription.builder("correlate")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .correlationKey("customer", "$.customer")
                .variable("paid", "$.amount")
                .build());
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "o-9", Variables.putValue("customer", "alice"));

        RabbitBroker.publishToQueue(queue, "{\"orderId\":\"o-9\",\"customer\":\"alice\",\"amount\":12}");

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
    void messageIsNotAcknowledgedWhileTheEngineCallFailsAndIsRequeuedOnShutdown() {
        String queue = RabbitBroker.queue("noack");
        // nobody waits for the message, so the engine call fails on every attempt
        start(AmqpSubscription.builder("noack")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(1000)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .build());

        RabbitBroker.publishToQueue(queue, "{\"orderId\":\"nobody\"}");

        // delivered to the consumer, not acknowledged: not ready, not dead-lettered
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RabbitBroker.ready(queue)).isZero());
        pause(Duration.ofSeconds(1));
        assertThat(RabbitBroker.ready(queue)).isZero();

        consumer.close();

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RabbitBroker.ready(queue)).isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void retryWithBackoffSucceedsOnceTheProcessIsWaiting() {
        String queue = RabbitBroker.queue("retry");
        start(AmqpSubscription.builder("retry")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(50)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .build());
        RabbitBroker.publishToQueue(queue, "{\"orderId\":\"late\"}");
        pause(Duration.ofMillis(500));

        ProcessInstance waiting = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "late");

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        assertThat(RabbitBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void exhaustedRetriesDeadLetterTheMessageWithTheReasonAndAcknowledgeTheOriginal() {
        String queue = RabbitBroker.queue("exhaust");
        String dlq = RabbitBroker.queue("exhaust-dlq");
        start(AmqpSubscription.builder("exhaust")
                .queue(queue)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(2)
                .initialBackoff(Duration.ofMillis(50))
                .maxBackoff(Duration.ofMillis(100))
                .deadLetterRoutingKey(dlq)
                .build());

        RabbitBroker.publish("", queue, "{\"orderId\":\"nobody\"}", Map.of("x-keep", "me"));

        List<Received> dead = RabbitBroker.read(dlq, Duration.ofSeconds(10));
        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).body()).isEqualTo("{\"orderId\":\"nobody\"}");
        assertThat(dead.get(0).header(AmqpProcessConsumer.DLT_REASON)).contains("failed 2 times");
        assertThat(dead.get(0).header(AmqpProcessConsumer.DLT_SUBSCRIPTION)).isEqualTo("exhaust");
        assertThat(dead.get(0).header(AmqpProcessConsumer.DLT_ORIGINAL_QUEUE)).isEqualTo(queue);
        assertThat(dead.get(0).header("x-keep")).isEqualTo("me");
        assertThat(RabbitBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessagesAreDeadLetteredImmediately() {
        String queue = RabbitBroker.queue("poison");
        String dlq = RabbitBroker.queue("poison-dlq");
        start(startOrders("poison", queue).deadLetterRoutingKey(dlq).build());

        assertParserWouldQuote("{\"secret\": hunter2}");
        RabbitBroker.publishToQueue(queue, "{\"secret\": hunter2}");
        RabbitBroker.publishToQueue(queue, "{\"amount\":1}");
        RabbitBroker.publish("", queue, "{\"orderId\":\"after\",\"amount\":2,\"customer\":{\"name\":\"bob\"}}", null);

        List<Received> dead = RabbitBroker.read(dlq, Duration.ofSeconds(5));
        assertThat(dead).extracting(Received::body).containsExactly("{\"secret\": hunter2}", "{\"amount\":1}");
        assertThat(dead.get(0).header(AmqpProcessConsumer.DLT_REASON))
                .contains("not valid JSON")
                .contains("JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
        assertThat(dead.get(1).header(AmqpProcessConsumer.DLT_REASON)).contains("yields no value");
        // the stream goes on after poison messages
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("after")
                                .count())
                        .isEqualTo(1));
        assertThat(RabbitBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void rejectModeRejectsWithoutRequeueSoTheBrokerDeadLetters() {
        String dlq = RabbitBroker.queue("reject-dlq");
        String queue =
                RabbitBroker.queue("reject", Map.of("x-dead-letter-exchange", "", "x-dead-letter-routing-key", dlq));
        start(startOrders("reject", queue).onPoison(PoisonHandling.REJECT).build());

        RabbitBroker.publishToQueue(queue, "not json");

        List<Received> dead = RabbitBroker.read(dlq, Duration.ofSeconds(10));
        assertThat(dead).hasSize(1);
        assertThat(dead.get(0).body()).isEqualTo("not json");
        assertThat(dead.get(0).properties().getHeaders()).containsKey("x-death");
        assertThat(RabbitBroker.ready(queue)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void queueAndBindingsAreDeclaredWhenRequested() {
        String exchange = RabbitBroker.unique("decl-x");
        String queue = RabbitBroker.unique("decl-q");
        start(startOrders("declare", queue)
                .declareQueue(true)
                .bind(exchange, "order.*", "topic")
                .build());

        RabbitBroker.publish(
                exchange,
                "order.placed",
                "{\"orderId\":\"declared\",\"amount\":1,\"customer\":{\"name\":\"c\"}}",
                null);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("declared")
                                .count())
                        .isEqualTo(1));
        // the dead-letter queue of a declared queue exists, too
        assertThat(RabbitBroker.ready(queue + ".dlq")).isZero();
    }

    @Test
    void missingQueueFailsTheStartLoudly() {
        String queue = RabbitBroker.unique("missing");
        AmqpProcessConsumer missing = AmqpProcessConsumer.create(
                startOrders("missing", queue).build(),
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(1));

        assertThatThrownBy(missing::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot find or bind queue '" + queue + "'")
                .hasMessageContaining("NOT_FOUND");
        assertThat(missing.isRunning()).isFalse();
    }

    @Test
    @Deployment(resources = "bpmn/blocking-task.bpmn")
    void shutdownWaitsForTheMessageInProgressAndAcknowledgesIt() throws Exception {
        BlockingDelegate.reset();
        String queue = RabbitBroker.queue("shutdown");
        start(AmqpSubscription.builder("shutdown")
                .queue(queue)
                .startProcess("blocking-task")
                .prefetch(5)
                .build());
        RabbitBroker.publishToQueue(queue, "first");
        RabbitBroker.publishToQueue(queue, "second");
        assertThat(BlockingDelegate.entered.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> closing = CompletableFuture.runAsync(consumer::close);
        pause(Duration.ofMillis(500));
        assertThat(closing).isNotDone();
        BlockingDelegate.release.countDown();
        closing.get(10, TimeUnit.SECONDS);

        // the first message was processed and acknowledged; the prefetched second one is back in the queue
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("blocking-task")
                        .finished()
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RabbitBroker.ready(queue)).isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void consumingContinuesAfterTheConnectionWasLost() {
        String queue = RabbitBroker.queue("recover");
        start(startOrders("recover", queue).build());
        RabbitBroker.closeAllConnections();

        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> {
                    RabbitBroker.publish(
                            "",
                            queue,
                            "{\"orderId\":\"after-outage\",\"amount\":1,\"customer\":{\"name\":\"c\"}}",
                            null);
                    assertThat(engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .processInstanceBusinessKey("after-outage")
                                    .count())
                            .isPositive();
                });
    }

    /** Proves the test can fail: Jackson itself quotes the unquoted token in its message. */
    private static void assertParserWouldQuote(String body) {
        try {
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            throw new AssertionError("expected invalid JSON: " + body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            assertThat(e.getOriginalMessage()).contains("hunter2");
        }
    }
}
