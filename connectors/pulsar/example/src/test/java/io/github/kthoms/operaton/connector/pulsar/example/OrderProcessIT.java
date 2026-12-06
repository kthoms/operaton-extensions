/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.pulsar.client.api.Consumer;
import org.apache.pulsar.client.api.Message;
import org.apache.pulsar.client.api.MessageId;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.Reader;
import org.apache.pulsar.client.api.Schema;
import org.apache.pulsar.client.api.SubscriptionInitialPosition;
import org.apache.pulsar.client.api.SubscriptionType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.pulsar.PulsarContainer;
import org.testcontainers.utility.DockerImageName;

/** The order process end to end: Pulsar in, process on PostgreSQL, Pulsar out. */
@SpringBootTest
@Testcontainers
class OrderProcessIT {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static PulsarContainer pulsar = new PulsarContainer(DockerImageName.parse("apachepulsar/pulsar:4.0.8"))
            .withEnv("PULSAR_MEM", "-Xms256m -Xmx512m -XX:MaxDirectMemorySize=256m");

    static PulsarClient client;

    @DynamicPropertySource
    static void pulsarProperties(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.pulsar.service-url", pulsar::getPulsarBrokerUrl);
        // the survey is due after four seconds instead of a week
        registry.add("order.survey-delay-ms", () -> "4000");
    }

    @Autowired
    HistoryService historyService;

    @BeforeAll
    static void connect() throws Exception {
        client = PulsarClient.builder().serviceUrl(pulsar.getPulsarBrokerUrl()).build();
    }

    @AfterAll
    static void disconnect() throws Exception {
        client.close();
    }

    @Test
    void placedOrderIsPaidAndConfirmedAndTheSurveyIsDelayed() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        try (Consumer<byte[]> survey = client.newConsumer(Schema.BYTES)
                .topic("order-survey")
                .subscriptionName("it-survey-" + orderId)
                .subscriptionType(SubscriptionType.Shared)
                .subscriptionInitialPosition(SubscriptionInitialPosition.Earliest)
                .subscribe()) {
            long placedAt = System.nanoTime();
            publish(
                    "order-placed",
                    orderId,
                    "{\"orderId\":\"%s\",\"amount\":250,\"customer\":\"alice\"}".formatted(orderId),
                    TRACEPARENT);

            Message<byte[]> confirmed = awaitMessage("order-confirmed", orderId);

            assertThat(text(confirmed))
                    .contains("\"orderId\":\"%s\"".formatted(orderId))
                    .contains("\"status\":\"confirmed\"")
                    .contains("\"transactionId\"");
            assertThat(confirmed.getProperty("operaton-business-key")).isEqualTo(orderId);
            assertThat(confirmed.getProperty("traceparent")).isEqualTo(TRACEPARENT);
            assertThat(endedAt(orderId)).isEqualTo("End_Confirmed");

            Message<byte[]> due = survey.receive(30, TimeUnit.SECONDS);
            assertThat(due).isNotNull();
            assertThat(due.getKey()).isEqualTo(orderId);
            assertThat(text(due)).contains("\"status\":\"survey\"");
            assertThat(Duration.ofNanos(System.nanoTime() - placedAt)).isGreaterThanOrEqualTo(Duration.ofSeconds(3));
            survey.acknowledge(due);
        }
    }

    @Test
    void orderAboveTheLimitIsRejected() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        publish(
                "order-placed",
                orderId,
                "{\"orderId\":\"%s\",\"amount\":5000,\"customer\":\"bob\"}".formatted(orderId),
                null);

        Message<byte[]> rejected = awaitMessage("order-rejected", orderId);

        assertThat(text(rejected)).contains("\"status\":\"rejected\"").doesNotContain("transactionId");
        assertThat(endedAt(orderId)).isEqualTo("End_Rejected");
    }

    @Test
    void messageThatIsNotAnOrderGoesToTheDeadLetterTopic() throws Exception {
        String key = "bad-" + UUID.randomUUID();
        publish("order-placed", key, "this is not json", null);

        Message<byte[]> dead = awaitMessage("order-placed-dlt", key);

        assertThat(text(dead)).isEqualTo("this is not json");
        assertThat(dead.getProperty("x-dlt-reason")).contains("not valid JSON");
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

    private static void publish(String topic, String key, String value, String traceparent) throws Exception {
        try (Producer<byte[]> producer =
                client.newProducer(Schema.BYTES).topic(topic).create()) {
            var message = producer.newMessage().key(key).value(value.getBytes(StandardCharsets.UTF_8));
            if (traceparent != null) {
                message.property("traceparent", traceparent);
            }
            message.send();
        }
    }

    /** Reads the topic from the beginning until a message with the key shows up. */
    private static Message<byte[]> awaitMessage(String topic, String key) throws Exception {
        try (Reader<byte[]> reader = client.newReader(Schema.BYTES)
                .topic(topic)
                .startMessageId(MessageId.earliest)
                .create()) {
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (System.nanoTime() < deadline) {
                Message<byte[]> message = reader.readNext(300, TimeUnit.MILLISECONDS);
                if (message != null && key.equals(message.getKey())) {
                    return message;
                }
            }
        }
        throw new AssertionError("no message with key " + key + " on " + topic + " within 60 s");
    }

    private static String text(Message<byte[]> message) {
        return new String(message.getData(), StandardCharsets.UTF_8);
    }
}
