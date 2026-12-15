/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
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
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/** Runs the shipment tracking process end to end against PostgreSQL and DynamoDB (LocalStack). */
@SpringBootTest
@Testcontainers
class ShipmentTrackingIT {

    static final String TABLE = "shipment-tracking";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static LocalStackContainer dynamodb =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices("dynamodb");

    @DynamicPropertySource
    static void dynamoDbProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.aws-dynamodb.connections.shipments.";
        registry.add(prefix + "endpoint", () -> dynamodb.getEndpoint().toString());
        registry.add(prefix + "region", dynamodb::getRegion);
        registry.add(prefix + "access-key", dynamodb::getAccessKey);
        registry.add(prefix + "secret-key", dynamodb::getSecretKey);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    static DynamoDbClient admin;

    @BeforeAll
    static void createTable() {
        admin = DynamoDbClient.builder()
                .endpointOverride(dynamodb.getEndpoint())
                .region(Region.of(dynamodb.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(dynamodb.getAccessKey(), dynamodb.getSecretKey())))
                .build();
        admin.createTable(b -> b.tableName(TABLE)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(
                        AttributeDefinition.builder()
                                .attributeName("shipmentId")
                                .attributeType(ScalarAttributeType.S)
                                .build(),
                        AttributeDefinition.builder()
                                .attributeName("entry")
                                .attributeType(ScalarAttributeType.S)
                                .build())
                .keySchema(
                        KeySchemaElement.builder()
                                .attributeName("shipmentId")
                                .keyType(KeyType.HASH)
                                .build(),
                        KeySchemaElement.builder()
                                .attributeName("entry")
                                .keyType(KeyType.RANGE)
                                .build()));
        admin.waiter().waitUntilTableExists(b -> b.tableName(TABLE));
    }

    private ProcessInstance scan(
            String shipmentId, String location, String status, String scannedAt, Long expectedVersion) {
        Map<String, Object> variables = new HashMap<>(
                Map.of("shipmentId", shipmentId, "location", location, "status", status, "scannedAt", scannedAt));
        if (expectedVersion != null) {
            variables.put("expectedVersion", expectedVersion);
        }
        return runtimeService.startProcessInstanceByKey("shipment-tracking", variables);
    }

    private HistoricProcessInstance finished(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        return historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private Object variable(ProcessInstance instance, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private Map<String, AttributeValue> state(String shipmentId) {
        return admin.getItem(b -> b.tableName(TABLE)
                        .consistentRead(true)
                        .key(Map.of(
                                "shipmentId",
                                        AttributeValue.builder().s(shipmentId).build(),
                                "entry", AttributeValue.builder().s("STATE").build())))
                .item();
    }

    private QueryResponse scans(String shipmentId) {
        return admin.query(b -> b.tableName(TABLE)
                .consistentRead(true)
                .keyConditionExpression("shipmentId = :id AND begins_with(entry, :scan)")
                .expressionAttributeValues(Map.of(
                        ":id", AttributeValue.builder().s(shipmentId).build(),
                        ":scan", AttributeValue.builder().s("SCAN#").build())));
    }

    @Test
    void aNewShipmentIsRegisteredAndLaterScansUpdateItsState() {
        ProcessInstance first = scan("S-1001", "Hamburg", "IN_TRANSIT", "2026-03-01T08:00:00Z", null);

        assertThat(finished(first).getEndActivityId()).isEqualTo("shipmentTracked");
        assertThat(variable(first, "known")).isEqualTo(false);
        assertThat(variable(first, "scanCount")).isEqualTo(1);
        assertThat(state("S-1001"))
                .containsEntry(
                        "status", AttributeValue.builder().s("IN_TRANSIT").build())
                .containsEntry("location", AttributeValue.builder().s("Hamburg").build())
                .containsEntry("version", AttributeValue.builder().n("1").build());

        ProcessInstance second = scan("S-1001", "Berlin", "DELIVERED", "2026-03-02T09:30:00Z", null);

        assertThat(finished(second).getEndActivityId()).isEqualTo("shipmentTracked");
        assertThat(variable(second, "known")).isEqualTo(true);
        assertThat(variable(second, "newVersion")).isEqualTo(2L);
        assertThat(variable(second, "scanCount")).isEqualTo(2);
        assertThat(variable(second, "latestLocation")).isEqualTo("Berlin");
        assertThat(state("S-1001"))
                .containsEntry("status", AttributeValue.builder().s("DELIVERED").build())
                .containsEntry("version", AttributeValue.builder().n("2").build());
        assertThat(scans("S-1001").count()).isEqualTo(2);
    }

    @Test
    void aStaleScannerIsRejectedAndChangesNothing() {
        scan("S-2002", "Hamburg", "IN_TRANSIT", "2026-03-01T08:00:00Z", null);
        scan("S-2002", "Berlin", "IN_TRANSIT", "2026-03-02T09:30:00Z", null);

        // the scanner still holds version 1; the shipment is at version 2
        ProcessInstance stale = scan("S-2002", "Munich", "DELIVERED", "2026-03-03T10:00:00Z", 1L);

        assertThat(finished(stale).getEndActivityId()).isEqualTo("updateRejected");
        assertThat(state("S-2002"))
                .containsEntry("location", AttributeValue.builder().s("Berlin").build())
                .containsEntry(
                        "status", AttributeValue.builder().s("IN_TRANSIT").build())
                .containsEntry("version", AttributeValue.builder().n("2").build());
        assertThat(scans("S-2002").count()).isEqualTo(2);
    }
}
