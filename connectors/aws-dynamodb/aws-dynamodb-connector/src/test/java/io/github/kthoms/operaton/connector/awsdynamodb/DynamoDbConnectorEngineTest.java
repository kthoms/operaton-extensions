/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** The connectors run from BPMN in an embedded engine against LocalStack. */
class DynamoDbConnectorEngineTest extends AbstractDynamoDbEngineTest {

    static String tracking;
    static String events;

    @BeforeAll
    static void createTables() {
        tracking = LocalStackSupport.newTable(false);
        events = LocalStackSupport.newTable(true);
        try (DynamoDbClient admin = LocalStackSupport.admin()) {
            for (int seq = 1; seq <= 3; seq++) {
                String number = String.valueOf(seq);
                admin.putItem(b -> b.tableName(events)
                        .item(Map.of(
                                "shipmentId",
                                        AttributeValue.builder().s("S-100").build(),
                                "seq", AttributeValue.builder().n(number).build(),
                                "event",
                                        AttributeValue.builder()
                                                .s("event-" + number)
                                                .build())));
            }
        }
    }

    private static Map<String, Object> shipment(String id, String status, long version) {
        return Map.of("shipmentId", id, "status", status, "version", version);
    }

    @Test
    void putGetUpdateQueryAndDeleteFromBpmn() {
        deploy("dynamodb-roundtrip");

        ProcessInstance instance = start(
                "dynamodb-roundtrip",
                Map.of(
                        "tracking",
                        tracking,
                        "events",
                        events,
                        "shipmentId",
                        "S-100",
                        "item",
                        shipment("S-100", "CREATED", 1L),
                        "newStatus",
                        "IN_TRANSIT"));

        assertThat(historic(instance, "found")).isEqualTo(true);
        assertThat(historic(instance, "status")).isEqualTo("CREATED");
        assertThat(historic(instance, "itemJson"))
                .isEqualTo("{\"shipmentId\":\"S-100\",\"status\":\"CREATED\",\"version\":1}");
        assertThat(historic(instance, "updatedStatus")).isEqualTo("IN_TRANSIT");
        assertThat(historic(instance, "updatedVersion")).isEqualTo(2L);
        // newest first, two of the three events: more to read
        assertThat(historic(instance, "count")).isEqualTo(2);
        assertThat(historic(instance, "truncated")).isEqualTo(true);
        assertThat(historic(instance, "firstSeq")).isEqualTo(3L);
        assertThat(historic(instance, "nextKeyJson")).isEqualTo("{\"seq\":2,\"shipmentId\":\"S-100\"}");
        assertThat(historic(instance, "existed")).isEqualTo(true);
        assertThat(historic(instance, "previousStatus")).isEqualTo("IN_TRANSIT");
        assertThat(historic(instance, "foundAfterDelete")).isEqualTo(false);
        assertThat(rawItem(tracking, "S-100")).isNull();
    }

    @Test
    void aFailedConditionIsAMappedBpmnErrorWhenAnErrorCodeIsGiven() {
        deploy("dynamodb-conditional");
        Map<String, Object> variables = Map.of(
                "tracking",
                tracking,
                "shipmentId",
                "S-200",
                "item",
                shipment("S-200", "CREATED", 1L),
                "expectedVersion",
                1L);

        ProcessInstance first = start("dynamodb-conditional", variables);
        // the second worker finds the shipment tracked already; the delete finds it not delivered
        ProcessInstance second = start("dynamodb-conditional", variables);
        ProcessInstance stale = start(
                "dynamodb-conditional",
                Map.of(
                        "tracking",
                        tracking,
                        "shipmentId",
                        "S-201",
                        "item",
                        shipment("S-201", "CREATED", 1L),
                        "expectedVersion",
                        7L));

        assertThat(ended(first, "notDelivered")).isTrue();
        assertThat(ended(second, "duplicate")).isTrue();
        assertThat(ended(stale, "conflict")).isTrue();
        // the first run's update went through (version 1 -> 2), the stale one changed nothing
        assertThat(rawItem(tracking, "S-200").get("version").n()).isEqualTo("2");
        assertThat(rawItem(tracking, "S-201").get("version").n()).isEqualTo("1");
    }

    @Test
    void aFailedConditionWithoutAnErrorCodeFailsTheTask() {
        deploy("dynamodb-condition-unmapped");
        Map<String, Object> variables = Map.of("tracking", tracking, "item", shipment("S-300", "CREATED", 1L));
        start("dynamodb-condition-unmapped", variables);

        assertThatThrownBy(() -> start("dynamodb-condition-unmapped", variables))
                .hasStackTraceContaining(DynamoDbConditionFailedException.class.getName())
                .hasStackTraceContaining("ConditionalCheckFailed")
                .hasStackTraceContaining(tracking);
    }

    @Test
    void aMissingItemIsAnEmptyResultOrAMappedBpmnError() {
        deploy("dynamodb-get-missing", "dynamodb-get-missing-plain");
        Map<String, Object> variables = Map.of("tracking", tracking, "shipmentId", "S-nope");

        ProcessInstance plain = start("dynamodb-get-missing-plain", variables);
        ProcessInstance mapped = start("dynamodb-get-missing", variables);

        assertThat(historic(plain, "found")).isEqualTo(false);
        assertThat(historic(plain, "item")).isNull();
        assertThat(ended(mapped, "unknown")).isTrue();
    }

    @Test
    void invalidCallsFailLoudlyWithContext() {
        deploy(
                "dynamodb-unknown-parameter",
                "dynamodb-unknown-connection",
                "dynamodb-missing-table",
                "dynamodb-missing-key");
        Map<String, Object> variables = Map.of("tracking", tracking, "shipmentId", "S-1");

        assertThatThrownBy(() -> start("dynamodb-unknown-parameter", variables))
                .hasStackTraceContaining("aws-dynamodb-get: unknown parameter 'url'")
                .hasStackTraceContaining("accepted: [connection, consistentRead");
        assertThatThrownBy(() -> start("dynamodb-unknown-connection", variables))
                .hasStackTraceContaining("Unknown DynamoDB connection 'nope'")
                .hasStackTraceContaining("shipments");
        assertThatThrownBy(() -> start("dynamodb-missing-table", variables))
                .hasStackTraceContaining(DynamoDbConnectorException.class.getName())
                .hasStackTraceContaining("Cannot get an item of table no-such-table")
                .hasStackTraceContaining("ResourceNotFoundException (HTTP 400)");
        assertThatThrownBy(() -> start("dynamodb-missing-key", variables))
                .hasStackTraceContaining("aws-dynamodb-get: parameter 'key' is required and must not be empty");
    }
}
