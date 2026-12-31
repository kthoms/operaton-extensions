/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.shopify.Fixture.PATH;
import static io.github.kthoms.operaton.connector.shopify.Fixture.SECRET;
import static io.github.kthoms.operaton.connector.shopify.Fixture.data;
import static io.github.kthoms.operaton.connector.shopify.Fixture.json;
import static io.github.kthoms.operaton.connector.shopify.Fixture.order;
import static io.github.kthoms.operaton.connector.shopify.Fixture.sign;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The delegates from BPMN: result variables with a prefix, results longer than the shop's {@code
 * string-variable-limit} stored as JSON object values (Spin JSON) that read back as the same text, the
 * webhook delegate with the raw body as a byte array, and local variables that are not the operation's.
 */
class EngineDelegateTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("shopify-delegate");
    }

    @Test
    void theDelegateStoresScalarResultsUnderThePrefixAndSkipsMaps() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(200, data("{\"order\":" + order("1001", "#1001", "ada@example.com") + "}"))));

        ProcessInstance instance = start("sh-delegate-get", Map.of("orderId", "1001"));

        assertThat(historic(instance, "saleOk")).isEqualTo(true);
        assertThat(historic(instance, "saleOperation")).isEqualTo("getOrder");
        assertThat(historic(instance, "saleId")).isEqualTo("gid://shopify/Order/1001");
        assertThat(historic(instance, "saleName")).isEqualTo("#1001");
        assertThat((String) historic(instance, "saleOrderJson")).startsWith("{\"id\":\"gid://shopify/Order/1001\"");
        assertThat(historic(instance, "saleOrder")).isNull();
    }

    @Test
    void aSearchResultOverTheLimitIsStoredAsAJsonValueAndReadsBackAsTheSameText() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(orders(40)))));

        ProcessInstance instance = start("sh-delegate-search", Map.of("shop", "store"));

        Object stored = historic(instance, "shopifyOrdersJson");
        assertThat(stored).isInstanceOf(String.class);
        assertThat((String) stored).hasSizeGreaterThan(2000).startsWith("[{\"id\":\"gid://shopify/Order/1000\"");
        assertThat(historic(instance, "shopifyOrderCount")).isEqualTo(40);
        assertThat(historic(instance, "shopifyTruncated")).isEqualTo(false);
    }

    @Test
    void theWideShopKeepsAResultBelow4000AsAString() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH)).willReturn(json(200, data(orders(40)))));

        ProcessInstance instance = start("sh-delegate-search", Map.of("shop", "wide"));

        assertThat((String) historic(instance, "shopifyOrdersJson")).hasSizeBetween(2001, 4000);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("shopifyOrdersJson")
                        .singleResult()
                        .getTypeName())
                .isEqualTo("string");
    }

    @Test
    void otherLocalVariablesAreLeftAloneAndATokenLocalIsRefused() {
        WIREMOCK.stubFor(post(urlEqualTo(PATH))
                .willReturn(json(
                        200,
                        data("{\"tagsAdd\":{\"node\":{\"id\":\"gid://shopify/Order/7\"}," + "\"userErrors\":[]}}"))));

        ProcessInstance instance = start("sh-delegate-tag", Map.of("orderGid", "gid://shopify/Order/7"));

        assertThat(historic(instance, "shopifyId")).isEqualTo("gid://shopify/Order/7");
        assertThatThrownBy(() -> start("sh-delegate-token", Map.of("token", "shpat_leaked")))
                .isInstanceOf(ShopifyException.class)
                .hasMessageStartingWith("shopify: parameter 'token' is not accepted")
                .hasMessageNotContaining("shpat_leaked");
    }

    @Test
    void theWebhookDelegateVerifiesTheRawBytes() {
        byte[] body =
                "{\"id\":1001,\"admin_graphql_api_id\":\"gid://shopify/Order/1001\"}".getBytes(StandardCharsets.UTF_8);
        Map<String, Object> variables = new HashMap<>();
        variables.put("webhookBody", body);
        variables.put("hmac", sign(SECRET, body));
        variables.put("shopDomain", Fixture.DOMAIN);

        ProcessInstance instance = start("sh-delegate-webhook", variables);

        assertThat(historic(instance, "shopifyWebhookValid")).isEqualTo(true);
        assertThat(historic(instance, "shopifyWebhookResourceId")).isEqualTo("gid://shopify/Order/1001");
        variables.put("shopDomain", "other.myshopify.com");
        assertThatThrownBy(() -> start("sh-delegate-webhook", variables))
                .isInstanceOf(ShopifyApiException.class)
                .hasMessageContaining("the shop domain is not the configured shop's (INVALID_WEBHOOK)");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo(PATH)));
    }

    /** A page of {@code count} orders: about 75 characters of JSON each. */
    private static String orders(int count) {
        StringBuilder nodes = new StringBuilder();
        for (int i = 0; i < count; i++) {
            nodes.append(i > 0 ? "," : "")
                    .append("{\"id\":\"gid://shopify/Order/")
                    .append(1000 + i)
                    .append("\",\"name\":\"#")
                    .append(1000 + i)
                    .append("\",\"tags\":[\"web\"]}");
        }
        return "{\"orders\":{\"nodes\":[" + nodes + "],\"pageInfo\":{\"hasNextPage\":false,\"endCursor\":null}}}";
    }
}
