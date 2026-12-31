/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.shopify.Fixture.PATH;
import static io.github.kthoms.operaton.connector.shopify.Fixture.SECRET;
import static io.github.kthoms.operaton.connector.shopify.Fixture.TOKEN;
import static io.github.kthoms.operaton.connector.shopify.Fixture.data;
import static io.github.kthoms.operaton.connector.shopify.Fixture.graphqlError;
import static io.github.kthoms.operaton.connector.shopify.Fixture.json;
import static io.github.kthoms.operaton.connector.shopify.Fixture.order;
import static io.github.kthoms.operaton.connector.shopify.Fixture.sign;
import static io.github.kthoms.operaton.connector.shopify.Fixture.throttled;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The connector from BPMN on the embedded engine against WireMock: the request that reaches Shopify and
 * the variables the output mapping sets, BPMN errors caught by boundary events, a throttle retried inside
 * the task and errors that fail the task.
 */
class EngineConnectorTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("shopify-connector");
    }

    @Test
    void getOrderMapsFieldsAndTheJsonIntoVariables() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(200, data("{\"order\":" + order("1001", "#1001", "ada@example.com") + "}"))));

        ProcessInstance instance = start("sh-get-order", Map.of("orderId", "1001"));

        assertThat(historic(instance, "orderGid")).isEqualTo("gid://shopify/Order/1001");
        assertThat(historic(instance, "orderName")).isEqualTo("#1001");
        assertThat(historic(instance, "financialStatus")).isEqualTo("PAID");
        assertThat(historic(instance, "orderJson").toString()).startsWith("{\"id\":\"gid://shopify/Order/1001\"");
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo(PATH))
                        .withHeader("X-Shopify-Access-Token", equalTo(TOKEN))
                        .withRequestBody(matchingJsonPath("$.variables.id", equalTo("gid://shopify/Order/1001"))));
    }

    @Test
    void aMissingOrderIsCaughtAsABpmnError() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data("{\"order\":null}"))));

        ProcessInstance instance = start("sh-get-missing", Map.of("orderId", "404"));

        assertThat(endedActivities(instance)).contains("error-sh-get-missing", "endError-sh-get-missing");
        assertThat(endedActivities(instance)).doesNotContain("end-sh-get-missing");
    }

    @Test
    void addTagsSendsTheModelledListAndAUserErrorIsCaught() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"tagsAdd\":{\"node\":{\"id\":\"gid://shopify/Order/1001\"},"
                                + "\"userErrors\":[]}}"))));

        ProcessInstance tagged = start("sh-add-tags", Map.of("orderGid", "gid://shopify/Order/1001", "channel", "b2b"));

        assertThat(historic(tagged, "taggedId")).isEqualTo("gid://shopify/Order/1001");
        WIREMOCK.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.variables.tags[1]", equalTo("b2b"))));

        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"tagsAdd\":{\"node\":null,\"userErrors\":[{\"field\":[\"id\"],"
                                + "\"message\":\"Resource not taggable\"}]}}"))));
        ProcessInstance rejected =
                start("sh-add-tags", Map.of("orderGid", "gid://shopify/Order/1001", "channel", "b2b"));
        assertThat(endedActivities(rejected)).contains("endError-sh-add-tags");
    }

    @Test
    void aThrottledSearchIsRetriedInsideTheTask() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .inScenario("t")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, throttled(11, 10, 100.0)))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .inScenario("t")
                .whenScenarioStateIs("ok")
                .willReturn(json(
                        200,
                        data("{\"orders\":{\"nodes\":[{\"id\":\"gid://shopify/Order/1\"}],"
                                + "\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":\"c\"}}}"))));

        ProcessInstance instance = start("sh-search", Map.of());

        assertThat(historic(instance, "found")).isEqualTo(1);
        assertThat(historic(instance, "foundJson").toString()).isEqualTo("[{\"id\":\"gid://shopify/Order/1\"}]");
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void anAccessDeniedErrorFailsTheTaskWithAMessageWithoutRecordData() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(200, graphqlError("ACCESS_DENIED", "Access denied for ada@example.com"))));

        assertThatThrownBy(() -> start("sh-search", Map.of()))
                .isInstanceOf(ShopifyApiException.class)
                .hasMessage("Shopify shopify searchOrders (shop 'store') failed with HTTP 200 (GraphQL errors:"
                        + " ACCESS_DENIED)");
    }

    @Test
    void adjustInventoryAndCreateFulfillmentSendTheModelledValues() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.query", equalTo(ShopifyClient.ADJUST_INVENTORY)))
                .willReturn(json(
                        200,
                        data("{\"inventoryAdjustQuantities\":{\"inventoryAdjustmentGroup\":{\"id\":"
                                + "\"gid://shopify/InventoryAdjustmentGroup/71\",\"createdAt\":\"2026-11-02T09:20:00Z\"},"
                                + "\"userErrors\":[]}}"))));
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.query", equalTo(ShopifyClient.CREATE_FULFILLMENT)))
                .willReturn(json(
                        200,
                        data("{\"fulfillmentCreate\":{\"fulfillment\":{\"id\":"
                                + "\"gid://shopify/Fulfillment/81\",\"status\":\"SUCCESS\"},\"userErrors\":[]}}"))));

        ProcessInstance adjusted = start(
                "sh-adjust",
                Map.of("itemId", "31", "locationId", "51", "delta", -2, "expected", 10, "key", "order-1001-31"));
        ProcessInstance fulfilled = start(
                "sh-fulfil",
                Map.of("fulfillmentOrderId", "41", "lineItemId", "61", "quantity", 2, "tracking", "1Z999"));

        assertThat(historic(adjusted, "adjustmentId")).isEqualTo("gid://shopify/InventoryAdjustmentGroup/71");
        assertThat(historic(fulfilled, "fulfillmentId")).isEqualTo("gid://shopify/Fulfillment/81");
        assertThat(historic(fulfilled, "fulfillmentStatus")).isEqualTo("SUCCESS");
        WIREMOCK.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.variables.idempotencyKey", equalTo("order-1001-31")))
                .withRequestBody(matchingJsonPath("$.variables.input.changes[0].changeFromQuantity", equalTo("10"))));
        WIREMOCK.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath(
                        "$.variables.fulfillment.lineItemsByFulfillmentOrder[0].fulfillmentOrderLineItems[0].quantity",
                        equalTo("2")))
                .withRequestBody(matchingJsonPath("$.variables.fulfillment.trackingInfo.number", equalTo("1Z999"))));
    }

    @Test
    void aSignedWebhookPassesAndAForgedOneIsCaughtAsABpmnError() {
        String body = "{\"id\":1001,\"admin_graphql_api_id\":\"gid://shopify/Order/1001\"}";
        String hmac = sign(SECRET, body.getBytes(StandardCharsets.UTF_8));

        ProcessInstance valid = start("sh-verify", Map.of("body", body, "hmac", hmac));
        ProcessInstance forged = start("sh-verify", Map.of("body", body.replace("1001,", "1002,"), "hmac", hmac));

        assertThat(historic(valid, "webhookValid")).isEqualTo(true);
        assertThat(historic(valid, "webhookOrder")).isEqualTo("gid://shopify/Order/1001");
        assertThat(endedActivities(forged)).contains("endError-sh-verify");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void theShopParameterSelectsAnotherConfiguredShop() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(200, data("{\"order\":" + order("5", "#5", "a@example.com") + "}"))));

        ProcessInstance instance = start("sh-get-wide", Map.of("orderId", "5"));

        assertThat(historic(instance, "wideId")).isEqualTo("gid://shopify/Order/5");
        WIREMOCK.verify(
                postRequestedFor(urlEqualTo(PATH)).withHeader("X-Shopify-Access-Token", equalTo(TestShops.WIDE_TOKEN)));
    }
}
