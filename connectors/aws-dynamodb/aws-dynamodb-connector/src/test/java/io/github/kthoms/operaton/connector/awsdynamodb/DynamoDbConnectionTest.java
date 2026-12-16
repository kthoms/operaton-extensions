/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnection.QueryResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;

/** The operations of one connection against LocalStack, on the Java API. */
class DynamoDbConnectionTest {

    static DynamoDbConnectionRegistry registry;
    static DynamoDbConnection connection;
    static String table;
    static String events;

    @BeforeAll
    static void connect() {
        LocalStackSupport.ensureStarted();
        registry = LocalStackSupport.registry(LocalStackSupport.connectionConfig());
        connection = registry.connection("t");
        table = LocalStackSupport.newTable(false);
        events = LocalStackSupport.newTable(true);
    }

    @AfterAll
    static void close() {
        registry.close();
    }

    private static Map<String, Object> key(String id) {
        return Map.of("shipmentId", id);
    }

    @Test
    void putThenGetReturnsEveryValueType() {
        Map<String, Object> item = Map.of(
                "shipmentId",
                "T-1",
                "address",
                Map.of("city", "Hamburg", "zip", "20095"),
                "parcels",
                List.of(Map.of("weightKg", 2.5), Map.of("weightKg", 10L)),
                "labels",
                java.util.Set.of("express", "fragile"),
                "fragile",
                true,
                "note",
                "",
                "attachment",
                new byte[] {1, 2, 3});

        assertThat(connection.put(table, item, null, null, null, false)).isEmpty();
        Map<String, Object> read =
                connection.get(table, key("T-1"), true, null, null).orElseThrow();

        assertThat(read.get("address")).isEqualTo(Map.of("city", "Hamburg", "zip", "20095"));
        assertThat(read.get("parcels")).isEqualTo(List.of(Map.of("weightKg", 2.5), Map.of("weightKg", 10L)));
        assertThat(read.get("labels")).isEqualTo(List.of("express", "fragile"));
        assertThat(read.get("fragile")).isEqualTo(true);
        assertThat(read.get("note")).isEqualTo("");
        assertThat(read.get("attachment")).isEqualTo("AQID");
        assertThat(read.keySet())
                .containsExactly("address", "attachment", "fragile", "labels", "note", "parcels", "shipmentId");
    }

    @Test
    void getOfAnUnknownKeyIsEmptyAndAProjectionReturnsOnlyTheNamedAttributes() {
        assertThat(connection.get(table, key("T-missing"), false, null, null)).isEmpty();
        connection.put(table, Map.of("shipmentId", "T-2", "status", "NEW", "carrier", "DHL"), null, null, null, false);

        Map<String, Object> projected = connection
                .get(table, key("T-2"), false, "#s, carrier", Map.of("#s", "status"))
                .orElseThrow();

        assertThat(projected).isEqualTo(Map.of("status", "NEW", "carrier", "DHL"));
    }

    @Test
    void putCanReturnTheReplacedItem() {
        connection.put(table, Map.of("shipmentId", "T-3", "status", "NEW"), null, null, null, false);

        var previous = connection.put(table, Map.of("shipmentId", "T-3", "status", "SENT"), null, null, null, true);

        assertThat(previous).contains(Map.of("shipmentId", "T-3", "status", "NEW"));
        assertThat(connection.put(table, Map.of("shipmentId", "T-3b"), null, null, null, true))
                .isEmpty();
    }

    @Test
    void aConditionalPutFailsWithTheConditionFailedException() {
        connection.put(table, Map.of("shipmentId", "T-4", "version", 1L), null, null, null, false);

        assertThatThrownBy(() -> connection.put(
                        table,
                        Map.of("shipmentId", "T-4", "version", 2L),
                        "attribute_not_exists(shipmentId)",
                        null,
                        null,
                        false))
                .isInstanceOf(DynamoDbConditionFailedException.class)
                .hasMessageContaining("Cannot put an item into table " + table)
                .hasMessageContaining("ConditionalCheckFailed");
        assertThat(connection.get(table, key("T-4"), true, null, null).orElseThrow())
                .containsEntry("version", 1L);
    }

    @Test
    void updateAppliesTheExpressionAndHonoursItsCondition() {
        connection.put(table, Map.of("shipmentId", "T-5", "version", 1L, "status", "NEW"), null, null, null, false);

        var updated = connection.update(
                table,
                key("T-5"),
                "SET #s = :s, version = version + :one",
                "version = :v",
                Map.of("#s", "status"),
                Map.of(":s", "SENT", ":one", 1, ":v", 1),
                ReturnValue.ALL_NEW);

        assertThat(updated).contains(Map.of("shipmentId", "T-5", "version", 2L, "status", "SENT"));
        assertThatThrownBy(() -> connection.update(
                        table,
                        key("T-5"),
                        "SET version = version + :one",
                        "version = :v",
                        null,
                        Map.of(":one", 1, ":v", 1),
                        ReturnValue.NONE))
                .isInstanceOf(DynamoDbConditionFailedException.class);
        assertThat(connection.update(
                        table, key("T-5"), "SET note = :n", null, null, Map.of(":n", "x"), ReturnValue.NONE))
                .isEmpty();
        assertThat(connection.update(
                        table, key("T-5"), "SET note = :n", null, null, Map.of(":n", "y"), ReturnValue.UPDATED_OLD))
                .contains(Map.of("note", "x"));
    }

    @Test
    void deleteReturnsTheOldItemIsIdempotentAndHonoursItsCondition() {
        connection.put(table, Map.of("shipmentId", "T-6", "status", "NEW"), null, null, null, false);

        assertThatThrownBy(() -> connection.delete(
                        table, key("T-6"), "#s = :s", Map.of("#s", "status"), Map.of(":s", "DELIVERED"), true))
                .isInstanceOf(DynamoDbConditionFailedException.class)
                .hasMessageContaining("Cannot delete an item of table " + table);
        assertThat(connection.delete(table, key("T-6"), "#s = :s", Map.of("#s", "status"), Map.of(":s", "NEW"), true))
                .contains(Map.of("shipmentId", "T-6", "status", "NEW"));
        assertThat(connection.delete(table, key("T-6"), null, null, null, true)).isEmpty();
        assertThat(connection.delete(table, key("T-6"), null, null, null, false))
                .isEmpty();
    }

    private static void putEvents(String shipment, int count) {
        for (int seq = 1; seq <= count; seq++) {
            connection.put(
                    events,
                    Map.of("shipmentId", shipment, "seq", seq, "kind", seq % 2 == 0 ? "even" : "odd"),
                    null,
                    null,
                    null,
                    false);
        }
    }

    private static QueryResult query(
            String shipment, String filter, boolean forward, Map<String, Object> start, int max) {
        Map<String, Object> values = new java.util.HashMap<>(Map.of(":id", shipment));
        if (filter != null) {
            values.put(":k", "even");
        }
        return connection.query(
                events, null, "shipmentId = :id", filter, null, null, values, forward, true, start, max);
    }

    @Test
    void queryFollowsTheKeyOrderAndPagesThroughTheResultInBoundedChunks() {
        putEvents("Q-1", 25);

        QueryResult firstPage = query("Q-1", null, true, null, 10);
        assertThat(firstPage.items()).hasSize(10);
        assertThat(firstPage.items().get(0)).containsEntry("seq", 1L);
        assertThat(firstPage.nextKey()).isEqualTo(Map.of("shipmentId", "Q-1", "seq", 10L));

        List<Object> seqs = new ArrayList<>();
        Map<String, Object> next = null;
        int pages = 0;
        do {
            QueryResult page = query("Q-1", null, true, next, 10);
            page.items().forEach(item -> seqs.add(item.get("seq")));
            next = page.nextKey();
            pages++;
        } while (next != null);

        assertThat(seqs).hasSize(25).first().isEqualTo(1L);
        assertThat(seqs.get(24)).isEqualTo(25L);
        assertThat(pages).isEqualTo(3);
        assertThat(query("Q-1", null, false, null, 1).items().get(0)).containsEntry("seq", 25L);
    }

    @Test
    void queryAppliesFiltersAndSortKeyConditionsAndReportsAnExhaustedResult() {
        putEvents("Q-2", 10);

        QueryResult filtered = query("Q-2", "kind = :k", true, null, 100);
        assertThat(filtered.items()).hasSize(5);
        assertThat(filtered.nextKey()).isNull();

        QueryResult ranged = connection.query(
                events,
                null,
                "shipmentId = :id AND seq BETWEEN :a AND :b",
                null,
                "seq",
                null,
                Map.of(":id", "Q-2", ":a", 3, ":b", 5),
                true,
                false,
                null,
                100);
        assertThat(ranged.items()).containsExactly(Map.of("seq", 3L), Map.of("seq", 4L), Map.of("seq", 5L));
        assertThat(query("Q-none", null, true, null, 100).items()).isEmpty();
    }

    @Test
    void queryBoundsAreEnforced() {
        putEvents("Q-4", 3);
        assertThatThrownBy(() -> query("Q-1", null, true, null, 0))
                .hasMessageContaining("maxItems must be between 1 and 10000, was 0");
        assertThatThrownBy(() -> query("Q-1", null, true, null, 10_001))
                .hasMessageContaining("maxItems must be between 1 and 10000, was 10001");
        assertThat(query("Q-4", null, true, null, 10_000).items()).hasSize(3);
    }

    @Test
    void queryFailsWhenTheItemsReadExceedTheByteBound() {
        putEvents("Q-3", 5);
        DynamoDbConnectionConfig config = LocalStackSupport.connectionConfig();
        config.setMaxResponseBytes(60);
        try (DynamoDbConnectionRegistry small = LocalStackSupport.registry(config)) {
            assertThatThrownBy(() -> small.connection("t")
                            .query(
                                    events,
                                    null,
                                    "shipmentId = :id",
                                    null,
                                    null,
                                    null,
                                    Map.of(":id", "Q-3"),
                                    true,
                                    true,
                                    null,
                                    100))
                    .isInstanceOf(DynamoDbConnectorException.class)
                    .hasMessageContaining("the items read exceed 60 bytes")
                    .hasMessageContaining("max-response-bytes");
        }
    }

    @Test
    void failuresNameTheOperationTheTableAndTheAwsErrorCode() {
        assertThatThrownBy(() -> connection.get("no-such-table", key("x"), false, null, null))
                .isInstanceOf(DynamoDbConnectorException.class)
                .hasMessageContaining(
                        "Cannot get an item of table no-such-table: ResourceNotFoundException (HTTP 400)");
        assertThatThrownBy(() -> connection.update(table, key("x"), "SET broken", null, null, null, ReturnValue.NONE))
                .hasMessageContaining("Cannot update an item of table " + table + ": ValidationException (HTTP 400)");
        assertThatThrownBy(() -> connection.put(table, Map.of("shipmentId", new Object()), null, null, null, false))
                .hasMessageContaining("item.shipmentId has the type java.lang.Object");
    }

    @Test
    void theConfigurationHandedOutIsACopy() {
        DynamoDbConnectionConfig copy = connection.config();
        copy.setMaxItems(5);

        assertThat(connection.config().getMaxItems()).isEqualTo(100);
        assertThat(connection.name()).isEqualTo("t");
    }
}
