/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * One LocalStack (SQS and SNS) container shared by all tests of the JVM, and helpers that arrange and assert through
 * plain SDK clients that bypass the code under test.
 */
public final class LocalStackSupport {

    static final LocalStackContainer CONTAINER =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices("sqs", "sns");

    private static final SqsClient SQS;
    private static final SnsClient SNS;

    static {
        CONTAINER.start();
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(CONTAINER.getAccessKey(), CONTAINER.getSecretKey()));
        SQS = SqsClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(CONTAINER.getRegion()))
                .credentialsProvider(credentials)
                .build();
        SNS = SnsClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(CONTAINER.getRegion()))
                .credentialsProvider(credentials)
                .build();
        System.setProperty("aws.test.endpoint", endpoint());
        System.setProperty("aws.test.region", CONTAINER.getRegion());
        System.setProperty("aws.test.accessKey", CONTAINER.getAccessKey());
        System.setProperty("aws.test.secretKey", CONTAINER.getSecretKey());
    }

    private LocalStackSupport() {}

    /** Forces the class initialisation (starts the container). */
    public static void ensureStarted() {
        // the static initializer did the work
    }

    public static String endpoint() {
        return CONTAINER.getEndpoint().toString();
    }

    /** A connection configuration for the container. */
    public static AwsConnectionConfig connectionConfig() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint(endpoint());
        config.setRegion(CONTAINER.getRegion());
        config.setAccessKey(CONTAINER.getAccessKey());
        config.setSecretKey(CONTAINER.getSecretKey());
        return config;
    }

    /** A client for arranging and asserting. */
    public static SqsClient sqs() {
        return SQS;
    }

    public static SnsClient sns() {
        return SNS;
    }

    public static String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Creates a standard queue with a unique name and returns its URL. */
    public static String createQueue(String prefix) {
        return createQueue(prefix, Map.of());
    }

    public static String createQueue(String prefix, Map<QueueAttributeName, String> attributes) {
        String name = uniqueName(prefix);
        return SQS.createQueue(b -> b.queueName(name).attributes(attributes)).queueUrl();
    }

    /** Creates a FIFO queue with content-based deduplication. */
    public static String createFifoQueue(String prefix) {
        String name = uniqueName(prefix) + ".fifo";
        Map<QueueAttributeName, String> attributes = new HashMap<>();
        attributes.put(QueueAttributeName.FIFO_QUEUE, "true");
        attributes.put(QueueAttributeName.CONTENT_BASED_DEDUPLICATION, "true");
        return SQS.createQueue(b -> b.queueName(name).attributes(attributes)).queueUrl();
    }

    /** The last path segment of a queue URL. */
    public static String queueName(String queueUrl) {
        return queueUrl.substring(queueUrl.lastIndexOf('/') + 1);
    }

    public static String queueArn(String queueUrl) {
        return SQS.getQueueAttributes(b -> b.queueUrl(queueUrl).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes()
                .get(QueueAttributeName.QUEUE_ARN);
    }

    /** Creates a standard topic with a unique name and returns its ARN. */
    public static String createTopic(String prefix) {
        return SNS.createTopic(b -> b.name(uniqueName(prefix))).topicArn();
    }

    /** Creates a FIFO topic with content-based deduplication. */
    public static String createFifoTopic(String prefix) {
        return SNS.createTopic(b -> b.name(uniqueName(prefix) + ".fifo")
                        .attributes(Map.of("FifoTopic", "true", "ContentBasedDeduplication", "true")))
                .topicArn();
    }

    /** Subscribes the queue to the topic, with raw message delivery or the SNS envelope. */
    public static void subscribe(String topicArn, String queueUrl, boolean raw) {
        String subscriptionArn = SNS.subscribe(
                        b -> b.topicArn(topicArn).protocol("sqs").endpoint(queueArn(queueUrl)))
                .subscriptionArn();
        if (raw) {
            SNS.setSubscriptionAttributes(b -> b.subscriptionArn(subscriptionArn)
                    .attributeName("RawMessageDelivery")
                    .attributeValue("true"));
        }
    }

    /**
     * Receives and deletes messages until {@code expected} were collected.
     *
     * @return the messages in the order they were received
     */
    public static List<Message> drain(String queueUrl, int expected) {
        List<Message> collected = new ArrayList<>();
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    SQS.receiveMessage(b -> b.queueUrl(queueUrl)
                                    .maxNumberOfMessages(10)
                                    .waitTimeSeconds(1)
                                    .messageAttributeNames("All")
                                    .messageSystemAttributeNames(MessageSystemAttributeName.ALL))
                            .messages()
                            .forEach(message -> {
                                collected.add(message);
                                SQS.deleteMessage(b -> b.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
                            });
                    return collected.size() >= expected;
                });
        return collected;
    }

    /** Receives for a while and returns what arrived (without deleting it): used to assert that nothing was sent. */
    public static List<Message> peek(String queueUrl, Duration wait) {
        List<Message> messages = new ArrayList<>();
        long deadline = System.nanoTime() + wait.toNanos();
        do {
            messages.addAll(SQS.receiveMessage(b -> b.queueUrl(queueUrl)
                            .maxNumberOfMessages(10)
                            .waitTimeSeconds(1)
                            .visibilityTimeout(0)
                            .messageAttributeNames("All"))
                    .messages());
        } while (System.nanoTime() < deadline);
        return messages;
    }

    /** Messages on the queue in any state: visible, in flight and delayed. */
    public static int depth(String queueUrl) {
        Map<String, String> attributes = SQS.getQueueAttributes(b -> b.queueUrl(queueUrl)
                        .attributeNames(
                                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE,
                                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED))
                .attributesAsStrings();
        return attributes.values().stream().mapToInt(Integer::parseInt).sum();
    }
}
