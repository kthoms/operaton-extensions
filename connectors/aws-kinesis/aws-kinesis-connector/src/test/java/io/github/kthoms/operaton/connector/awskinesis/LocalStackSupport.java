/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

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
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.services.kinesis.model.GetRecordsRequest;
import software.amazon.awssdk.services.kinesis.model.GetRecordsResponse;
import software.amazon.awssdk.services.kinesis.model.Record;
import software.amazon.awssdk.services.kinesis.model.ShardIteratorType;
import software.amazon.awssdk.services.kinesis.model.StreamStatus;

/**
 * One LocalStack (Kinesis and DynamoDB) container shared by all tests of the JVM, and helpers that arrange and assert
 * through plain SDK clients that bypass the code under test.
 */
public final class LocalStackSupport {

    static final LocalStackContainer CONTAINER = new LocalStackContainer(
                    DockerImageName.parse("localstack/localstack:3.8"))
            .withServices("kinesis", "dynamodb");

    private static final KinesisClient KINESIS;
    private static final DynamoDbClient DYNAMO;

    static {
        CONTAINER.start();
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(CONTAINER.getAccessKey(), CONTAINER.getSecretKey()));
        KINESIS = KinesisClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(CONTAINER.getRegion()))
                .credentialsProvider(credentials)
                .build();
        DYNAMO = DynamoDbClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(CONTAINER.getRegion()))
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

    /** A connection configuration for the container; the checkpoints go to a DynamoDB table that is created. */
    public static AwsConnectionConfig connectionConfig() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint(endpoint());
        config.setRegion(CONTAINER.getRegion());
        config.setAccessKey(CONTAINER.getAccessKey());
        config.setSecretKey(CONTAINER.getSecretKey());
        config.setCreateCheckpointTable(true);
        config.setCheckpointTable(uniqueName("ckpt"));
        return config;
    }

    public static KinesisClient kinesis() {
        return KINESIS;
    }

    public static DynamoDbClient dynamo() {
        return DYNAMO;
    }

    public static String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Creates a stream with a unique name and the given shard count and waits until it is active. */
    public static String createStream(String prefix, int shards) {
        String name = uniqueName(prefix);
        KINESIS.createStream(b -> b.streamName(name).shardCount(shards));
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> KINESIS.describeStreamSummary(b -> b.streamName(name))
                                .streamDescriptionSummary()
                                .streamStatus()
                        == StreamStatus.ACTIVE);
        return name;
    }

    public static void put(String stream, String partitionKey, String data) {
        KINESIS.putRecord(b -> b.streamName(stream).partitionKey(partitionKey).data(SdkBytes.fromUtf8String(data)));
    }

    /** Reads the whole stream (every shard from the oldest record) once. */
    public static List<Record> readAll(String stream) {
        List<Record> all = new ArrayList<>();
        for (var shard : KINESIS.listShards(b -> b.streamName(stream)).shards()) {
            String iterator = KINESIS.getShardIterator(b -> b.streamName(stream)
                            .shardId(shard.shardId())
                            .shardIteratorType(ShardIteratorType.TRIM_HORIZON))
                    .shardIterator();
            for (int round = 0; round < 20 && iterator != null; round++) {
                GetRecordsResponse response = KINESIS.getRecords(GetRecordsRequest.builder()
                        .shardIterator(iterator)
                        .limit(1000)
                        .build());
                all.addAll(response.records());
                if (response.records().isEmpty() || response.millisBehindLatest() == 0) {
                    break;
                }
                iterator = response.nextShardIterator();
            }
        }
        return all;
    }

    /** Waits until the stream holds {@code expected} records and returns them. */
    public static List<Record> awaitRecords(String stream, int expected) {
        List<Record> found = new ArrayList<>();
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(300))
                .until(() -> {
                    found.clear();
                    found.addAll(readAll(stream));
                    return found.size() >= expected;
                });
        return found;
    }

    /** The texts of the records. */
    public static List<String> texts(List<Record> records) {
        return records.stream().map(r -> r.data().asUtf8String()).toList();
    }
}
