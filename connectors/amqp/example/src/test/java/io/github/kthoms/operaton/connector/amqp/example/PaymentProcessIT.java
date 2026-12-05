/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/** The payment process end to end: RabbitMQ in, process on PostgreSQL, RabbitMQ out. */
@SpringBootTest
@Testcontainers
class PaymentProcessIT {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4-management")
            .withAdminUser("operaton")
            .withAdminPassword("operaton");

    @DynamicPropertySource
    static void rabbitProperties(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.amqp.brokers.main.host", rabbit::getHost);
        registry.add("operaton.extensions.connector.amqp.brokers.main.port", rabbit::getAmqpPort);
    }

    @Autowired
    HistoryService historyService;

    @Autowired
    TaskService taskService;

    @Test
    void approvedPaymentIsCompletedAndTheEventIsPublishedAfterTheCommit() throws Exception {
        String paymentId = "p-" + UUID.randomUUID();
        publishRequest(
                paymentId,
                "{\"paymentId\":\"%s\",\"amount\":250,\"customer\":\"alice\"}".formatted(paymentId),
                TRACEPARENT);

        Task approval = awaitApprovalTask(paymentId);
        // the process waits for the approver: nothing has been published yet
        assertThat(readEvent("payment-events", paymentId, Duration.ofSeconds(1)))
                .isNull();

        taskService.complete(approval.getId(), Map.of("approved", true));

        Event event = awaitEvent(paymentId);
        assertThat(event.routingKey).isEqualTo("payment.completed");
        assertThat(event.body)
                .contains("\"paymentId\":\"%s\"".formatted(paymentId))
                .contains("\"status\":\"completed\"")
                .contains("\"transactionId\"");
        assertThat(event.properties.getContentType()).isEqualTo("application/json");
        assertThat(event.properties.getDeliveryMode()).isEqualTo(2);
        assertThat(event.header("operaton-business-key")).isEqualTo(paymentId);
        assertThat(event.header("traceparent")).isEqualTo(TRACEPARENT);
        assertThat(endedAt(paymentId)).isEqualTo("End_Completed");
    }

    @Test
    void rejectedPaymentPublishesTheRejection() throws Exception {
        String paymentId = "p-" + UUID.randomUUID();
        publishRequest(
                paymentId, "{\"paymentId\":\"%s\",\"amount\":9000,\"customer\":\"bob\"}".formatted(paymentId), null);

        taskService.complete(awaitApprovalTask(paymentId).getId(), Map.of("approved", false));

        Event event = awaitEvent(paymentId);
        assertThat(event.routingKey).isEqualTo("payment.rejected");
        assertThat(event.body).contains("\"status\":\"rejected\"").doesNotContain("transactionId");
        assertThat(endedAt(paymentId)).isEqualTo("End_Rejected");
    }

    @Test
    void requestThatIsNotAPaymentGoesToTheDeadLetterQueue() throws Exception {
        String marker = "bad-" + UUID.randomUUID();
        publishRequest(marker, "this is not json " + marker, null);

        Event dead = await().atMost(Duration.ofSeconds(30))
                .until(() -> readEvent("payment-requested.dlq", marker, Duration.ofMillis(500)), e -> e != null);

        assertThat(dead.body).isEqualTo("this is not json " + marker);
        assertThat(dead.header("x-dlt-reason")).contains("not valid JSON");
        assertThat(dead.header("x-dlt-original-queue")).isEqualTo("payment-requested");
    }

    private Task awaitApprovalTask(String paymentId) {
        return await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceBusinessKey(paymentId)
                                .taskCandidateGroup("approvers")
                                .singleResult(),
                        task -> task != null);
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

    private static Connection connect() throws Exception {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(rabbit.getHost());
        factory.setPort(rabbit.getAmqpPort());
        factory.setUsername("operaton");
        factory.setPassword("operaton");
        return factory.newConnection("it");
    }

    private static void publishRequest(String paymentId, String body, String traceparent) throws Exception {
        try (Connection connection = connect();
                Channel channel = connection.createChannel()) {
            channel.confirmSelect();
            AMQP.BasicProperties.Builder props =
                    new AMQP.BasicProperties.Builder().messageId(paymentId).deliveryMode(2);
            if (traceparent != null) {
                props.headers(Map.of("traceparent", traceparent));
            }
            channel.basicPublish("payments", "payment.requested", props.build(), body.getBytes(StandardCharsets.UTF_8));
            channel.waitForConfirmsOrDie(10_000);
        }
    }

    private record Event(String body, String routingKey, AMQP.BasicProperties properties) {
        String header(String name) {
            Object value = properties.getHeaders() == null
                    ? null
                    : properties.getHeaders().get(name);
            return value == null ? null : value.toString();
        }
    }

    private static Event awaitEvent(String paymentId) {
        return await().atMost(Duration.ofSeconds(30))
                .until(() -> readEvent("payment-events", paymentId, Duration.ofMillis(500)), e -> e != null);
    }

    /** Reads the queue for up to {@code wait} and returns the message whose body or message id mentions the id. */
    private static Event readEvent(String queue, String id, Duration wait) throws Exception {
        long deadline = System.nanoTime() + wait.toNanos();
        try (Connection connection = connect();
                Channel channel = connection.createChannel()) {
            do {
                GetResponse response = channel.basicGet(queue, false);
                if (response == null) {
                    Thread.sleep(100);
                    continue;
                }
                String body = new String(response.getBody(), StandardCharsets.UTF_8);
                if (body.contains(id) || id.equals(response.getProps().getMessageId())) {
                    channel.basicAck(response.getEnvelope().getDeliveryTag(), false);
                    return new Event(body, response.getEnvelope().getRoutingKey(), response.getProps());
                }
                channel.basicNack(response.getEnvelope().getDeliveryTag(), false, true);
            } while (System.nanoTime() < deadline);
        }
        return null;
    }
}
