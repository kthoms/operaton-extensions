/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.gax.core.NoCredentialsProvider;
import com.google.api.gax.grpc.GrpcTransportChannel;
import com.google.api.gax.rpc.FixedTransportChannelProvider;
import com.google.api.gax.rpc.TransportChannelProvider;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.cloud.pubsub.v1.SubscriptionAdminClient;
import com.google.cloud.pubsub.v1.SubscriptionAdminSettings;
import com.google.cloud.pubsub.v1.TopicAdminClient;
import com.google.cloud.pubsub.v1.TopicAdminSettings;
import com.google.cloud.pubsub.v1.stub.GrpcSubscriberStub;
import com.google.cloud.pubsub.v1.stub.SubscriberStub;
import com.google.cloud.pubsub.v1.stub.SubscriberStubSettings;
import com.google.protobuf.ByteString;
import com.google.pubsub.v1.AcknowledgeRequest;
import com.google.pubsub.v1.ProjectSubscriptionName;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.PullRequest;
import com.google.pubsub.v1.ReceivedMessage;
import com.google.pubsub.v1.Subscription;
import com.google.pubsub.v1.TopicName;
import io.grpc.ManagedChannelBuilder;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.gcloud.PubSubEmulatorContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The order process end to end: Pub/Sub in, process on PostgreSQL, Pub/Sub out to two ordered subscriptions. The
 * topics and subscriptions are the ones {@code compose.yaml} creates.
 */
@SpringBootTest
@Testcontainers
class OrderProcessIT {

    static final String PROJECT = "demo";
    static final ObjectMapper JSON = new ObjectMapper();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static PubSubEmulatorContainer pubsub = new PubSubEmulatorContainer(
            DockerImageName.parse("gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators"));

    @BeforeAll
    static void createResources() throws Exception {
        try (TopicAdminClient topics = TopicAdminClient.create(TopicAdminSettings.newBuilder()
                        .setTransportChannelProvider(channel())
                        .setCredentialsProvider(NoCredentialsProvider.create())
                        .build());
                SubscriptionAdminClient subscriptions =
                        SubscriptionAdminClient.create(SubscriptionAdminSettings.newBuilder()
                                .setTransportChannelProvider(channel())
                                .setCredentialsProvider(NoCredentialsProvider.create())
                                .build())) {
            for (String topic : List.of("order-placed", "order-events", "order-placed-dlq")) {
                topics.createTopic(TopicName.of(PROJECT, topic));
            }
            subscribe(subscriptions, "order-placed-engine", "order-placed", false);
            subscribe(subscriptions, "order-notifications", "order-events", true);
            subscribe(subscriptions, "order-audit", "order-events", true);
            subscribe(subscriptions, "order-placed-dlq-inspect", "order-placed-dlq", false);
        }
    }

    private static void subscribe(SubscriptionAdminClient admin, String name, String topic, boolean ordered) {
        admin.createSubscription(Subscription.newBuilder()
                .setName(ProjectSubscriptionName.of(PROJECT, name).toString())
                .setTopic(TopicName.of(PROJECT, topic).toString())
                .setAckDeadlineSeconds(30)
                .setEnableMessageOrdering(ordered)
                .build());
    }

    private static TransportChannelProvider channel() {
        return FixedTransportChannelProvider.create(
                GrpcTransportChannel.create(ManagedChannelBuilder.forTarget(pubsub.getEmulatorEndpoint())
                        .usePlaintext()
                        .build()));
    }

    @DynamicPropertySource
    static void pubsubProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.gcp-pubsub.connections.pubsub.";
        registry.add(prefix + "emulator-host", pubsub::getEmulatorEndpoint);
        registry.add(prefix + "project-id", () -> PROJECT);
    }

    @Autowired
    HistoryService historyService;

    @Test
    void placedOrderIsPaidAndConfirmedToBothSubscribers() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        place("{\"orderId\":\"%s\",\"amount\":250,\"customer\":\"alice\"}".formatted(orderId));

        PubsubMessage notification = awaitMessage("order-notifications", orderId);
        JsonNode event = JSON.readTree(notification.getData().toStringUtf8());
        assertThat(event.get("status").asText()).isEqualTo("confirmed");
        assertThat(event.get("transactionId").asText()).isNotBlank();
        assertThat(notification.getAttributesMap())
                .containsEntry("status", "confirmed")
                .containsEntry("operaton-business-key", orderId);
        assertThat(notification.getOrderingKey()).isEqualTo("alice");

        // the audit subscription gets its own copy of the same event
        assertThat(awaitMessage("order-audit", orderId).getData().toStringUtf8())
                .contains(orderId);

        assertThat(endedAt(orderId)).isEqualTo("End_Confirmed");
    }

    @Test
    void orderAboveTheLimitIsRejected() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        place("{\"orderId\":\"%s\",\"amount\":5000,\"customer\":\"bob\"}".formatted(orderId));

        PubsubMessage notification = awaitMessage("order-notifications", orderId);

        JsonNode event = JSON.readTree(notification.getData().toStringUtf8());
        assertThat(event.get("status").asText()).isEqualTo("rejected");
        assertThat(event.has("transactionId")).isFalse();
        assertThat(endedAt(orderId)).isEqualTo("End_Rejected");
    }

    @Test
    void messageThatIsNotAnOrderGoesToTheDeadLetterTopic() throws Exception {
        place("this is not json");

        PubsubMessage dead = awaitMessage("order-placed-dlq-inspect", "this is not json");

        assertThat(dead.getAttributesMap().get("x-dlq-reason")).contains("not valid JSON");
        assertThat(dead.getAttributesMap().get("x-dlq-subscription")).endsWith("/subscriptions/order-placed-engine");
    }

    private static void place(String body) {
        try {
            Publisher publisher = Publisher.newBuilder(TopicName.of(PROJECT, "order-placed"))
                    .setChannelProvider(channel())
                    .setCredentialsProvider(NoCredentialsProvider.create())
                    .build();
            try {
                publisher
                        .publish(PubsubMessage.newBuilder()
                                .setData(ByteString.copyFromUtf8(body))
                                .build())
                        .get(10, TimeUnit.SECONDS);
            } finally {
                publisher.shutdown();
                publisher.awaitTermination(10, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            throw new IllegalStateException("cannot publish the order", e);
        }
    }

    /** Pulls (and acknowledges) messages of the subscription until one contains the text. */
    private static PubsubMessage awaitMessage(String subscription, String text) throws Exception {
        String name = ProjectSubscriptionName.of(PROJECT, subscription).toString();
        List<PubsubMessage> found = new ArrayList<>();
        try (SubscriberStub stub = GrpcSubscriberStub.create(SubscriberStubSettings.newBuilder()
                .setTransportChannelProvider(channel())
                .setCredentialsProvider(NoCredentialsProvider.create())
                .build())) {
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                List<ReceivedMessage> received = stub.pullCallable()
                        .call(PullRequest.newBuilder()
                                .setSubscription(name)
                                .setMaxMessages(10)
                                .setReturnImmediately(true)
                                .build())
                        .getReceivedMessagesList();
                if (!received.isEmpty()) {
                    stub.acknowledgeCallable()
                            .call(AcknowledgeRequest.newBuilder()
                                    .setSubscription(name)
                                    .addAllAckIds(received.stream()
                                            .map(ReceivedMessage::getAckId)
                                            .toList())
                                    .build());
                }
                received.stream()
                        .map(ReceivedMessage::getMessage)
                        .filter(m -> m.getData().toStringUtf8().contains(text))
                        .forEach(found::add);
                return !found.isEmpty();
            });
        }
        return found.get(0);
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
}
