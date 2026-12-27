/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.example;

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
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.Incident;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.GetScheduleResponse;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * The shipment process end to end: a started process schedules its delivery check, then puts the event on the bus
 * after the commit; the same schedule a second time fails the step and ends in an incident. PostgreSQL and LocalStack
 * run as singleton containers for the JVM (the resources are created by the same init script that {@code compose.yaml}
 * mounts); the containers live until the test JVM exits, where Testcontainers' Ryuk removes them.
 */
@SpringBootTest
class ExampleApplicationIT {

    static final ObjectMapper JSON = new ObjectMapper();

    @ServiceConnection
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    static final LocalStackContainer aws = new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8"))
            .withServices("events", "scheduler", "sqs")
            .withCopyFileToContainer(MountableFile.forHostPath("localstack/init-aws.sh", 0755), "/tmp/init-aws.sh");

    static SqsClient sqs;
    static SchedulerClient scheduler;

    @BeforeAll
    static void startContainers() throws Exception {
        postgres.start();
        aws.start();
        ExecResult result = aws.execInContainer("bash", "/tmp/init-aws.sh");
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        StaticCredentialsProvider credentials =
                StaticCredentialsProvider.create(AwsBasicCredentials.create(aws.getAccessKey(), aws.getSecretKey()));
        sqs = SqsClient.builder()
                .endpointOverride(aws.getEndpoint())
                .region(Region.of(aws.getRegion()))
                .credentialsProvider(credentials)
                .build();
        scheduler = SchedulerClient.builder()
                .endpointOverride(aws.getEndpoint())
                .region(Region.of(aws.getRegion()))
                .credentialsProvider(credentials)
                .build();
    }

    @DynamicPropertySource
    static void awsProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.aws-eventbridge.";
        registry.add(prefix + "endpoint", () -> aws.getEndpoint().toString());
        registry.add(prefix + "region", aws::getRegion);
        registry.add(prefix + "access-key", aws::getAccessKey);
        registry.add(prefix + "secret-key", aws::getSecretKey);
    }

    @Autowired
    ShipmentController shipments;

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    @Test
    void aShipmentSchedulesItsDeliveryCheckAndAnnouncesItselfAfterTheCommit() throws Exception {
        String orderId = "o-" + UUID.randomUUID();

        String instanceId = shipments
                .start(new ShipmentController.Shipment(orderId, "parcel-post"))
                .get("processInstanceId");

        // the event reached the bus, was routed by the rule to the queue, with the detail the process built
        JsonNode event = JSON.readTree(awaitMessage("order-events", orderId).body());
        assertThat(event.get("source").asText()).isEqualTo("com.example.shipping");
        assertThat(event.get("detail-type").asText()).isEqualTo("OrderShipped");
        assertThat(event.get("detail").get("orderId").asText()).isEqualTo(orderId);
        assertThat(event.get("detail").get("carrier").asText()).isEqualTo("parcel-post");

        // the schedule exists with its target and input, and its ARN is a process variable
        GetScheduleResponse schedule = scheduler.getSchedule(b -> b.name("delivery-check-" + orderId));
        assertThat(schedule.target().arn()).isEqualTo("arn:aws:sqs:us-east-1:000000000000:delivery-checks");
        assertThat(JSON.readTree(schedule.target().input()).get("orderId").asText())
                .isEqualTo(orderId);
        assertThat(schedule.scheduleExpression()).startsWith("at(");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instanceId)
                        .variableName("deliveryCheckArn")
                        .singleResult()
                        .getValue())
                .isEqualTo(schedule.arn());

        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .finished()
                                .count()
                        == 1);
    }

    @Test
    void aSecondShipmentOfTheSameOrderEndsInAnIncidentAndAnnouncesNothing() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        shipments.start(new ShipmentController.Shipment(orderId, "parcel-post"));
        awaitMessage("order-events", orderId);

        String second = shipments
                .start(new ShipmentController.Shipment(orderId, "express"))
                .get("processInstanceId");

        // the job fails three times (the engine's default), then the incident names the service's error code
        await().atMost(Duration.ofSeconds(60))
                .until(() -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(second)
                                .count()
                        == 1);
        Incident incident =
                runtimeService.createIncidentQuery().processInstanceId(second).singleResult();
        assertThat(incident.getActivityId()).isEqualTo("Task_ScheduleDeliveryCheck");
        assertThat(incident.getIncidentMessage()).contains("ConflictException");
        assertThat(incident.getIncidentMessage()).doesNotContain(orderId);
        // the process never reached the publishing step, so only the first shipment's event exists
        assertThat(receiveAll("order-events", Duration.ofSeconds(3))).isEmpty();
    }

    private static String url(String queue) {
        return sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
    }

    private static List<Message> receiveAll(String queue, Duration wait) {
        String url = url(queue);
        List<Message> found = new ArrayList<>();
        long until = System.nanoTime() + wait.toNanos();
        do {
            sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(10).waitTimeSeconds(1))
                    .messages()
                    .forEach(m -> {
                        sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle()));
                        found.add(m);
                    });
        } while (System.nanoTime() < until);
        return found;
    }

    /** Receives (and deletes) messages of the queue until one contains the text. */
    private static Message awaitMessage(String queue, String text) {
        String url = url(queue);
        List<Message> found = new ArrayList<>();
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(10).waitTimeSeconds(1))
                    .messages()
                    .forEach(m -> {
                        sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle()));
                        if (m.body().contains(text)) {
                            found.add(m);
                        }
                    });
            return !found.isEmpty();
        });
        return found.get(0);
    }
}
