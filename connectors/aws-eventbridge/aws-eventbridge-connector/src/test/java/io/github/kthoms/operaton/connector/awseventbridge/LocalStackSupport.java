/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * One LocalStack (EventBridge, Scheduler and SQS) container shared by all tests of the JVM, and helpers that arrange
 * and assert through plain SDK clients that bypass the code under test. A rule routes the events of a bus to an SQS
 * queue, so a test reads what EventBridge delivered.
 */
public final class LocalStackSupport {

    static final LocalStackContainer CONTAINER = new LocalStackContainer(
                    DockerImageName.parse("localstack/localstack:3.8"))
            .withServices("events", "scheduler", "sqs");

    private static final EventBridgeClient EVENTS;
    private static final SchedulerClient SCHEDULER;
    private static final SqsClient SQS;

    static {
        CONTAINER.start();
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(CONTAINER.getAccessKey(), CONTAINER.getSecretKey()));
        URI endpoint = CONTAINER.getEndpoint();
        Region region = Region.of(CONTAINER.getRegion());
        EVENTS = EventBridgeClient.builder()
                .endpointOverride(endpoint)
                .region(region)
                .credentialsProvider(credentials)
                .build();
        SCHEDULER = SchedulerClient.builder()
                .endpointOverride(endpoint)
                .region(region)
                .credentialsProvider(credentials)
                .build();
        SQS = SqsClient.builder()
                .endpointOverride(endpoint)
                .region(region)
                .credentialsProvider(credentials)
                .build();
    }

    private LocalStackSupport() {}

    /** Forces the class initialisation (starts the container). */
    public static void ensureStarted() {
        // the static initializer did the work
    }

    public static String endpoint() {
        return CONTAINER.getEndpoint().toString();
    }

    /** Settings for the container. */
    public static AwsEventbridgeConfig config() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setEndpoint(endpoint());
        config.setRegion(CONTAINER.getRegion());
        config.setAccessKey(CONTAINER.getAccessKey());
        config.setSecretKey(CONTAINER.getSecretKey());
        return config;
    }

    public static EventBridgeClient events() {
        return EVENTS;
    }

    public static SchedulerClient scheduler() {
        return SCHEDULER;
    }

    public static SqsClient sqs() {
        return SQS;
    }

    public static String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** A queue with a unique name; returns its URL. */
    public static String createQueue(String prefix) {
        return SQS.createQueue(b -> b.queueName(uniqueName(prefix))).queueUrl();
    }

    public static String queueArn(String queueUrl) {
        return SQS.getQueueAttributes(b -> b.queueUrl(queueUrl).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes()
                .get(QueueAttributeName.QUEUE_ARN);
    }

    /** An event bus with a unique name; returns the name. */
    public static String createBus(String prefix) {
        String name = uniqueName(prefix);
        EVENTS.createEventBus(b -> b.name(name));
        return name;
    }

    /** Routes every event of the bus to the queue; returns the queue URL. */
    public static String routeToQueue(String bus) {
        String queueUrl = createQueue("sink");
        String rule = uniqueName("all");
        EVENTS.putRule(b -> b.name(rule).eventBusName(bus).eventPattern("{\"source\":[{\"prefix\":\"\"}]}"));
        EVENTS.putTargets(
                b -> b.rule(rule).eventBusName(bus).targets(t -> t.id("sink").arn(queueArn(queueUrl))));
        return queueUrl;
    }

    /** Receives and deletes messages until {@code expected} were collected; returns their bodies. */
    public static List<String> drain(String queueUrl, int expected) {
        List<String> bodies = new ArrayList<>();
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    for (Message message : SQS.receiveMessage(b ->
                                    b.queueUrl(queueUrl).maxNumberOfMessages(10).waitTimeSeconds(1))
                            .messages()) {
                        bodies.add(message.body());
                        SQS.deleteMessage(b -> b.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
                    }
                    return bodies.size() >= expected;
                });
        return bodies;
    }

    /** Receives for a while and returns how many messages arrived: used to assert that nothing was sent. */
    public static int countFor(String queueUrl, Duration wait) {
        int count = 0;
        long deadline = System.nanoTime() + wait.toNanos();
        do {
            count += SQS.receiveMessage(
                            b -> b.queueUrl(queueUrl).maxNumberOfMessages(10).waitTimeSeconds(1))
                    .messages()
                    .size();
        } while (System.nanoTime() < deadline);
        return count;
    }
}
