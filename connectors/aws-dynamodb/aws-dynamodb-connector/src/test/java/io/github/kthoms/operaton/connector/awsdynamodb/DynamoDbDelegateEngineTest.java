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

/** The delegates run from BPMN in an embedded engine against LocalStack. */
class DynamoDbDelegateEngineTest extends AbstractDynamoDbEngineTest {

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
                                "shipmentId", AttributeValue.builder().s("D-1").build(),
                                "seq", AttributeValue.builder().n(number).build())));
            }
        }
    }

    @Test
    void allFiveDelegatesWriteTheirResultsAsVariables() {
        deploy("dynamodb-delegates");

        ProcessInstance instance = start(
                "dynamodb-delegates",
                Map.of(
                        "tracking",
                        tracking,
                        "events",
                        events,
                        "shipmentId",
                        "D-1",
                        "item",
                        Map.of("shipmentId", "D-1", "status", "CREATED"),
                        "newStatus",
                        "IN_TRANSIT"));

        // get ran after put and before update
        assertThat(historic(instance, "dynamodbFound")).isEqualTo(true);
        assertThat(historic(instance, "dynamodbItemJson")).isEqualTo("{\"shipmentId\":\"D-1\",\"status\":\"CREATED\"}");
        // update with prefix 'upd' returned the old values
        assertThat(historic(instance, "updAttributesJson"))
                .isEqualTo("{\"shipmentId\":\"D-1\",\"status\":\"CREATED\"}");
        assertThat(historic(instance, "dynamodbCount")).isEqualTo(2);
        assertThat(historic(instance, "dynamodbTruncated")).isEqualTo(true);
        assertThat(historic(instance, "dynamodbNextKeyJson")).isEqualTo("{\"seq\":2,\"shipmentId\":\"D-1\"}");
        assertThat((String) historic(instance, "dynamodbItemsJson")).startsWith("[{\"seq\":1,");
        // delete ran last and returned the updated item
        assertThat(historic(instance, "dynamodbExisted")).isEqualTo(true);
        assertThat(historic(instance, "dynamodbPreviousItemJson"))
                .isEqualTo("{\"shipmentId\":\"D-1\",\"status\":\"IN_TRANSIT\"}");
        assertThat(rawItem(tracking, "D-1")).isNull();
    }

    @Test
    void aDelegateRaisesTheMappedBpmnErrorWhenTheConditionFails() {
        deploy("dynamodb-delegate-condition");
        Map<String, Object> variables =
                Map.of("tracking", tracking, "item", Map.of("shipmentId", "D-2", "status", "CREATED"));

        ProcessInstance first = start("dynamodb-delegate-condition", variables);
        ProcessInstance second = start("dynamodb-delegate-condition", variables);

        assertThat(ended(first, "end")).isTrue();
        assertThat(ended(second, "duplicate")).isTrue();
    }

    @Test
    void aLocalVariableNamedLikeACredentialIsRefusedWithoutEchoingItsValue() {
        deploy("dynamodb-delegate-refused");

        assertThatThrownBy(() -> start("dynamodb-delegate-refused", Map.of("tracking", tracking, "shipmentId", "D-3")))
                .hasStackTraceContaining("the local variable 'token' is refused as input")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("s3cr3t-value"));
    }
}
