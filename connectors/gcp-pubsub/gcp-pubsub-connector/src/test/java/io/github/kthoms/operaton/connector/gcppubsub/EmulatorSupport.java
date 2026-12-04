/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import com.google.api.gax.core.NoCredentialsProvider;
import com.google.api.gax.grpc.GrpcTransportChannel;
import com.google.api.gax.rpc.FixedTransportChannelProvider;
import com.google.api.gax.rpc.TransportChannelProvider;
import com.google.cloud.pubsub.v1.SubscriptionAdminClient;
import com.google.cloud.pubsub.v1.SubscriptionAdminSettings;
import com.google.cloud.pubsub.v1.TopicAdminClient;
import com.google.cloud.pubsub.v1.TopicAdminSettings;
import com.google.cloud.pubsub.v1.stub.GrpcSubscriberStub;
import com.google.cloud.pubsub.v1.stub.SubscriberStub;
import com.google.cloud.pubsub.v1.stub.SubscriberStubSettings;
import com.google.pubsub.v1.AcknowledgeRequest;
import com.google.pubsub.v1.ProjectSubscriptionName;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.PullRequest;
import com.google.pubsub.v1.PullResponse;
import com.google.pubsub.v1.ReceivedMessage;
import com.google.pubsub.v1.Subscription;
import com.google.pubsub.v1.TopicName;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.testcontainers.gcloud.PubSubEmulatorContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Pub/Sub emulator per test JVM (a Testcontainers container, started on first use and removed by Ryuk when the
 * JVM ends), with helpers to create topics and subscriptions and to read messages, independent of the code under test.
 */
public final class EmulatorSupport {

    public static final String PROJECT = "test-project";

    private static PubSubEmulatorContainer emulator;

    private EmulatorSupport() {}

    public static synchronized void ensureStarted() {
        if (emulator == null) {
            PubSubEmulatorContainer container = new PubSubEmulatorContainer(
                    DockerImageName.parse("gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators"));
            container.start();
            emulator = container;
        }
    }

    /** {@code host:port} of the emulator. */
    public static String endpoint() {
        ensureStarted();
        return emulator.getEmulatorEndpoint();
    }

    /** A connection configuration pointing at the emulator. */
    public static GcpConnectionConfig connectionConfig() {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost(endpoint());
        config.setProjectId(PROJECT);
        config.setPublishTimeout(Duration.ofSeconds(10));
        return config;
    }

    /** A unique name with the given prefix, so that tests do not see each other's resources. */
    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static TransportChannelProvider channel() {
        ManagedChannel channel =
                ManagedChannelBuilder.forTarget(endpoint()).usePlaintext().build();
        return FixedTransportChannelProvider.create(GrpcTransportChannel.create(channel));
    }

    public static String createTopic(String prefix) {
        String name = unique(prefix);
        try (TopicAdminClient admin = TopicAdminClient.create(TopicAdminSettings.newBuilder()
                .setTransportChannelProvider(channel())
                .setCredentialsProvider(NoCredentialsProvider.create())
                .build())) {
            admin.createTopic(TopicName.of(PROJECT, name));
        } catch (IOException e) {
            throw new IllegalStateException("cannot create topic " + name, e);
        }
        return name;
    }

    /** Creates a topic with exactly this name. */
    public static void createTopicNamed(String name) {
        try (TopicAdminClient admin = TopicAdminClient.create(TopicAdminSettings.newBuilder()
                .setTransportChannelProvider(channel())
                .setCredentialsProvider(NoCredentialsProvider.create())
                .build())) {
            admin.createTopic(TopicName.of(PROJECT, name));
        } catch (IOException e) {
            throw new IllegalStateException("cannot create topic " + name, e);
        }
    }

    public static void deleteTopic(String name) {
        try (TopicAdminClient admin = TopicAdminClient.create(TopicAdminSettings.newBuilder()
                .setTransportChannelProvider(channel())
                .setCredentialsProvider(NoCredentialsProvider.create())
                .build())) {
            admin.deleteTopic(TopicName.of(PROJECT, name));
        } catch (IOException e) {
            throw new IllegalStateException("cannot delete topic " + name, e);
        }
    }

    public static String createSubscription(String topic, String prefix, boolean ordering) {
        String name = unique(prefix);
        try (SubscriptionAdminClient admin = SubscriptionAdminClient.create(SubscriptionAdminSettings.newBuilder()
                .setTransportChannelProvider(channel())
                .setCredentialsProvider(NoCredentialsProvider.create())
                .build())) {
            admin.createSubscription(Subscription.newBuilder()
                    .setName(ProjectSubscriptionName.of(PROJECT, name).toString())
                    .setTopic(TopicName.of(PROJECT, topic).toString())
                    .setAckDeadlineSeconds(10)
                    .setEnableMessageOrdering(ordering)
                    .setRetryPolicy(com.google.pubsub.v1.RetryPolicy.newBuilder()
                            .setMinimumBackoff(
                                    com.google.protobuf.Duration.newBuilder().setSeconds(1))
                            .setMaximumBackoff(
                                    com.google.protobuf.Duration.newBuilder().setSeconds(2)))
                    .build());
        } catch (IOException e) {
            throw new IllegalStateException("cannot create subscription " + name, e);
        }
        return name;
    }

    /** Publishes through an independent publisher, bypassing the connector. */
    public static void publish(
            String topic, String data, java.util.Map<String, String> attributes, String orderingKey) {
        try {
            var publisher = com.google.cloud.pubsub.v1.Publisher.newBuilder(TopicName.of(PROJECT, topic))
                    .setChannelProvider(channel())
                    .setCredentialsProvider(NoCredentialsProvider.create())
                    .setEnableMessageOrdering(true)
                    .build();
            try {
                PubsubMessage.Builder message = PubsubMessage.newBuilder()
                        .setData(com.google.protobuf.ByteString.copyFromUtf8(data))
                        .putAllAttributes(attributes);
                if (orderingKey != null) {
                    message.setOrderingKey(orderingKey);
                }
                publisher.publish(message.build()).get(10, TimeUnit.SECONDS);
            } finally {
                publisher.shutdown();
                publisher.awaitTermination(10, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            throw new IllegalStateException("cannot publish to " + topic, e);
        }
    }

    public static void publish(String topic, String data) {
        publish(topic, data, java.util.Map.of(), null);
    }

    /** Publishes the messages one after the other with the same ordering key. */
    public static void publishInOrder(String topic, List<String> data, String orderingKey) {
        try {
            var publisher = com.google.cloud.pubsub.v1.Publisher.newBuilder(TopicName.of(PROJECT, topic))
                    .setChannelProvider(channel())
                    .setCredentialsProvider(NoCredentialsProvider.create())
                    .setEnableMessageOrdering(true)
                    .build();
            try {
                for (String item : data) {
                    publisher
                            .publish(PubsubMessage.newBuilder()
                                    .setData(com.google.protobuf.ByteString.copyFromUtf8(item))
                                    .setOrderingKey(orderingKey)
                                    .build())
                            .get(10, TimeUnit.SECONDS);
                }
            } finally {
                publisher.shutdown();
                publisher.awaitTermination(10, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            throw new IllegalStateException("cannot publish to " + topic, e);
        }
    }

    /**
     * Pulls (and acknowledges) messages until {@code count} arrived or the timeout elapsed.
     *
     * @return the messages that arrived, possibly fewer than {@code count}
     */
    public static List<PubsubMessage> pull(String subscription, int count, Duration timeout) {
        List<PubsubMessage> messages = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        try (SubscriberStub stub = GrpcSubscriberStub.create(SubscriberStubSettings.newBuilder()
                .setTransportChannelProvider(channel())
                .setCredentialsProvider(NoCredentialsProvider.create())
                .build())) {
            String name = ProjectSubscriptionName.of(PROJECT, subscription).toString();
            while (messages.size() < count && System.nanoTime() < deadline) {
                PullResponse response = stub.pullCallable()
                        .call(PullRequest.newBuilder()
                                .setSubscription(name)
                                .setMaxMessages(count)
                                .setReturnImmediately(true)
                                .build());
                List<String> ackIds = new ArrayList<>();
                for (ReceivedMessage received : response.getReceivedMessagesList()) {
                    messages.add(received.getMessage());
                    ackIds.add(received.getAckId());
                }
                if (!ackIds.isEmpty()) {
                    stub.acknowledgeCallable()
                            .call(AcknowledgeRequest.newBuilder()
                                    .setSubscription(name)
                                    .addAllAckIds(ackIds)
                                    .build());
                } else {
                    Thread.sleep(100);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot pull from " + subscription, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while pulling from " + subscription, e);
        }
        return messages;
    }

    /** Whether nothing arrives on the subscription within the time. */
    public static boolean stayEmpty(String subscription, Duration time) {
        return pull(subscription, 1, time).isEmpty();
    }
}
