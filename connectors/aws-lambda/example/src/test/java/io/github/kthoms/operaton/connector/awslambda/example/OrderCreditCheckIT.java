/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.FunctionCode;
import software.amazon.awssdk.services.lambda.model.Runtime;

/**
 * Runs the order process end to end against PostgreSQL and Lambda (LocalStack). The functions are
 * the same files that compose.yaml deploys, from {@code localstack/functions}.
 */
@SpringBootTest
@Testcontainers
class OrderCreditCheckIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static LocalStackContainer lambda =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices("lambda", "logs");

    @DynamicPropertySource
    static void lambdaProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.aws-lambda.connections.orders.";
        registry.add(prefix + "endpoint", () -> lambda.getEndpoint().toString());
        registry.add(prefix + "region", lambda::getRegion);
        registry.add(prefix + "access-key", lambda::getAccessKey);
        registry.add(prefix + "secret-key", lambda::getSecretKey);
    }

    @Autowired
    OrderService orders;

    @Autowired
    HistoryService historyService;

    @BeforeAll
    static void deployFunctions() throws IOException {
        try (LambdaClient admin = LambdaClient.builder()
                .endpointOverride(lambda.getEndpoint())
                .region(Region.of(lambda.getRegion()))
                .credentialsProvider(credentials())
                .build()) {
            for (String function : new String[] {"credit-check", "notify-warehouse"}) {
                byte[] code = zip(Path.of("localstack/functions", function, "handler.py"));
                admin.createFunction(b -> b.functionName(function)
                        .runtime(Runtime.PYTHON3_12)
                        .handler("handler.handler")
                        .timeout(10)
                        .role("arn:aws:iam::000000000000:role/lambda-role")
                        .code(FunctionCode.builder()
                                .zipFile(SdkBytes.fromByteArray(code))
                                .build()));
                admin.waiter().waitUntilFunctionActiveV2(b -> b.functionName(function));
            }
        }
    }

    @Test
    void orderWithinTheCreditLimitIsAcceptedAndTheWarehouseIsNotified() {
        String processInstanceId = orders.submit("order-1001", "ACME", 250);

        assertThat(endEvent(processInstanceId)).isEqualTo("accepted");
        assertThat(variable(processInstanceId, "creditDecision"))
                .asString()
                .contains("\"approved\": true")
                .contains("\"remainingCredit\": 750");
        assertThat(variable(processInstanceId, "warehouseRequestId")).asString().isNotBlank();
        // the warehouse function runs asynchronously: its log line proves the call arrived
        try (CloudWatchLogsClient logs = CloudWatchLogsClient.builder()
                .endpointOverride(lambda.getEndpoint())
                .region(Region.of(lambda.getRegion()))
                .credentialsProvider(credentials())
                .build()) {
            await().atMost(Duration.ofSeconds(90))
                    .pollInterval(Duration.ofSeconds(2))
                    .untilAsserted(() -> assertThat(
                                    logs.filterLogEvents(b -> b.logGroupName("/aws/lambda/notify-warehouse")
                                                    .filterPattern("\"PICK order=order-1001 customer=ACME\""))
                                            .events())
                            .isNotEmpty());
        }
    }

    @Test
    void orderAboveTheCreditLimitIsRejectedThroughTheBpmnError() {
        String processInstanceId = orders.submit("order-1002", "ACME", 5000);

        assertThat(endEvent(processInstanceId)).isEqualTo("rejected");
        assertThat(variable(processInstanceId, "rejectionReason"))
                .asString()
                .contains("credit limit of 1000 exceeded by order order-1002 (5000)");
        assertThat(variable(processInstanceId, "warehouseRequestId")).isNull();
    }

    @Test
    void aCrashingFunctionIsNotMistakenForARejection() {
        // the function has no limit for an unknown customer: it fails with a KeyError, a bug the process must show
        String processInstanceId = orders.submit("order-1003", "UNKNOWN", 100);

        assertThat(endEvent(processInstanceId)).isEqualTo("failed");
        assertThat(variable(processInstanceId, "failureCode")).isEqualTo("KeyError");
        assertThat(variable(processInstanceId, "failureReason")).asString().contains("UNKNOWN");
        assertThat(variable(processInstanceId, "rejectionReason")).isNull();
        assertThat(variable(processInstanceId, "warehouseRequestId")).isNull();
    }

    private String endEvent(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .activityType("noneEndEvent")
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("The process instance did not reach an end event"));
    }

    private Object variable(String processInstanceId, String name) {
        HistoricVariableInstance value = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private static StaticCredentialsProvider credentials() {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(lambda.getAccessKey(), lambda.getSecretKey()));
    }

    private static byte[] zip(Path handler) throws IOException {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("handler.py"));
            zip.write(Files.readAllBytes(handler));
            zip.closeEntry();
            zip.finish();
            return bytes.toByteArray();
        }
    }
}
