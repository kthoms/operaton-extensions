/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the order process end to end against PostgreSQL, with WireMock standing in for the ERP's
 * OData v4 service and its OAuth token endpoint (the example is about calling an OData service, so
 * the service is the thing that is faked; the odata-connector's own tests parse the requests with
 * Apache Olingo).
 */
@SpringBootTest
@Testcontainers
class OrderReleaseIT {

    static final String SERVICE = "/odata/v4/sales";
    static final WireMockServer ERP = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        ERP.start();
        Runtime.getRuntime().addShutdownHook(new Thread(ERP::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void erpProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.odata.services.erp.service-root",
                () -> "http://localhost:" + ERP.port() + SERVICE);
        registry.add(
                "operaton.extensions.connector.odata.services.erp.token-url",
                () -> "http://localhost:" + ERP.port() + "/oauth/token");
    }

    @Autowired
    OrderService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    ManagementService managementService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetErp() {
        ERP.resetAll();
        ERP.stubFor(post("/oauth/token")
                .willReturn(okJson("{\"access_token\":\"erp-token\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    }

    private static void stubOrder(int id, String etag) {
        ERP.stubFor(post(urlEqualTo(SERVICE + "/SalesOrders"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json;odata.metadata=minimal")
                        .withHeader("ETag", etag)
                        .withBody("{\"@odata.id\":\"SalesOrders(" + id + ")\",\"Id\":" + id + ",\"Status\":\"New\"}")));
    }

    private Object variable(String processInstanceId, String name) {
        var variable = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult();
        return variable == null ? null : variable.getValue();
    }

    /** Starts an order and waits for the job executor to run the process to its end. */
    private String receiveAndFinish(String customerName, String product, int quantity) {
        String id = service.receive(customerName, product, quantity);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceId(id)
                                .count())
                        .isZero());
        return id;
    }

    private List<String> ended(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    @Test
    void aKnownCustomersOrderIsCreatedAndReleased() {
        ERP.stubFor(get(urlPathEqualTo(SERVICE + "/Customers"))
                .willReturn(okJson("{\"value\":[{\"Id\":\"C-1\",\"Name\":\"Acme\"}]}")));
        stubOrder(5001, "W/\"v1\"");
        ERP.stubFor(post(urlEqualTo(SERVICE + "/SalesOrders(5001)/Sales.Release"))
                .willReturn(okJson("{\"value\":\"RELEASED\"}")));

        String id = receiveAndFinish("Acme", "P-100", 3);

        assertThat(ended(id)).contains("orderReleased").doesNotContain("createCustomer", "orderCancelled");
        assertThat(variable(id, "customerId")).isEqualTo("C-1");
        assertThat(variable(id, "orderKey")).isEqualTo("5001");
        assertThat(variable(id, "orderState")).isEqualTo("RELEASED");
        ERP.verify(getRequestedFor(urlPathEqualTo(SERVICE + "/Customers"))
                .withHeader("Authorization", equalTo("Bearer erp-token"))
                .withQueryParam("$filter", equalTo("Name eq 'Acme'"))
                .withQueryParam("$select", equalTo("Id,Name")));
        ERP.verify(postRequestedFor(urlEqualTo(SERVICE + "/SalesOrders"))
                .withRequestBody(equalToJson("{\"CustomerId\":\"C-1\",\"Product\":\"P-100\",\"Quantity\":3}")));
    }

    @Test
    void anUnknownCustomerIsCreatedFirst() {
        ERP.stubFor(get(urlPathEqualTo(SERVICE + "/Customers")).willReturn(okJson("{\"value\":[]}")));
        ERP.stubFor(post(urlEqualTo(SERVICE + "/Customers"))
                .willReturn(aResponse()
                        .withStatus(204)
                        .withHeader(
                                "OData-EntityId", "http://localhost:" + ERP.port() + SERVICE + "/Customers('C-9')")));
        stubOrder(5003, "W/\"v1\"");
        ERP.stubFor(post(urlEqualTo(SERVICE + "/SalesOrders(5003)/Sales.Release"))
                .willReturn(okJson("{\"value\":\"RELEASED\"}")));

        String id = receiveAndFinish("Newcomer GmbH", "P-7", 1);

        assertThat(ended(id)).contains("createCustomer", "orderReleased");
        assertThat(variable(id, "customerId")).isEqualTo("C-9");
        ERP.verify(postRequestedFor(urlEqualTo(SERVICE + "/Customers"))
                .withRequestBody(equalToJson("{\"Name\":\"Newcomer GmbH\"}")));
        ERP.verify(postRequestedFor(urlEqualTo(SERVICE + "/SalesOrders"))
                .withRequestBody(equalToJson("{\"CustomerId\":\"C-9\",\"Product\":\"P-7\",\"Quantity\":1}")));
    }

    @Test
    void aCustomerNameCannotChangeTheFilter() {
        ERP.stubFor(get(urlPathEqualTo(SERVICE + "/Customers")).willReturn(okJson("{\"value\":[]}")));
        ERP.stubFor(post(urlEqualTo(SERVICE + "/Customers"))
                .willReturn(aResponse().withStatus(204).withHeader("OData-EntityId", SERVICE + "/Customers('C-9')")));
        stubOrder(5004, "W/\"v1\"");
        ERP.stubFor(post(urlEqualTo(SERVICE + "/SalesOrders(5004)/Sales.Release"))
                .willReturn(okJson("{\"value\":\"RELEASED\"}")));
        String malicious = "x' or Name ne 'y";

        receiveAndFinish(malicious, "P-1", 1);

        // one string literal: the quote of the value is doubled, so it cannot end the literal
        ERP.verify(getRequestedFor(urlPathEqualTo(SERVICE + "/Customers"))
                .withQueryParam("$filter", equalTo("Name eq 'x'' or Name ne ''y'")));
    }

    @Test
    void aRefusedReleaseCancelsTheOrderWithItsEtag() {
        ERP.stubFor(get(urlPathEqualTo(SERVICE + "/Customers"))
                .willReturn(okJson("{\"value\":[{\"Id\":\"C-2\",\"Name\":\"Blocked Ltd\"}]}")));
        stubOrder(5002, "W/\"v1\"");
        ERP.stubFor(post(urlEqualTo(SERVICE + "/SalesOrders(5002)/Sales.Release"))
                .willReturn(aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":\"Sales.CreditBlocked\",\"message\":\"blocked\"}}")));
        ERP.stubFor(delete(urlEqualTo(SERVICE + "/SalesOrders(5002)"))
                .willReturn(aResponse().withStatus(204)));

        String id = receiveAndFinish("Blocked Ltd", "P-100", 1);

        assertThat(ended(id))
                .contains("releaseBlocked", "cancelOrder", "orderCancelled")
                .doesNotContain("orderReleased");
        assertThat(variable(id, "releaseErrorCode")).isEqualTo("ODATA_CONFLICT");
        assertThat(variable(id, "releaseErrorMessage").toString())
                .contains("HTTP 409")
                .contains("Sales.CreditBlocked");
        ERP.verify(deleteRequestedFor(urlEqualTo(SERVICE + "/SalesOrders(5002)"))
                .withHeader("If-Match", equalTo("W/\"v1\"")));
    }

    @Test
    void aServerErrorIsNotModelledAndEndsInAnIncidentAfterTheJobRetries() {
        ERP.stubFor(get(urlPathEqualTo(SERVICE + "/Customers"))
                .willReturn(okJson("{\"value\":[{\"Id\":\"C-1\",\"Name\":\"Acme\"}]}")));
        ERP.stubFor(post(urlEqualTo(SERVICE + "/SalesOrders"))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":\"Internal\",\"message\":\"boom\"}}")));

        String id = service.receive("Acme", "P-100", 1);

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .count())
                        .isEqualTo(1));
        var incident =
                runtimeService.createIncidentQuery().processInstanceId(id).singleResult();
        assertThat(incident.getActivityId()).isEqualTo("createOrder");
        assertThat(managementService.getJobExceptionStacktrace(incident.getConfiguration()))
                .contains("HTTP 500");
        // the job ran twice (R2/PT1S: two attempts); the connector itself does not repeat a POST after a 500
        ERP.verify(2, postRequestedFor(urlEqualTo(SERVICE + "/SalesOrders")));
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .isEqualTo(1);
    }
}
