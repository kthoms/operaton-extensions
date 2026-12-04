/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/**
 * The order process end to end: SQS in, process on PostgreSQL, SNS out, fan-out to two queues. The LocalStack
 * resources are created by the same init script that {@code compose.yaml} mounts.
 */
@SpringBootTest
@Testcontainers
class OrderProcessIT {

    static final ObjectMapper JSON = new ObjectMapper();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static LocalStackContainer aws = new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8"))
            .withServices("sqs", "sns")
            .withCopyFileToContainer(MountableFile.forHostPath("localstack/init-aws.sh", 0755), "/tmp/init-aws.sh");

    static SqsClient sqs;

    @BeforeAll
    static void createResources() throws Exception {
        ExecResult result = aws.execInContainer("bash", "/tmp/init-aws.sh");
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        sqs = SqsClient.builder()
                .endpointOverride(aws.getEndpoint())
                .region(Region.of(aws.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(aws.getAccessKey(), aws.getSecretKey())))
                .build();
    }

    @DynamicPropertySource
    static void awsProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.aws-sqs-sns.connections.aws.";
        registry.add(prefix + "endpoint", () -> aws.getEndpoint().toString());
        registry.add(prefix + "region", aws::getRegion);
        registry.add(prefix + "access-key", aws::getAccessKey);
        registry.add(prefix + "secret-key", aws::getSecretKey);
    }

    @Autowired
    HistoryService historyService;

    @Test
    void placedOrderIsPaidAndConfirmedToBothSubscribers() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        place("{\"orderId\":\"%s\",\"amount\":250,\"customer\":\"alice\"}".formatted(orderId));

        Message notification = awaitMessage("order-notifications", orderId);
        JsonNode event = JSON.readTree(notification.body());
        assertThat(event.get("status").asText()).isEqualTo("confirmed");
        assertThat(event.get("transactionId").asText()).isNotBlank();
        assertThat(notification.messageAttributes().get("status").stringValue()).isEqualTo("confirmed");
        assertThat(notification.messageAttributes().get("operaton-business-key").stringValue())
                .isEqualTo(orderId);

        // the audit queue has no raw delivery: it receives the SNS envelope
        JsonNode envelope = JSON.readTree(awaitMessage("order-audit", orderId).body());
        assertThat(envelope.get("Type").asText()).isEqualTo("Notification");
        assertThat(envelope.get("Subject").asText()).isEqualTo("Order confirmed");
        assertThat(envelope.get("Message").asText()).contains(orderId);

        assertThat(endedAt(orderId)).isEqualTo("End_Confirmed");
        assertThat(depth("order-placed")).isZero();
    }

    @Test
    void orderAboveTheLimitIsRejected() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        place("{\"orderId\":\"%s\",\"amount\":5000,\"customer\":\"bob\"}".formatted(orderId));

        Message notification = awaitMessage("order-notifications", orderId);

        JsonNode event = JSON.readTree(notification.body());
        assertThat(event.get("status").asText()).isEqualTo("rejected");
        assertThat(event.has("transactionId")).isFalse();
        assertThat(endedAt(orderId)).isEqualTo("End_Rejected");
    }

    @Test
    void messageThatIsNotAnOrderGoesToTheDeadLetterQueue() {
        place("this is not json");

        Message dead = awaitMessage("order-placed-dlq", "this is not json");

        assertThat(dead.messageAttributes().get("x-dlq-reason").stringValue()).contains("not valid JSON");
        assertThat(dead.messageAttributes().get("x-dlq-subscription").stringValue())
                .isEqualTo("orders");
        assertThat(depth("order-placed")).isZero();
    }

    private static void place(String body) {
        sqs.sendMessage(b -> b.queueUrl(url("order-placed")).messageBody(body));
    }

    private static String url(String queue) {
        return sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
    }

    private static int depth(String queue) {
        return sqs
                .getQueueAttributes(b -> b.queueUrl(url(queue))
                        .attributeNamesWithStrings(
                                "ApproximateNumberOfMessages", "ApproximateNumberOfMessagesNotVisible"))
                .attributesAsStrings()
                .values()
                .stream()
                .mapToInt(Integer::parseInt)
                .sum();
    }

    /** Receives (and deletes) messages of the queue until one contains the text. */
    private static Message awaitMessage(String queue, String text) {
        String url = url(queue);
        List<Message> found = new ArrayList<>();
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            sqs.receiveMessage(b -> b.queueUrl(url)
                            .maxNumberOfMessages(10)
                            .waitTimeSeconds(1)
                            .messageAttributeNames("All")
                            .messageSystemAttributeNames(MessageSystemAttributeName.ALL))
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
