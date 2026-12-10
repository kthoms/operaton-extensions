/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The operations from BPMN on the embedded engine against WireMock: connector parameters from
 * process variables (including {@code operaton:map} and {@code operaton:list}), the request that
 * reaches the service, the variables of the output mapping, BPMN errors, the delegate, and failures
 * that reach the engine.
 */
class EngineTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("odata-test");
    }

    @Test
    void queryBindsProcessVariablesIntoTheFilterAsLiteralsOfTheirTypes() {
        WIREMOCK.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(200, "{\"value\":[{\"Id\":\"C1\",\"Name\":\"O'Brien Ltd\"}]}")));

        ProcessInstance instance = start(
                "odata-query",
                Map.of("customerName", "O'Brien Ltd' or Name ne 'x", "since", new Date(1_768_471_200_000L)));

        assertThat(historic(instance, "found")).isEqualTo(1);
        assertThat(historic(instance, "firstName")).isEqualTo("O'Brien Ltd");
        assertThat(historic(instance, "pageCount")).isEqualTo(1);
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .withQueryParam(
                        "$filter",
                        equalTo("Name eq 'O''Brien Ltd'' or Name ne ''x' and Since ge 2026-01-15T10:00:00Z"
                                + " and Active eq true"))
                .withQueryParam("$select", equalTo("Id,Name")));
    }

    @Test
    void createUpdateAndDeleteRunInSequenceWithTheKeyAndEtagOfTheCreatedEntity() {
        WIREMOCK.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .willReturn(json(
                        201, "{\"@odata.etag\":\"W/\\\"E1\\\"\",\"@odata.id\":\"SalesOrders(1001)\",\"Id\":1001}")));
        WIREMOCK.stubFor(patch(urlEqualTo(ROOT_PATH + "/SalesOrders(1001)"))
                .willReturn(aResponse().withStatus(204)));
        WIREMOCK.stubFor(delete(urlEqualTo(ROOT_PATH + "/SalesOrders(1001)"))
                .willReturn(aResponse().withStatus(204)));

        ProcessInstance instance = start("odata-create-update-delete", Map.of("customerId", "ALFKI", "quantity", 3));

        assertThat(historic(instance, "orderKey")).isEqualTo("1001");
        assertThat(historic(instance, "updateStatus")).isEqualTo(204);
        assertThat(historic(instance, "deleteStatus")).isEqualTo(204);
        WIREMOCK.verify(postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .withRequestBody(equalToJson("{\"Customer@odata.bind\":\"Customers('ALFKI')\",\"Quantity\":3}")));
        WIREMOCK.verify(patchRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders(1001)"))
                .withHeader("If-Match", equalTo("W/\"E1\""))
                .withRequestBody(equalToJson("{\"Status\":\"Released\"}")));
        WIREMOCK.verify(deleteRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders(1001)")));
    }

    @Test
    void anActionReturnsItsValue() {
        WIREMOCK.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders(42)/Sales.Release"))
                .willReturn(json(200, "{\"value\":\"RELEASED\"}")));

        ProcessInstance instance = start("odata-action", Map.of("orderId", 42));

        assertThat(historic(instance, "releaseState")).isEqualTo("RELEASED");
        assertThat(endedActivities(instance)).contains("end-released").doesNotContain("end-blocked");
    }

    @Test
    void aListedFailureIsCaughtByTheErrorBoundaryEventWithCodeAndMessage() {
        WIREMOCK.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders(42)/Sales.Release"))
                .willReturn(
                        json(409, "{\"error\":{\"code\":\"OrderBlocked\",\"message\":\"Customer ACME owes money\"}}")));

        ProcessInstance instance = start("odata-action", Map.of("orderId", 42));

        assertThat(endedActivities(instance)).contains("end-blocked").doesNotContain("end-released");
        assertThat(historic(instance, "errorCode")).isEqualTo("ODATA_CONFLICT");
        assertThat(historic(instance, "errorMessage").toString())
                .contains("HTTP 409")
                .contains("OrderBlocked")
                .doesNotContain("owes money");
    }

    @Test
    void anUnlistedFailureFailsTheTaskAndLeavesNoInstance() {
        WIREMOCK.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders(42)/Sales.Release"))
                .willReturn(json(500, "{\"error\":{\"code\":\"Boom\",\"message\":\"stack trace here\"}}")));

        assertThatThrownBy(() -> start("odata-action", Map.of("orderId", 42)))
                .hasStackTraceContaining("HTTP 500")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("stack trace here"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void anUnknownEntityFailsTheTaskWithTheStatus() {
        WIREMOCK.stubFor(get(urlEqualTo(ROOT_PATH + "/SalesOrders(7)")).willReturn(json(404, "{}")));

        assertThatThrownBy(() -> start("odata-read", Map.of("orderId", 7)))
                .hasStackTraceContaining("read SalesOrders failed with HTTP 404");
    }

    @Test
    void aStringKeyWithQuotesIsAQuotedLiteralNeverSyntax() {
        assertThatThrownBy(() -> start("odata-read", Map.of("orderId", "x' or true")))
                .isInstanceOf(Exception.class);
        // a string key is a quoted literal, never syntax: the service is asked for one entity that does not exist
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders('x''%20or%20true')")));
    }

    @Test
    void theDelegateWritesTheScalarResultsWithThePrefixAndTheJsonVariants() {
        WIREMOCK.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(200, "{\"@odata.count\":2,\"value\":[{\"Id\":\"C1\"},{\"Id\":\"C2\"}]}")));

        ProcessInstance instance = start("odata-delegate", Map.of());

        assertThat(historic(instance, "customersCount")).isEqualTo(2);
        assertThat(historic(instance, "customersTotalCount")).isEqualTo(2L);
        assertThat(historic(instance, "customersTruncated")).isEqualTo(false);
        assertThat(historic(instance, "customersEntitiesJson")).isEqualTo("[{\"Id\":\"C1\"},{\"Id\":\"C2\"}]");
        assertThat(historic(instance, "customersOperation")).isEqualTo("query");
        assertThat(historic(instance, "customersEntities")).isNull();
    }
}
