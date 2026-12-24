/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.example;

import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The order payment end to end against PostgreSQL: WireMock plays the Mollie API from the example's own mappings, and
 * the test plays Mollie's notifications against the application's real HTTP endpoint. All credentials are throwaway.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext
class OrderPaymentIT {

    static final String NOTIFICATION = "/operaton-payments/notifications/mollie";
    static final WireMockServer MOLLIE = TestSupport.startServer();

    /** One container for the whole run, stopped by Testcontainers' reaper: the application context never loses its database first. */
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(java.util.Map.of("/var/lib/postgresql/data", "rw"));

    static {
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(MOLLIE::stop));
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("PAYMENTS_BASE_URL", () -> "http://127.0.0.1:" + MOLLIE.port());
        registry.add("MOLLIE_API_KEY", () -> "test_itThrowawayKey");
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    OrderPayments orders;

    @Autowired
    CheckoutLinkMail checkoutLinkMail;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clearRequests() {
        MOLLIE.resetRequests();
    }

    @Test
    void aPaidOrderIsShippedAndCanBeRefunded() throws Exception {
        ProcessInstance order = orders.place("O1001", "49.90", "EUR");

        // the payment was created at the provider with the order as its merchant reference
        await().atMost(Duration.ofSeconds(10)).until(() -> variable(order, "paymentId") != null);
        MOLLIE.verify(postRequestedFor(urlEqualTo("/v2/payments"))
                .withHeader(
                        "Authorization",
                        com.github.tomakehurst.wiremock.client.WireMock.equalTo("Bearer test_itThrowawayKey"))
                .withRequestBody(equalToJson("""
                        {"amount":{"currency":"EUR","value":"49.90"},"description":"Order O1001",
                         "redirectUrl":"https://shop.example.com/checkout/return","metadata":{"reference":"O1001"}}
                        """, true, true)));
        assertThat(variable(order, "paymentId")).isEqualTo("tr_O1001");
        assertThat((String) variable(order, "paymentCheckoutUrl")).startsWith("https://www.mollie.com/checkout/");
        assertThat(variable(order, "paymentStatus")).isEqualTo("CREATED");
        // the customer is handed the checkout link of the payment
        assertThat(checkoutLinkMail.linkSentFor("O1001")).isEqualTo(variable(order, "paymentCheckoutUrl"));

        // Mollie calls the webhook with the payment id only; the connector fetches the payment to learn the truth
        assertThat(notify("id=tr_O1001").statusCode()).isEqualTo(200);

        Task ship = await().atMost(Duration.ofSeconds(10)).until(() -> shipTask(order), t -> t != null);
        MOLLIE.verify(getRequestedFor(urlEqualTo("/v2/payments/tr_O1001")));
        assertThat(variable(order, "paymentStatus")).isEqualTo("PAID");
        taskService.complete(ship.getId());
        assertThat(isRunning(order)).isFalse();
        assertThat(endedAt(order, "OrderShipped")).isTrue();

        // a repeated delivery of the same notification changes nothing
        assertThat(notify("id=tr_O1001").statusCode()).isEqualTo(200);

        ProcessInstance refund = orders.refund("O1001", "tr_O1001", "10.00", "EUR");
        await().atMost(Duration.ofSeconds(10)).until(() -> !isRunning(refund));
        MOLLIE.verify(postRequestedFor(urlEqualTo("/v2/payments/tr_O1001/refunds"))
                .withRequestBody(equalToJson(
                        "{\"amount\":{\"currency\":\"EUR\",\"value\":\"10.00\"},\"description\":\"refund-O1001\"}",
                        true,
                        true)));
        assertThat(endedAt(refund, "OrderRefunded")).isTrue();
    }

    @Test
    void aFailedPaymentEndsTheOrderThroughTheBoundaryErrorEvent() throws Exception {
        ProcessInstance order = orders.place("OFAIL1", "49.90", "EUR");
        await().atMost(Duration.ofSeconds(10)).until(() -> variable(order, "paymentId") != null);

        assertThat(notify("id=tr_OFAIL1").statusCode()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(10)).until(() -> !isRunning(order));
        assertThat(endedAt(order, "OrderCancelled")).isTrue();
        MOLLIE.verify(postRequestedFor(urlEqualTo("/v2/payments")));
        MOLLIE.verify(getRequestedFor(urlEqualTo("/v2/payments/tr_OFAIL1")));
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(order.getId())
                        .variableName("paymentStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("FAILED");
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(order.getId())
                        .count())
                .isZero();
    }

    @Test
    void aPaymentTheCustomerCanceledEndsTheOrderThroughTheGateway() throws Exception {
        ProcessInstance order = orders.place("OCANC1", "49.90", "EUR");
        await().atMost(Duration.ofSeconds(10)).until(() -> variable(order, "paymentId") != null);

        assertThat(notify("id=tr_OCANC1").statusCode()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(10)).until(() -> !isRunning(order));
        assertThat(endedAt(order, "OrderCancelled")).isTrue();
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(order.getId())
                        .variableName("paymentStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("CANCELED");
    }

    @Test
    void anOrderNobodyPaysIsCanceledAtTheProviderWhenTheTimerFires() {
        ProcessInstance order = orders.place("OLATE1", "49.90", "EUR");
        await().atMost(Duration.ofSeconds(10)).until(() -> variable(order, "paymentId") != null);

        fireTimer(order);

        await().atMost(Duration.ofSeconds(10)).until(() -> !isRunning(order));
        MOLLIE.verify(1, deleteRequestedFor(urlEqualTo("/v2/payments/tr_OLATE1")));
        assertThat(endedAt(order, "PaymentTimedOut")).isTrue();
        assertThat(endedAt(order, "OrderShipped")).isFalse();
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(order.getId())
                        .variableName("paymentStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("CANCELED");
    }

    @Test
    void aPaymentThatWasPaidWhileTheTimerFiredIsCheckedAndShippedNotCanceled() {
        ProcessInstance order = orders.place("OPAID1", "49.90", "EUR");
        await().atMost(Duration.ofSeconds(10)).until(() -> variable(order, "paymentId") != null);

        fireTimer(order);

        // Mollie refuses the cancel of a paid payment (422): the error leads to Check payment, which finds it paid
        Task ship = await().atMost(Duration.ofSeconds(10)).until(() -> shipTask(order), t -> t != null);
        MOLLIE.verify(1, deleteRequestedFor(urlEqualTo("/v2/payments/tr_OPAID1")));
        MOLLIE.verify(getRequestedFor(urlEqualTo("/v2/payments/tr_OPAID1")));
        assertThat(variable(order, "paymentStatus")).isEqualTo("PAID");
        taskService.complete(ship.getId());
        assertThat(endedAt(order, "OrderShipped")).isTrue();
    }

    @Test
    void aRefundTheProviderRejectsGoesToTheFinanceTeamByHand() {
        ProcessInstance refund = orders.refund("O2002", "tr_O2002", "999.00", "EUR");

        Task manual = await().atMost(Duration.ofSeconds(10))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceId(refund.getId())
                                .taskCandidateGroup("finance")
                                .singleResult(),
                        t -> t != null);
        assertThat(manual.getName()).isEqualTo("Refund manually");
        MOLLIE.verify(postRequestedFor(urlEqualTo("/v2/payments/tr_O2002/refunds"))
                .withRequestBody(matchingJsonPath(
                        "$.amount.value", com.github.tomakehurst.wiremock.client.WireMock.equalTo("999.00"))));
        taskService.complete(manual.getId());
        assertThat(endedAt(refund, "ManuallyRefunded")).isTrue();
    }

    @Test
    void aNotificationForNoWaitingOrderIsAcknowledgedAndOneThatIsNotWellFormedIsRefused() throws Exception {
        assertThat(notify("id=tr_NOBODY1").statusCode()).isEqualTo(200);
        assertThat(notify("id=").statusCode()).isEqualTo(400);
        assertThat(notify("payment=tr_x").statusCode()).isEqualTo(400);
        assertThat(http.send(
                                HttpRequest.newBuilder(URI.create("http://localhost:" + port
                                                + "/operaton-payments/notifications/unknown"))
                                        .POST(HttpRequest.BodyPublishers.ofString("id=tr_x"))
                                        .header("Content-Type", "application/x-www-form-urlencoded")
                                        .build(),
                                HttpResponse.BodyHandlers.ofString())
                        .statusCode())
                .isEqualTo(404);
    }

    private void fireTimer(ProcessInstance order) {
        Job timer = await().atMost(Duration.ofSeconds(10))
                .until(
                        () -> managementService
                                .createJobQuery()
                                .processInstanceId(order.getId())
                                .timers()
                                .singleResult(),
                        j -> j != null);
        managementService.executeJob(timer.getId());
    }

    private Task shipTask(ProcessInstance order) {
        return taskService
                .createTaskQuery()
                .processInstanceId(order.getId())
                .taskCandidateGroup("warehouse")
                .singleResult();
    }

    private Object variable(ProcessInstance instance, String name) {
        return runtimeService.getVariable(instance.getId(), name);
    }

    private boolean isRunning(ProcessInstance instance) {
        return runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count()
                > 0;
    }

    private boolean endedAt(ProcessInstance instance, String activityId) {
        return historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId(activityId)
                        .finished()
                        .count()
                == 1;
    }

    private HttpResponse<String> notify(String formBody) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + NOTIFICATION))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
