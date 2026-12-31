/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.shopify.Fixture.PATH;
import static io.github.kthoms.operaton.connector.shopify.Fixture.SECRET;
import static io.github.kthoms.operaton.connector.shopify.Fixture.TOKEN;
import static io.github.kthoms.operaton.connector.shopify.Fixture.data;
import static io.github.kthoms.operaton.connector.shopify.Fixture.graphqlError;
import static io.github.kthoms.operaton.connector.shopify.Fixture.json;
import static io.github.kthoms.operaton.connector.shopify.Fixture.order;
import static io.github.kthoms.operaton.connector.shopify.Fixture.params;
import static io.github.kthoms.operaton.connector.shopify.Fixture.sign;
import static io.github.kthoms.operaton.connector.shopify.Fixture.throttled;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation against WireMock with answers in the shapes of the Shopify Admin GraphQL API reference:
 * the request that reaches Shopify (endpoint, headers, document, variables), the result map, user errors,
 * top-level errors, the cost-based throttling, the HTTP error statuses and the webhook signature check.
 */
class ShopifyClientTest {

    private static WireMockServer wiremock;
    private Fixture.RecordingSleeper sleeper;
    private ShopifyClient client;

    @BeforeAll
    static void startWireMock() {
        wiremock = new WireMockServer(wireMockConfig().dynamicPort());
        wiremock.start();
    }

    @AfterAll
    static void stopWireMock() {
        wiremock.stop();
    }

    @BeforeEach
    void reset() {
        wiremock.resetAll();
        sleeper = new Fixture.RecordingSleeper();
        client = Fixture.client(config(), sleeper, Clock.systemUTC());
    }

    private static ShopifyShopConfig config() {
        return Fixture.shop("http://localhost:" + wiremock.port());
    }

    private static String bodyOf(LoggedRequest request) {
        return request.getBodyAsString();
    }

    private List<LoggedRequest> requests() {
        return wiremock.findAll(postRequestedFor(urlEqualTo(PATH)));
    }

    // --- reads ------------------------------------------------------------------------------------

    @Test
    void getOrderPostsTheQueryWithTheTokenAndReturnsTheOrder() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(200, data("{\"order\":" + order("1001", "#1001", "ada@example.com") + "}"))));

        Map<String, Object> result = client.execute(params("operation", "getOrder", "orderId", "1001"), true);

        assertThat(result)
                .containsEntry("ok", true)
                .containsEntry("operation", "getOrder")
                .containsEntry("id", "gid://shopify/Order/1001")
                .containsEntry("name", "#1001");
        assertThat(result.get("order")).isInstanceOf(Map.class);
        assertThat((String) result.get("orderJson"))
                .startsWith("{\"id\":\"gid://shopify/Order/1001\",\"name\":\"#1001\"")
                .contains("\"amount\":\"49.90\"");
        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo(PATH))
                        .withHeader("X-Shopify-Access-Token", equalTo(TOKEN))
                        .withHeader("Content-Type", equalTo("application/json"))
                        .withRequestBody(matchingJsonPath("$.query", equalTo(ShopifyClient.GET_ORDER)))
                        .withRequestBody(matchingJsonPath("$.variables.id", equalTo("gid://shopify/Order/1001"))));
    }

    @Test
    void aGlobalIdIsSentAsItIsAndAGlobalIdOfAnotherTypeIsRefused() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(200, data("{\"order\":" + order("7", "#7", "a@example.com") + "}"))));

        client.execute(params("operation", "getOrder", "orderId", "gid://shopify/Order/7"), true);
        client.execute(params("operation", "getOrder", "orderId", 7L), true);

        assertThat(requests())
                .hasSize(2)
                .allSatisfy(r -> assertThat(bodyOf(r)).contains("\"variables\":{\"id\":\"gid://shopify/Order/7\"}"));
        assertThatThrownBy(() ->
                        client.execute(params("operation", "getOrder", "orderId", "gid://shopify/Product/7"), true))
                .isInstanceOf(ShopifyException.class)
                .hasMessage("shopify getOrder: 'orderId' must be the global id gid://shopify/Order/<number> or the"
                        + " number alone");
    }

    @Test
    void aMissingOrderIsNotFoundAndCanBecomeABpmnError() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data("{\"order\":null}"))));

        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "404"), true))
                .isInstanceOfSatisfying(ShopifyApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND");
                    assertThat(e.isTechnical()).isFalse();
                })
                .hasMessage("Shopify shopify getOrder (shop 'store') failed: no Order with the given id (NOT_FOUND)");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "getOrder", "orderId", "404", "bpmnErrorCodes", "NOT_FOUND"), true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND"));
    }

    @Test
    void getProductAndGetCustomerReturnTheirObjects() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.query", equalTo(ShopifyClient.GET_PRODUCT)))
                .willReturn(json(
                        200,
                        data("{\"product\":{\"id\":\"gid://shopify/Product/5\",\"title\":\"Mug\","
                                + "\"status\":\"ACTIVE\",\"totalInventory\":12}}"))));
        wiremock.stubFor(
                post(urlEqualTo(PATH))
                        .withRequestBody(matchingJsonPath("$.query", equalTo(ShopifyClient.GET_CUSTOMER)))
                        .willReturn(
                                json(
                                        200,
                                        data(
                                                "{\"customer\":{\"id\":\"gid://shopify/Customer/9\",\"displayName\":"
                                                        + "\"Ada Lovelace\",\"defaultEmailAddress\":{\"emailAddress\":\"ada@example.com\"}}}"))));

        Map<String, Object> product = client.execute(params("operation", "getProduct", "productId", "5"), true);
        Map<String, Object> customer = client.execute(params("operation", "getCustomer", "customerId", "9"), true);

        assertThat(product)
                .containsEntry("id", "gid://shopify/Product/5")
                .containsEntry(
                        "productJson",
                        "{\"id\":\"gid://shopify/Product/5\",\"title\":\"Mug\",\"status\":\"ACTIVE\",\"totalInventory\":12}");
        assertThat(customer).containsEntry("id", "gid://shopify/Customer/9").containsKey("customerJson");
        assertThat(customer).doesNotContainKey("name");
    }

    @Test
    void searchOrdersFollowsTheCursorUpToMaxRecordsAndReportsTruncation() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.variables.after", equalTo("cursor-1")))
                .willReturn(json(200, data(page(3, 4, true, "cursor-2")))));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(equalToJson("{\"variables\":{\"after\":null}}", true, true))
                .willReturn(json(200, data(page(1, 2, true, "cursor-1")))));

        Map<String, Object> result = client.execute(
                params(
                        "operation", "searchOrders",
                        "query", "financial_status:paid tag:'b2b'",
                        "sortKey", "CREATED_AT",
                        "reverse", "true",
                        "maxRecords", 4),
                true);

        assertThat(result).containsEntry("orderCount", 4).containsEntry("truncated", true);
        assertThat((String) result.get("ordersJson")).startsWith("[{\"id\":\"gid://shopify/Order/1\"");
        List<LoggedRequest> requests = requests();
        assertThat(requests).hasSize(2);
        assertThat(bodyOf(requests.get(0)))
                .contains("\"variables\":{\"first\":4,\"after\":null,\"query\":\"financial_status:paid tag:'b2b'\","
                        + "\"sortKey\":\"CREATED_AT\",\"reverse\":true}");
        assertThat(bodyOf(requests.get(1))).contains("\"first\":2,\"after\":\"cursor-1\"");
    }

    @Test
    void searchOrdersWithNoMatchIsAnEmptyResult() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"orders\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false,"
                                + "\"endCursor\":null}}}"))));

        Map<String, Object> result = client.execute(params("operation", "searchOrders", "query", "name:#0"), true);

        assertThat(result)
                .containsEntry("orderCount", 0)
                .containsEntry("ordersJson", "[]")
                .containsEntry("truncated", false);
        assertThat(bodyOf(requests().get(0))).contains("\"first\":50");
    }

    @Test
    void searchOrdersRefusesMaxRecordsAboveTheConfiguredCapAndABadSortKey() {
        assertThatThrownBy(() -> client.execute(params("operation", "searchOrders", "maxRecords", 1001), true))
                .hasMessage("shopify searchOrders: parameter 'maxRecords' must be between 1 and 1000");
        assertThatThrownBy(() -> client.execute(params("operation", "searchOrders", "sortKey", "id desc"), true))
                .hasMessageStartingWith("shopify searchOrders: 'sortKey' must be an OrderSortKeys value");
        assertThat(requests()).isEmpty();
    }

    private static String page(int from, int to, boolean more, String cursor) {
        StringBuilder nodes = new StringBuilder();
        for (int i = from; i <= to; i++) {
            nodes.append(i > from ? "," : "")
                    .append("{\"id\":\"gid://shopify/Order/")
                    .append(i)
                    .append("\",\"name\":\"#")
                    .append(i)
                    .append("\"}");
        }
        return "{\"orders\":{\"nodes\":[" + nodes + "],\"pageInfo\":{\"hasNextPage\":" + more + ",\"endCursor\":\""
                + cursor + "\"}}}";
    }

    // --- writes -----------------------------------------------------------------------------------

    @Test
    void addTagsAndRemoveTagsSendTheTagsAsAListVariable() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"tagsAdd\":{\"node\":{\"id\":\"gid://shopify/Order/1001\"},"
                                + "\"userErrors\":[]},\"tagsRemove\":{\"node\":{\"id\":\"gid://shopify/Order/1001\"},"
                                + "\"userErrors\":[]}}"))));

        Map<String, Object> added = client.execute(
                params("operation", "addTags", "id", "gid://shopify/Order/1001", "tags", "picked, priority"), true);
        Map<String, Object> removed = client.execute(
                params("operation", "removeTags", "id", "gid://shopify/Order/1001", "tags", List.of("new")), true);

        assertThat(added).containsEntry("id", "gid://shopify/Order/1001");
        assertThat(removed).containsEntry("id", "gid://shopify/Order/1001");
        assertThat(bodyOf(requests().get(0)))
                .contains("\"query\":\"" + ShopifyClient.ADD_TAGS + "\"")
                .contains("\"variables\":{\"id\":\"gid://shopify/Order/1001\",\"tags\":[\"picked\",\"priority\"]}");
        assertThat(bodyOf(requests().get(1))).contains("\"tags\":[\"new\"]");
    }

    @Test
    void userErrorsFailTheCallWithoutQuotingShopifysTextAndCanBecomeABpmnError() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"tagsAdd\":{\"node\":null,\"userErrors\":[{\"field\":[\"id\"],"
                                + "\"message\":\"Order ada@example.com does not exist\"}]}}"))));
        Map<String, Object> call = params("operation", "addTags", "id", "gid://shopify/Order/1", "tags", "x");

        assertThatThrownBy(() -> client.execute(call, true))
                .isInstanceOfSatisfying(ShopifyApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("USER_ERROR");
                    assertThat(e.getDetail()).isEqualTo("Order ada@example.com does not exist");
                    assertThat(e.isTechnical()).isFalse();
                })
                .hasMessage("Shopify shopify addTags (shop 'store') was rejected with 1 user error on id")
                .hasMessageNotContaining("ada@example.com");
        call.put("bpmnErrorCodes", List.of("USER_ERROR"));
        assertThatThrownBy(() -> client.execute(call, true)).isInstanceOf(BpmnError.class);
    }

    @Test
    void tagsMustBeGivenAndMustNotContainACommaInsideAListEntry() {
        assertThatThrownBy(() -> client.execute(
                        params("operation", "addTags", "id", "gid://shopify/Order/1", "tags", List.of("a,b")), true))
                .hasMessageContaining("a tag must not contain ','");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "addTags", "id", "gid://shopify/Order/1", "tags", " "), true))
                .hasMessage("shopify addTags: parameter 'tags' needs at least one tag");
        assertThatThrownBy(() -> client.execute(params("operation", "addTags", "id", "1", "tags", "a"), true))
                .hasMessageStartingWith("shopify addTags: 'id' must be the global id of a taggable resource");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "addTags", "id", "gid://shopify/Order/1", "tags", "x".repeat(256)), true))
                .hasMessage("shopify addTags: a tag is longer than 255 characters");
        assertThat(requests()).isEmpty();
    }

    @Test
    void adjustInventorySendsTheIdempotencyKeyDirectiveAndTheCompareQuantity() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(adjusted()))));

        Map<String, Object> result = client.execute(
                params(
                        "operation", "adjustInventory",
                        "inventoryItemId", "31",
                        "locationId", "gid://shopify/Location/51",
                        "delta", -2,
                        "changeFromQuantity", 10,
                        "referenceDocumentUri", "gid://shopify/Order/1001",
                        "idempotencyKey", "order-1001-mug"),
                true);

        assertThat(result)
                .containsEntry("id", "gid://shopify/InventoryAdjustmentGroup/71")
                .containsEntry("createdAt", "2026-11-02T09:20:00Z");
        String body = bodyOf(requests().get(0));
        assertThat(body)
                .contains("@idempotent(key: $idempotencyKey)")
                .contains("\"variables\":{\"input\":{\"name\":\"available\",\"reason\":\"correction\","
                        + "\"referenceDocumentUri\":\"gid://shopify/Order/1001\",\"changes\":[{\"delta\":-2,"
                        + "\"inventoryItemId\":\"gid://shopify/InventoryItem/31\","
                        + "\"locationId\":\"gid://shopify/Location/51\",\"changeFromQuantity\":10}]},"
                        + "\"idempotencyKey\":\"order-1001-mug\"}");
    }

    @Test
    void adjustInventoryWithSkipCompareSendsAnExplicitNullAndRequiresOneOfTheTwo() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(adjusted()))));
        Map<String, Object> base = params(
                "operation", "adjustInventory",
                "inventoryItemId", "31",
                "locationId", "51",
                "delta", 5,
                "reason", "received",
                "idempotencyKey", "k1");

        assertThatThrownBy(() -> client.execute(base, true))
                .hasMessageStartingWith("shopify adjustInventory: parameter 'changeFromQuantity'");
        base.put("skipCompare", true);
        client.execute(base, true);
        assertThat(bodyOf(requests().get(0)))
                .contains("\"reason\":\"received\"")
                .contains("\"changeFromQuantity\":null");
        base.put("changeFromQuantity", 3);
        assertThatThrownBy(() -> client.execute(base, true))
                .hasMessage(
                        "shopify adjustInventory: give either 'changeFromQuantity' or 'skipCompare' = true, not both");
        base.remove("skipCompare");
        base.put("delta", 0);
        assertThatThrownBy(() -> client.execute(base, true))
                .hasMessage("shopify adjustInventory: parameter 'delta' is required and must not be 0");
        base.put("delta", 1);
        base.remove("idempotencyKey");
        assertThatThrownBy(() -> client.execute(base, true))
                .hasMessage("shopify adjustInventory: parameter 'idempotencyKey' is required");
    }

    @Test
    void aStaleCompareQuantityIsAUserErrorWithItsCode() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"inventoryAdjustQuantities\":{\"inventoryAdjustmentGroup\":null,"
                                + "\"userErrors\":[{\"code\":\"CHANGE_FROM_QUANTITY_STALE\",\"field\":[\"input\",\"changes\","
                                + "\"0\",\"changeFromQuantity\"],\"message\":\"The quantity is stale.\"}]}}"))));

        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation", "adjustInventory",
                                "inventoryItemId", "31",
                                "locationId", "51",
                                "delta", -1,
                                "changeFromQuantity", 4,
                                "idempotencyKey", "k2",
                                "bpmnErrorCodes", "CHANGE_FROM_QUANTITY_STALE"),
                        true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("CHANGE_FROM_QUANTITY_STALE"))
                .hasMessage("Shopify shopify adjustInventory (shop 'store') was rejected with 1 user error"
                        + " (CHANGE_FROM_QUANTITY_STALE) on input.changes.0.changeFromQuantity");
    }

    @Test
    void adjustInventoryHonoursAnExplicitQuantityNameAndReasonAndRefusesABadOne() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(adjusted()))));
        Map<String, Object> base = params(
                "operation", "adjustInventory",
                "inventoryItemId", "31",
                "locationId", "51",
                "delta", -1,
                "skipCompare", true,
                "idempotencyKey", "k-1");
        Map<String, Object> custom = new java.util.HashMap<>(base);
        custom.put("quantityName", "damaged");
        custom.put("reason", "received");

        client.execute(custom, true);

        assertThat(bodyOf(requests().get(0))).contains("\"name\":\"damaged\",\"reason\":\"received\"");
        int sent = requests().size();
        Map<String, Object> badReason = new java.util.HashMap<>(base);
        badReason.put("reason", "Bad Reason");
        assertThatThrownBy(() -> client.execute(badReason, true)).isInstanceOf(ShopifyException.class);
        Map<String, Object> badName = new java.util.HashMap<>(base);
        badName.put("quantityName", "Not Valid");
        assertThatThrownBy(() -> client.execute(badName, true)).isInstanceOf(ShopifyException.class);
        assertThat(requests()).hasSize(sent);
    }

    @Test
    void createFulfillmentSendsACustomMessage() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(fulfilled()))));

        client.execute(
                params(
                        "operation", "createFulfillment",
                        "fulfillmentOrderId", "41",
                        "message", "Packed by Anna"),
                true);

        assertThat(bodyOf(requests().get(0))).contains("\"message\":\"Packed by Anna\"");
    }

    private static String adjusted() {
        return "{\"inventoryAdjustQuantities\":{\"inventoryAdjustmentGroup\":{\"id\":"
                + "\"gid://shopify/InventoryAdjustmentGroup/71\",\"createdAt\":\"2026-11-02T09:20:00Z\","
                + "\"reason\":\"Inventory correction\",\"changes\":[{\"name\":\"available\",\"delta\":-2},"
                + "{\"name\":\"on_hand\",\"delta\":-2}]},\"userErrors\":[]}}";
    }

    @Test
    void createFulfillmentSendsTheLineItemsAndTheTracking() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(fulfilled()))));

        Map<String, Object> result = client.execute(
                params(
                        "operation", "createFulfillment",
                        "fulfillmentOrderId", "41",
                        "lineItems", "[{\"id\":\"gid://shopify/FulfillmentOrderLineItem/61\",\"quantity\":2}]",
                        "trackingCompany", "DHL Express",
                        "trackingNumber", "JD014600006200000000",
                        "trackingUrl", "https://www.dhl.com/track?n=JD014600006200000000",
                        "notifyCustomer", true),
                true);

        assertThat(result)
                .containsEntry("id", "gid://shopify/Fulfillment/81")
                .containsEntry("fulfillmentStatus", "SUCCESS");
        assertThat(bodyOf(requests().get(0)))
                .contains("\"variables\":{\"fulfillment\":{\"lineItemsByFulfillmentOrder\":[{\"fulfillmentOrderId\":"
                        + "\"gid://shopify/FulfillmentOrder/41\",\"fulfillmentOrderLineItems\":[{\"id\":"
                        + "\"gid://shopify/FulfillmentOrderLineItem/61\",\"quantity\":2}]}],\"trackingInfo\":{"
                        + "\"company\":\"DHL Express\",\"number\":\"JD014600006200000000\",\"url\":"
                        + "\"https://www.dhl.com/track?n=JD014600006200000000\"},\"notifyCustomer\":true},"
                        + "\"message\":null}");
    }

    @Test
    void aTrackingUrlOnAHttpsHostOrAHttpLoopbackHostIsSent() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(fulfilled()))));

        for (String url : List.of(
                "https://track.example/1Z?n=1&c=dhl#top",
                "http://localhost:8080/track/1Z",
                "http://127.0.0.1/track/1Z",
                "http://[::1]:8080/track/1Z")) {
            wiremock.resetRequests();
            client.execute(
                    params(
                            "operation", "createFulfillment",
                            "fulfillmentOrderId", "41",
                            "trackingNumber", "1Z",
                            "trackingUrl", url),
                    true);
            assertThat(requests()).hasSize(1);
            assertThat(bodyOf(requests().get(0))).contains("\"url\":\"" + url + "\"");
        }
    }

    @Test
    void createFulfillmentIsNotRetriedAfterAServerErrorUnlessUnsafeRetriesAreOn() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("5xx")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(503, "{\"errors\":\"Service Unavailable\"}"))
                .willSetStateTo("up"));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("5xx")
                .whenScenarioStateIs("up")
                .willReturn(json(200, data(fulfilled()))));
        Map<String, Object> call = params("operation", "createFulfillment", "fulfillmentOrderId", "41");

        assertThatThrownBy(() -> client.execute(call, true))
                .isInstanceOf(ShopifyApiException.class)
                .hasMessage("Shopify shopify createFulfillment (shop 'store') failed with HTTP 503 (Shopify server"
                        + " error)");
        assertThat(requests()).hasSize(1);

        wiremock.resetRequests();
        wiremock.setScenarioState("5xx", Scenario.STARTED);
        ShopifyShopConfig unsafe = config();
        unsafe.setRetryUnsafeOperations(true);
        Map<String, Object> result =
                Fixture.client(unsafe, sleeper, Clock.systemUTC()).execute(call, true);
        assertThat(result).containsEntry("id", "gid://shopify/Fulfillment/81");
        assertThat(requests()).hasSize(2);
    }

    @Test
    void aConfirmedFulfillmentWhoseAnswerCannotBeReadCompletesAndLeavesTheResultsUnset() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"fulfillmentCreate\":{\"fulfillment\":{\"id\":42,\"status\":null},"
                                + "\"userErrors\":[]}}"))));

        Map<String, Object> result =
                client.execute(params("operation", "createFulfillment", "fulfillmentOrderId", "41"), true);

        assertThat(result).containsEntry("ok", true).doesNotContainKeys("id", "fulfillmentStatus");
    }

    @Test
    void lineItemsAreCheckedBeforeTheCall() {
        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation",
                                "createFulfillment",
                                "fulfillmentOrderId",
                                "41",
                                "lineItems",
                                List.of(Map.of("id", "61", "qty", 1))),
                        true))
                .hasMessage("shopify createFulfillment: an entry of 'lineItems' has an unknown key; known keys: [id,"
                        + " quantity]");
        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation",
                                "createFulfillment",
                                "fulfillmentOrderId",
                                "41",
                                "lineItems",
                                List.of(Map.of("id", "61", "quantity", 0))),
                        true))
                .hasMessage(
                        "shopify createFulfillment lineItems: parameter 'quantity' must be between 1 and 2147483647");
        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation",
                                "createFulfillment",
                                "fulfillmentOrderId",
                                "41",
                                "trackingUrl",
                                "https://t.example"),
                        true))
                .hasMessage("shopify createFulfillment: 'trackingCompany' and 'trackingUrl' need 'trackingNumber'");
        for (String url : List.of(
                "http://track.example/1Z",
                "javascript:alert(1)",
                "https://",
                "https:///track",
                "//track.example/1Z",
                "/track/1Z",
                "track.example/1Z",
                "https://user:pw@track.example/1Z",
                "https://track.example/a b",
                "ftp://track.example/1Z",
                "http://localhost.evil.example/1Z")) {
            assertThatThrownBy(() -> client.execute(
                            params(
                                    "operation",
                                    "createFulfillment",
                                    "fulfillmentOrderId",
                                    "41",
                                    "trackingNumber",
                                    "1Z",
                                    "trackingUrl",
                                    url),
                            true))
                    .hasMessage("shopify createFulfillment: 'trackingUrl' must be an absolute https URL (http only for"
                            + " localhost, 127.0.0.1 and [::1]) without user info");
        }
        assertThat(requests()).isEmpty();
    }

    private static String fulfilled() {
        return "{\"fulfillmentCreate\":{\"fulfillment\":{\"id\":\"gid://shopify/Fulfillment/81\",\"status\":"
                + "\"SUCCESS\"},\"userErrors\":[]}}";
    }

    // --- throttling and errors --------------------------------------------------------------------

    @Test
    void aThrottledCallWaitsTheTimeTheBucketNeedsAndIsRetried() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("throttle")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, throttled(752, 252, 50.0)))
                .willSetStateTo("restored"));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("throttle")
                .whenScenarioStateIs("restored")
                .willReturn(json(200, data("{\"order\":" + order("1", "#1", "a@example.com") + "}"))));

        Map<String, Object> result = client.execute(params("operation", "getOrder", "orderId", "1"), true);

        assertThat(result).containsEntry("id", "gid://shopify/Order/1");
        // (752 - 252) points / 50 points per second = 10 s
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(10));
        assertThat(requests()).hasSize(2);
    }

    @Test
    void aThrottledMutationIsRetriedTooBecauseShopifyExecutedNothing() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("throttle")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, throttled(10, 9, 100.0)))
                .willSetStateTo("restored"));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("throttle")
                .whenScenarioStateIs("restored")
                .willReturn(json(200, data(fulfilled()))));

        client.execute(params("operation", "createFulfillment", "fulfillmentOrderId", "41"), true);

        // 1 point at 100 per second is 10 ms; Shopify recommends waiting at least a second
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void aThrottleWaitAboveMaxRetryWaitFailsAtOnceAsATechnicalError() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, throttled(1000, 0, 50.0))));

        assertThatThrownBy(() -> client.execute(
                        params("operation", "getOrder", "orderId", "1", "bpmnErrorCodes", "NOT_FOUND"), true))
                .isInstanceOfSatisfying(ShopifyApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("THROTTLED");
                    assertThat(e.isTechnical()).isTrue();
                })
                .hasMessage("Shopify shopify getOrder (shop 'store') failed with HTTP 200 (GraphQL errors: THROTTLED)"
                        + " (Shopify needs a wait of PT20S, more than max-retry-wait PT10S)");
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aThrottleWaitOfExactlyMaxRetryWaitIsWaited() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("t")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, throttled(500, 0, 50.0)))
                .willSetStateTo("ok"));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("t")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, data("{\"order\":" + order("1", "#1", "a@example.com") + "}"))));

        client.execute(params("operation", "getOrder", "orderId", "1"), true);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(10));
    }

    @Test
    void aPersistentThrottleFailsAfterMaxRetries() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, throttled(100, 50, 50.0))));

        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1"), true))
                .hasMessageEndingWith("(GraphQL errors: THROTTLED) (still failing after 3 retries)");
        assertThat(sleeper.waits()).hasSize(3).containsOnly(Duration.ofSeconds(1));
        assertThat(requests()).hasSize(4);
    }

    @Test
    void http429HonoursRetryAfter() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("429")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "2"))
                .willSetStateTo("ok"));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("429")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, data("{\"order\":" + order("1", "#1", "a@example.com") + "}"))));

        client.execute(params("operation", "getOrder", "orderId", "1"), true);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void readsAreRetriedAfterServerErrorsWithTheBackoff() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("5xx")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(502, "<html>Bad Gateway</html>"))
                .willSetStateTo("internal"));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("5xx")
                .whenScenarioStateIs("internal")
                .willReturn(json(200, graphqlError("INTERNAL_SERVER_ERROR", "Internal error")))
                .willSetStateTo("ok"));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .inScenario("5xx")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, data("{\"order\":" + order("1", "#1", "a@example.com") + "}"))));

        client.execute(params("operation", "getOrder", "orderId", "1"), true);

        assertThat(requests()).hasSize(3);
        assertThat(sleeper.waits())
                .hasSize(2)
                .allSatisfy(wait -> assertThat(wait).isBetween(Duration.ofMillis(10), Duration.ofMillis(25)));
    }

    @Test
    void httpErrorStatusesFailWithTheirMeaningAndNeverBecomeBpmnErrors() {
        Map<Integer, String> meanings = Map.of(
                401, "invalid or missing access token",
                402, "the shop is frozen: payment required",
                403, "forbidden: missing access scope or the shop is blocked",
                404, "not found: check shop-domain and api-version",
                423, "the shop is locked");
        for (Map.Entry<Integer, String> entry : meanings.entrySet()) {
            wiremock.resetAll();
            wiremock.stubFor(post(urlEqualTo(PATH))
                    .willReturn(json(entry.getKey(), "{\"errors\":\"[API] Invalid API key or access token\"}")));

            assertThatThrownBy(() -> client.execute(
                            params("operation", "getOrder", "orderId", "1", "bpmnErrorCodes", "NOT_FOUND"), true))
                    .isInstanceOfSatisfying(ShopifyApiException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(entry.getKey());
                        assertThat(e.getErrorCode()).isEqualTo("HTTP_" + entry.getKey());
                        assertThat(e.isTechnical()).isTrue();
                        assertThat(e.getDetail()).isEqualTo("[API] Invalid API key or access token");
                    })
                    .hasMessage("Shopify shopify getOrder (shop 'store') failed with HTTP " + entry.getKey() + " ("
                            + entry.getValue() + ")")
                    .hasMessageNotContaining(TOKEN);
            assertThat(requests()).hasSize(1);
        }
    }

    @Test
    void topLevelGraphqlErrorsAreTechnicalAndTheirCodesAreRefusedInBpmnErrorCodes() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(200, graphqlError("ACCESS_DENIED", "Access denied for order field."))));

        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1"), true))
                .isInstanceOfSatisfying(ShopifyApiException.class, e -> {
                    assertThat(e.getCodes()).containsExactly("ACCESS_DENIED");
                    assertThat(e.getDetail()).isEqualTo("Access denied for order field.");
                })
                .hasMessage("Shopify shopify getOrder (shop 'store') failed with HTTP 200 (GraphQL errors:"
                        + " ACCESS_DENIED)");
        for (String technical : List.of("ACCESS_DENIED", "THROTTLED", "HTTP_404", "INTERNAL_SERVER_ERROR")) {
            assertThatThrownBy(() -> client.execute(
                            params("operation", "getOrder", "orderId", "1", "bpmnErrorCodes", technical), true))
                    .hasMessageContaining("'bpmnErrorCodes' must not list " + technical);
        }
    }

    @Test
    void aFieldDeniedForProtectedCustomerDataFailsTheWholeOrderReadLoudlyWithoutCustomerText() {
        // Shopify answers the readable fields in data, the denied ones as null and an error with a path
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        "{\"data\":{\"order\":{\"id\":\"gid://shopify/Order/1\",\"name\":\"#1\",\"email\":null}},"
                                + "\"errors\":[{\"message\":\"This app is not approved to access the Customer object"
                                + " of ada@example.com.\",\"path\":[\"order\",\"email\"],"
                                + "\"extensions\":{\"code\":\"ACCESS_DENIED\"}}]}")));

        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1"), true))
                .isInstanceOfSatisfying(
                        ShopifyApiException.class,
                        e -> assertThat(e.isTechnical()).isTrue())
                .hasMessage("Shopify shopify getOrder (shop 'store') failed with HTTP 200 (GraphQL errors:"
                        + " ACCESS_DENIED)")
                .hasMessageNotContaining("ada@example.com");
        assertThat(requests()).hasSize(1);
    }

    @Test
    void anAnswerThatIsNotJsonOrHasNoDataFailsLoudly() {
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, "<html>maintenance</html>")));
        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1"), true))
                .hasMessage("Shopify shopify getOrder (shop 'store'): Shopify answered HTTP 200 with a body that is"
                        + " not a JSON object");

        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, "{\"extensions\":{}}")));
        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1"), true))
                .hasMessage("Shopify shopify getOrder (shop 'store'): the answer has no 'data' object");
    }

    @Test
    void anAnswerNestedDeeperThanTheLimitIsNotParsed() {
        String deep = "{\"a\":".repeat(Json.MAX_DEPTH) + "1" + "}".repeat(Json.MAX_DEPTH);
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, "{\"data\":" + deep + "}")));

        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1"), true))
                .hasMessageContaining("with a body that is not a JSON object");
    }

    @Test
    void anAnswerAboveTheSizeCapFailsWithoutReadingIt() {
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Length", Long.toString(ShopifyHttp.MAX_JSON_BYTES + 1))
                        .withBody("{}")));

        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1"), true))
                .isInstanceOf(ShopifyException.class)
                .hasMessageContaining("more than the allowed " + ShopifyHttp.MAX_JSON_BYTES);
    }

    @Test
    void aStalledBodyFailsWithinTheRequestTimeout() {
        ShopifyShopConfig slow = config();
        slow.setMaxRetries(0);
        slow.setRequestTimeout(Duration.ofMillis(300));
        wiremock.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(data("{\"order\":null}"))
                        .withChunkedDribbleDelay(5, 3000)));

        long started = System.nanoTime();
        assertThatThrownBy(() -> Fixture.client(slow).execute(params("operation", "getOrder", "orderId", "1"), true))
                .isInstanceOf(ShopifyException.class)
                .hasMessageContaining("HttpTimeoutException");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void retriesStopAtMaxCallDuration() {
        Fixture.MovableClock clock = new Fixture.MovableClock();
        ShopifyShopConfig config = config();
        config.setMaxCallDuration(Duration.ofSeconds(75));
        // every wait plus 25 s for the (simulated) slow attempt that follows it
        Fixture.RecordingSleeper advancing = new Fixture.RecordingSleeper() {
            @Override
            public void sleep(Duration duration) {
                super.sleep(duration);
                clock.advance(duration.plusSeconds(25));
            }
        };
        wiremock.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, throttled(1000, 500, 50.0))));

        assertThatThrownBy(() -> Fixture.client(config, advancing, clock)
                        .execute(params("operation", "getOrder", "orderId", "1"), true))
                .hasMessageContaining("waiting PT10S to retry would exceed max-call-duration PT1M15S");
        assertThat(advancing.waits()).hasSize(2);
    }

    // --- webhooks ---------------------------------------------------------------------------------

    private static final String WEBHOOK = "{\"id\":820982911946154508,\"admin_graphql_api_id\":"
            + "\"gid://shopify/Order/820982911946154508\",\"email\":\"jon@example.com\",\"name\":\"#9999\"}";

    @Test
    void aWebhookSignedWithTheSecretIsValidAndNamesTheResource() {
        byte[] body = WEBHOOK.getBytes(StandardCharsets.UTF_8);

        Map<String, Object> fromText = client.execute(
                params(
                        "operation",
                        "verifyWebhook",
                        "body",
                        WEBHOOK,
                        "hmac",
                        sign(SECRET, body),
                        "shopDomain",
                        "OPERATON-TEST.myshopify.com"),
                true);
        Map<String, Object> fromBytes =
                client.execute(params("operation", "verifyWebhook", "body", body, "hmac", sign(SECRET, body)), true);

        assertThat(fromText)
                .containsEntry("valid", true)
                .containsEntry("resourceId", "gid://shopify/Order/820982911946154508")
                .doesNotContainKey("reason");
        assertThat(fromBytes).containsEntry("valid", true);
        assertThat(requests()).isEmpty();
    }

    @Test
    void aWebhookSignedWithThePreviousSecretIsValidDuringTheRotation() {
        ShopifyShopConfig rotated = config();
        rotated.setWebhookSecret("new-secret");
        rotated.setPreviousWebhookSecret(SECRET);
        byte[] body = WEBHOOK.getBytes(StandardCharsets.UTF_8);

        Map<String, Object> result = Fixture.client(rotated)
                .execute(params("operation", "verifyWebhook", "body", body, "hmac", sign(SECRET, body)), true);

        assertThat(result).containsEntry("valid", true);
    }

    @Test
    void aTamperedBodyAnotherSecretOrAnotherShopIsInvalid() {
        byte[] body = WEBHOOK.getBytes(StandardCharsets.UTF_8);
        String hmac = sign(SECRET, body);

        assertThat(verify(WEBHOOK.replace("9999", "9998"), hmac, null))
                .containsEntry("valid", false)
                .containsEntry("reason", "the signature does not match the body");
        assertThat(verify(WEBHOOK, sign("other-secret", body), null))
                .containsEntry("reason", "the signature does not match the body");
        assertThat(verify(WEBHOOK, "not base64!", null)).containsEntry("reason", "the signature is not base64");
        assertThat(verify(WEBHOOK, hmac, "evil.myshopify.com"))
                .containsEntry("reason", "the shop domain is not the configured shop's");
        String array = "[1,2]";
        assertThat(verify(array, sign(SECRET, array.getBytes(StandardCharsets.UTF_8)), null))
                .containsEntry("reason", "the body is not a JSON object");
        String broken = "{\"id\":";
        assertThat(verify(broken, sign(SECRET, broken.getBytes(StandardCharsets.UTF_8)), null))
                .containsEntry("reason", "the body is not a JSON object");
    }

    @Test
    void anEmptyBodyIsNotAuthenticEvenWithAMatchingSignature() {
        byte[] empty = new byte[0];

        ShopifyClient.WebhookCheck check = Fixture.client(config()).checkWebhook(empty, sign(SECRET, empty), null);

        assertThat(check.reason()).isEqualTo("the body is not a JSON object");
        assertThat(check.payload()).isNull();
    }

    private Map<String, Object> verify(String body, String hmac, String shopDomain) {
        return client.execute(
                params(
                        "operation",
                        "verifyWebhook",
                        "body",
                        body,
                        "hmac",
                        hmac,
                        "shopDomain",
                        shopDomain,
                        "failOnInvalid",
                        "false"),
                true);
    }

    @Test
    void anInvalidWebhookFailsByDefaultAndCanBecomeABpmnError() {
        Map<String, Object> call = params(
                "operation",
                "verifyWebhook",
                "body",
                WEBHOOK,
                "hmac",
                sign("other-secret", WEBHOOK.getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> client.execute(call, true))
                .isInstanceOfSatisfying(
                        ShopifyApiException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("INVALID_WEBHOOK"))
                .hasMessage("Shopify shopify verifyWebhook (shop 'store'): the webhook is not authentic: the"
                        + " signature does not match the body (INVALID_WEBHOOK)")
                .hasMessageNotContaining(SECRET);
        call.put("bpmnErrorCodes", "INVALID_WEBHOOK");
        assertThatThrownBy(() -> client.execute(call, true)).isInstanceOf(BpmnError.class);
    }

    @Test
    void verifyingWithoutAConfiguredSecretFailsNamingTheProperty() {
        ShopifyShopConfig noSecret = config();
        noSecret.setWebhookSecret(null);

        assertThatThrownBy(() -> Fixture.client(noSecret)
                        .execute(params("operation", "verifyWebhook", "body", WEBHOOK, "hmac", "x"), true))
                .isInstanceOf(ShopifyException.class)
                .hasMessageContaining("webhook-secret (the app's client secret) is not configured")
                .hasMessageContaining("operaton.extensions.connector.shopify.shops.store.webhook-secret");
    }

    // --- parameters -------------------------------------------------------------------------------

    @Test
    void theConnectorRefusesUnknownAndCredentialParametersWithoutEchoingValues() {
        assertThatThrownBy(() -> client.execute(params("operation", "getOrder", "orderId", "1", "fields", "x"), true))
                .hasMessageStartingWith(
                        "shopify getOrder: unknown parameter 'fields'; known parameters: [bpmnErrorCodes,"
                                + " operation, orderId, shop]");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "getOrder", "orderId", "1", "accessToken", "shpat_secret"), true))
                .hasMessageStartingWith("shopify getOrder: parameter 'accessToken' is not accepted")
                .hasMessageNotContaining("shpat_secret");
        assertThatThrownBy(() -> client.execute(params("operation", "deleteOrder"), true))
                .hasMessage("Unknown Shopify operation; valid operations: [addTags, adjustInventory, createFulfillment,"
                        + " getCustomer, getOrder, getProduct, removeTags, searchOrders, verifyWebhook]");
    }

    @Test
    void delegateParametersKeepOnlyTheOperationsInputsAndRefuseCredentialLocals() {
        Map<String, Object> selected = ShopifyClient.delegateParameters(
                params("operation", "getOrder", "orderId", "1", "customerName", "Ada", "shop", "store"), null);

        assertThat(selected).containsOnlyKeys("operation", "orderId", "shop");
        assertThatThrownBy(() -> ShopifyClient.delegateParameters(
                        params("operation", "getOrder", "orderId", "1", "password", "s3cr3t"), null))
                .hasMessageStartingWith("shopify: parameter 'password' is not accepted")
                .hasMessageNotContaining("s3cr3t");
        assertThat(ShopifyClient.delegateParameters(params("body", "{}", "hmac", "x"), "verifyWebhook"))
                .containsEntry("operation", "verifyWebhook");
        assertThatThrownBy(() -> ShopifyClient.delegateParameters(params("operation", "getOrder"), "verifyWebhook"))
                .hasMessageStartingWith("shopify: this delegate runs the operation 'verifyWebhook' only");
    }
}
