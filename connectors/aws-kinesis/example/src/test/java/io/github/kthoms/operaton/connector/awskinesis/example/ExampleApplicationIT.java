/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.operaton.bpm.engine.HistoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.services.kinesis.model.GetRecordsRequest;
import software.amazon.awssdk.services.kinesis.model.Record;
import software.amazon.awssdk.services.kinesis.model.ShardIteratorType;

/**
 * The alert process end to end: a reading on Kinesis in, a process on PostgreSQL, a command on Kinesis out. The
 * LocalStack streams are created by the same init script that {@code compose.yaml} mounts.
 */
@SpringBootTest
@Testcontainers
@DirtiesContext
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ExampleApplicationIT {

    static final ObjectMapper JSON = new ObjectMapper();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static LocalStackContainer aws = new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8"))
            .withServices("kinesis", "dynamodb")
            .withCopyFileToContainer(MountableFile.forHostPath("localstack/init-aws.sh", 0755), "/tmp/init-aws.sh");

    static KinesisClient kinesis;

    @BeforeAll
    static void createStreams() throws Exception {
        ExecResult result = aws.execInContainer("bash", "/tmp/init-aws.sh");
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        kinesis = KinesisClient.builder()
                .endpointOverride(aws.getEndpoint())
                .region(Region.of(aws.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(aws.getAccessKey(), aws.getSecretKey())))
                .build();
    }

    @DynamicPropertySource
    static void awsProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.aws-kinesis.connections.aws.";
        registry.add(prefix + "endpoint", () -> aws.getEndpoint().toString());
        registry.add(prefix + "region", aws::getRegion);
        registry.add(prefix + "access-key", aws::getAccessKey);
        registry.add(prefix + "secret-key", aws::getSecretKey);
    }

    @Autowired
    HistoryService historyService;

    @Test
    void aCriticalReadingCommandsAShutdown() throws Exception {
        String device = "dev-" + UUID.randomUUID();
        reading(device, 97);

        JsonNode command = awaitCommand(device);

        assertThat(command.get("command").asText()).isEqualTo("shutdown");
        assertThat(command.get("temperature").asInt()).isEqualTo(97);
        assertThat(endedAt(device)).isEqualTo("End_Shutdown");
    }

    @Test
    void aNormalReadingCommandsMonitoring() throws Exception {
        String device = "dev-" + UUID.randomUUID();
        reading(device, 90);

        JsonNode command = awaitCommand(device);

        assertThat(command.get("command").asText()).isEqualTo("monitor");
        assertThat(endedAt(device)).isEqualTo("End_Monitor");
    }

    /**
     * The error path of the README walkthrough. Runs last: the bad reading blocks the only shard of the stream for the
     * rest of the context, as {@code on-failure: BLOCK} promises.
     */
    @Test
    @Order(Integer.MAX_VALUE)
    void aReadingWithoutADeviceIdBlocksItsShardAndStartsNothing() {
        long before = historyService.createHistoricProcessInstanceQuery().count();
        kinesis.putRecord(b -> b.streamName("sensor-readings")
                .partitionKey("dev-bad")
                .data(SdkBytes.fromUtf8String("{\"temperature\":120}")));
        String behind = "dev-" + UUID.randomUUID();
        reading(behind, 50);

        // no instance for the bad reading, and the good one behind it waits in the blocked shard
        await().during(Duration.ofSeconds(5))
                .atMost(Duration.ofSeconds(10))
                .until(() -> historyService.createHistoricProcessInstanceQuery().count() == before);
        await().during(Duration.ofSeconds(1))
                .atMost(Duration.ofSeconds(3))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(behind)
                                .count()
                        == 0);
    }

    private static void reading(String device, int temperature) {
        String body = "{\"deviceId\":\"%s\",\"temperature\":%d}".formatted(device, temperature);
        kinesis.putRecord(
                b -> b.streamName("sensor-readings").partitionKey(device).data(SdkBytes.fromUtf8String(body)));
    }

    /** Reads the command stream from its start until a command for the device is there. */
    private static JsonNode awaitCommand(String device) {
        List<JsonNode> found = new ArrayList<>();
        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofSeconds(1))
                .until(() -> {
                    found.clear();
                    for (var shard : kinesis.listShards(b -> b.streamName("device-commands"))
                            .shards()) {
                        String iterator = kinesis.getShardIterator(b -> b.streamName("device-commands")
                                        .shardId(shard.shardId())
                                        .shardIteratorType(ShardIteratorType.TRIM_HORIZON))
                                .shardIterator();
                        for (Record record : kinesis.getRecords(GetRecordsRequest.builder()
                                        .shardIterator(iterator)
                                        .limit(1000)
                                        .build())
                                .records()) {
                            JsonNode command = JSON.readTree(record.data().asUtf8String());
                            if (device.equals(command.get("deviceId").asText())) {
                                assertThat(record.partitionKey()).isEqualTo(device);
                                found.add(command);
                            }
                        }
                    }
                    return !found.isEmpty();
                });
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
