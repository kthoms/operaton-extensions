/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsConnectorPlugin;
import io.github.kthoms.operaton.connector.awssqssns.EngineSupport;
import io.github.kthoms.operaton.connector.awssqssns.LocalStackSupport;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** The inbound side against an embedded engine and a real SQS and SNS (LocalStack). */
class InboundTest {

    static final AwsSqsSnsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private SqsProcessConsumer consumer;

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

    private SqsProcessConsumer start(InboundSubscription subscription) {
        consumer = SqsProcessConsumer.create(
                subscription,
                PLUGIN.getRegistry().connection("aws"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private static InboundSubscription.Builder startOrders(String queue) {
        return InboundSubscription.builder("orders")
                .queue(queue)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name?")
                .variable("tenant", "attribute:tenant?")
                .variable("count", "receiveCount")
                .waitTime(Duration.ofSeconds(1))
                .retryBackoff(Duration.ofSeconds(1));
    }

    private static void send(String queueUrl, String body) {
        LocalStackSupport.sqs().sendMessage(b -> b.queueUrl(queueUrl).messageBody(body));
    }

    private static long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    private static MessageAttributeValue text(String value) {
        return MessageAttributeValue.builder()
                .dataType("String")
                .stringValue(value)
                .build();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessWithMappedValuesAndIsDeletedAfterwards() {
        String url = LocalStackSupport.createQueue("start");
        start(startOrders(url).build());

        LocalStackSupport.sqs()
                .sendMessage(b -> b.queueUrl(url)
                        .messageBody("{\"orderId\":\"o-1\",\"amount\":99,\"customer\":{\"name\":\"Ada\"}}")
                        .messageAttributes(Map.of("tenant", text("acme"))));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("o-1") == 1);
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("amount", 99L)
                .containsEntry("customer", "Ada")
                .containsEntry("tenant", "acme")
                .containsEntry("count", 1L);
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(LocalStackSupport.depth(url)).isZero());
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageCorrelatesByBusinessKeyAndVariable() {
        String url = LocalStackSupport.createQueue("correlate");
        RuntimeService runtime = engine.getRuntimeService();
        ProcessInstance target =
                runtime.startProcessInstanceByKey("wait-message", "pay-1", Variables.putValue("orderId", "A-9"));
        ProcessInstance other =
                runtime.startProcessInstanceByKey("wait-message", "pay-1", Variables.putValue("orderId", "B-9"));
        start(InboundSubscription.builder("correlate")
                .queue(url)
                .correlateMessage("payment-received")
                .businessKey("$.pay")
                .correlationKey("orderId", "$.orderId")
                .variable("paidAmount", "$.amount")
                .waitTime(Duration.ofSeconds(1))
                .build());

        send(url, "{\"pay\":\"pay-1\",\"orderId\":\"A-9\",\"amount\":5}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(runtime.createProcessInstanceQuery()
                                .processInstanceId(target.getId())
                                .count())
                        .isZero());
        assertThat(runtime.createProcessInstanceQuery()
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
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(LocalStackSupport.depth(url)).isZero());
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageIsKeptAndRedeliveredWhileCorrelationFailsThenDeletedOnSuccess() {
        String url = LocalStackSupport.createQueue("nocorr");
        start(InboundSubscription.builder("nocorr")
                .queue(url)
                .correlateMessage("payment-received")
                .businessKey("$.pay")
                .waitTime(Duration.ofSeconds(1))
                .retryBackoff(Duration.ofSeconds(1))
                .build());
        send(url, "{\"pay\":\"late-1\"}");

        // no process waits for the message: the engine call fails again and again and nothing is deleted
        await().pollDelay(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(consumer.isRunning()).isTrue();
            assertThat(LocalStackSupport.depth(url)).isEqualTo(1);
        });

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "late-1");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceId(instance.getId())
                            .count())
                    .isZero();
            assertThat(LocalStackSupport.depth(url)).isZero();
        });
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessageIsMovedToTheDeadLetterQueueAndTheNextOneIsProcessed() {
        String url = LocalStackSupport.createQueue("poison");
        String dlq = LocalStackSupport.createQueue("poison-dlq");
        start(startOrders(url).deadLetterQueue(LocalStackSupport.queueName(dlq)).build());

        assertParserWouldQuote("{\"secret\": hunter2}");
        LocalStackSupport.sqs()
                .sendMessage(b -> b.queueUrl(url)
                        .messageBody("{\"secret\": hunter2}")
                        .messageAttributes(Map.of("x-keep", text("me"))));
        send(url, "{\"orderId\":\"o-2\",\"amount\":1,\"customer\":{\"name\":\"Bob\"}}");

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("o-2") == 1);
        List<Message> dead = LocalStackSupport.drain(dlq, 1);
        assertThat(dead).hasSize(1);
        Message message = dead.get(0);
        assertThat(message.body()).isEqualTo("{\"secret\": hunter2}");
        assertThat(message.messageAttributes().get("x-keep").stringValue()).isEqualTo("me");
        assertThat(message.messageAttributes()
                        .get(SqsProcessConsumer.DLQ_REASON)
                        .stringValue())
                .contains("not valid JSON")
                .contains("JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
        assertThat(message.messageAttributes()
                        .get(SqsProcessConsumer.DLQ_SUBSCRIPTION)
                        .stringValue())
                .isEqualTo("orders");
        assertThat(message.messageAttributes()
                        .get(SqsProcessConsumer.DLQ_SOURCE_QUEUE)
                        .stringValue())
                .isEqualTo(url);
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(LocalStackSupport.depth(url)).isZero());
    }

    @Test
    void poisonMessageIsDeletedWhenNoDeadLetterQueueIsConfigured() {
        String url = LocalStackSupport.createQueue("delete");
        start(startOrders(url).build());

        send(url, "{\"amount\":1}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(LocalStackSupport.depth(url)).isZero());
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void messageThatKeepsFailingInTheEngineBecomesPoisonAfterMaxAttempts() {
        String url = LocalStackSupport.createQueue("maxattempts");
        String dlq = LocalStackSupport.createQueue("maxattempts-dlq");
        start(InboundSubscription.builder("maxattempts")
                .queue(url)
                .startProcess("does-not-exist")
                .deadLetterQueue(dlq)
                .maxAttempts(3)
                .retryBackoff(Duration.ofSeconds(1))
                .waitTime(Duration.ofSeconds(1))
                .build());

        send(url, "{}");

        List<Message> dead = LocalStackSupport.drain(dlq, 1);
        assertThat(dead.get(0)
                        .messageAttributes()
                        .get(SqsProcessConsumer.DLQ_REASON)
                        .stringValue())
                .contains("does-not-exist");
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(LocalStackSupport.depth(url)).isZero());
    }

    @Test
    void queuesRedrivePolicyMovesAMessageThatKeepsFailing() {
        String dlq = LocalStackSupport.createQueue("redrive-dlq");
        String url = LocalStackSupport.createQueue(
                "redrive",
                Map.of(
                        QueueAttributeName.REDRIVE_POLICY,
                        "{\"deadLetterTargetArn\":\"" + LocalStackSupport.queueArn(dlq)
                                + "\",\"maxReceiveCount\":\"2\"}"));
        start(InboundSubscription.builder("redrive")
                .queue(url)
                .startProcess("does-not-exist")
                .retryBackoff(Duration.ofSeconds(1))
                .waitTime(Duration.ofSeconds(1))
                .build());

        send(url, "{\"k\":1}");

        List<Message> dead = LocalStackSupport.drain(dlq, 1);
        assertThat(dead.get(0).body()).isEqualTo("{\"k\":1}");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void snsEnvelopeIsUnwrapped() {
        String topic = LocalStackSupport.createTopic("envelope");
        String wrapped = LocalStackSupport.createQueue("wrapped");
        LocalStackSupport.subscribe(topic, wrapped, false);
        start(InboundSubscription.builder("envelope")
                .queue(wrapped)
                .startProcess("wait-task")
                .envelope(MessageEnvelope.SNS)
                .businessKey("$.orderId")
                .variable("status", "attribute:status")
                .variable("topic", "sns:topicArn")
                .variable("subject", "sns:subject")
                .waitTime(Duration.ofSeconds(1))
                .build());

        LocalStackSupport.sns()
                .publish(b -> b.topicArn(topic)
                        .subject("Order placed")
                        .message("{\"orderId\":\"e-1\"}")
                        .messageAttributes(Map.of(
                                "status",
                                software.amazon.awssdk.services.sns.model.MessageAttributeValue.builder()
                                        .dataType("String")
                                        .stringValue("placed")
                                        .build())));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("e-1") == 1);
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("e-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("status", "placed")
                .containsEntry("topic", topic)
                .containsEntry("subject", "Order placed");
    }

    @Test
    void rawMessageWithSnsEnvelopeIsPoison() {
        String url = LocalStackSupport.createQueue("notsns");
        start(startOrders(url).envelope(MessageEnvelope.SNS).build());

        send(url, "{\"orderId\":\"x\"}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(LocalStackSupport.depth(url)).isZero());
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void fifoQueueKeepsTheOrderOfAGroup() {
        String url = LocalStackSupport.createFifoQueue("fifo-in");
        for (int i = 0; i < 6; i++) {
            int n = i;
            LocalStackSupport.sqs()
                    .sendMessage(b -> b.queueUrl(url)
                            .messageBody("{\"orderId\":\"f-" + n + "\",\"amount\":" + n + "}")
                            .messageGroupId("g"));
        }
        start(startOrders(url).maxMessages(3).build());

        await().atMost(Duration.ofSeconds(30))
                .until(() ->
                        engine.getRuntimeService().createProcessInstanceQuery().count() == 6);
        List<String> order = engine.getHistoryService().createHistoricProcessInstanceQuery().list().stream()
                .sorted(Comparator.comparing(h -> h.getStartTime()))
                .map(h -> h.getBusinessKey())
                .toList();
        assertThat(order).containsExactly("f-0", "f-1", "f-2", "f-3", "f-4", "f-5");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void concurrentPollersProcessEveryMessageOnce() {
        String url = LocalStackSupport.createQueue("concurrent");
        for (int i = 0; i < 30; i++) {
            send(url, "{\"orderId\":\"c-" + i + "\",\"amount\":1}");
        }
        start(startOrders(url).concurrency(3).build());

        await().atMost(Duration.ofSeconds(60))
                .until(() ->
                        engine.getRuntimeService().createProcessInstanceQuery().count() >= 30);
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(LocalStackSupport.depth(url)).isZero());
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(30);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void gracefulShutdownStopsThePollersAndLeavesLaterMessagesOnTheQueue() {
        String url = LocalStackSupport.createQueue("shutdown");
        start(startOrders(url).concurrency(2).build());
        send(url, "{\"orderId\":\"s-1\",\"amount\":1}");
        await().atMost(Duration.ofSeconds(30)).until(() -> instances("s-1") == 1);

        consumer.close();

        assertThat(consumer.isRunning()).isFalse();
        assertThat(consumer.failures()).isEmpty();
        send(url, "{\"orderId\":\"s-2\",\"amount\":1}");
        assertThat(LocalStackSupport.peek(url, Duration.ofSeconds(2)).stream()
                        .map(Message::messageId)
                        .distinct())
                .hasSize(1);
        assertThat(instances("s-2")).isZero();
    }

    @Test
    void queueThatDoesNotExistFailsTheStartLoudly() {
        SqsProcessConsumer missing = SqsProcessConsumer.create(
                startOrders("no-such-queue-at-all").build(),
                PLUGIN.getRegistry().connection("aws"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(5));

        assertThatThrownBy(missing::start).hasMessageContaining("Queue 'no-such-queue-at-all' does not exist");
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
