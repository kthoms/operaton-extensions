/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The order fulfilment process end to end: real CloudEvents over HTTP into the running application and PostgreSQL, and
 * the events the process announces received by a real HTTP endpoint (WireMock, the notifications service).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class OrderFulfillmentIT {

    static final String TOKEN = "it-cloudevents-token";
    static final WireMockServer NOTIFICATIONS =
            new WireMockServer(wireMockConfig().dynamicPort());
    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        NOTIFICATIONS.start();
        Runtime.getRuntime().addShutdownHook(new Thread(NOTIFICATIONS::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.cloudevents.";
        registry.add(
                prefix + "targets.notifications.url", () -> "http://localhost:" + NOTIFICATIONS.port() + "/events");
        registry.add(prefix + "targets.notifications.max-attempts", () -> "2");
        registry.add(prefix + "targets.notifications.initial-backoff", () -> "50ms");
        registry.add(prefix + "inbound.token", () -> TOKEN);
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void resetNotifications() {
        NOTIFICATIONS.resetAll();
        NOTIFICATIONS.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(202)));
    }

    private HttpResponse<String> orderPlaced(String eventId, String orderId, int quantity, String token)
            throws Exception {
        String body = "{\"orderId\":\"%s\",\"customer\":\"Ada Lovelace\",\"quantity\":%d}".formatted(orderId, quantity);
        // binary content mode: the attributes are ce-* headers, the data is the body
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/operaton-cloudevents"))
                .header("Authorization", "Bearer " + token)
                .header("ce-specversion", "1.0")
                .header("ce-id", eventId)
                .header("ce-source", "https://shop.example.com/storefront")
                .header("ce-type", "com.example.shop.order.placed")
                .header("ce-subject", orderId)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> paymentReceived(String eventId, String orderId) throws Exception {
        // structured content mode: the whole event is one JSON document
        String event = ("{\"specversion\":\"1.0\",\"id\":\"%s\",\"source\":\"https://payments.example.com\","
                        + "\"type\":\"com.example.shop.payment.received\",\"subject\":\"%s\","
                        + "\"datacontenttype\":\"application/json\",\"data\":{\"paymentId\":\"pay-77\",\"amount\":4900}}")
                .formatted(eventId, orderId);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/operaton-cloudevents"))
                .header("Authorization", "Bearer " + TOKEN)
                .header("Content-Type", "application/cloudevents+json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(event))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private HistoricProcessInstance finished(String businessKey) {
        return historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .finished()
                .singleResult();
    }

    /**
     * The announcements are sent after the commit by the connector's sender threads: wait for the expected number of
     * requests (the failure case waits for the retries) before looking at them.
     */
    private List<LoggedRequest> sent(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        List<LoggedRequest> requests;
        do {
            requests = NOTIFICATIONS.findAll(postRequestedFor(urlEqualTo("/events")));
            if (requests.size() >= expected) {
                break;
            }
            Thread.sleep(50);
        } while (System.nanoTime() < deadline);
        return requests;
    }

    private List<String> ended(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .activityType("noneEndEvent")
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    @Test
    void anOrderIsFulfilledAndTheShipmentIsAnnounced() throws Exception {
        String orderId = unique("ord");

        HttpResponse<String> placed = orderPlaced(unique("evt"), orderId, 3, TOKEN);
        assertThat(placed.statusCode()).isEqualTo(202);
        String instanceId =
                JSON.readTree(placed.body()).get("processInstanceId").asText();
        assertThat(runtimeService.getVariable(instanceId, "customer")).isEqualTo("Ada Lovelace");
        assertThat(runtimeService.getVariable(instanceId, "reservationId"))
                .asString()
                .startsWith("res-");
        // waits for the payment: nothing announced yet
        assertThat(NOTIFICATIONS.findAll(postRequestedFor(urlEqualTo("/events"))))
                .isEmpty();

        HttpResponse<String> paid = paymentReceived(unique("evt"), orderId);
        assertThat(paid.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(paid.body()).get("status").asText()).isEqualTo("correlated");

        HistoricProcessInstance done = finished(orderId);
        assertThat(done.getId()).isEqualTo(instanceId);
        assertThat(ended(instanceId)).containsExactly("OrderShipped");

        List<LoggedRequest> sent = sent(1);
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getHeader("Content-Type")).startsWith("application/cloudevents+json");
        JsonNode event = JSON.readTree(sent.get(0).getBodyAsString());
        assertThat(event.get("specversion").asText()).isEqualTo("1.0");
        assertThat(event.get("type").asText()).isEqualTo("com.example.shop.order.shipped");
        assertThat(event.get("source").asText()).isEqualTo("/operaton/shop/order-fulfillment");
        assertThat(event.get("subject").asText()).isEqualTo(orderId);
        assertThat(event.get("data").get("orderId").asText()).isEqualTo(orderId);
        assertThat(event.get("data").get("paymentId").asText()).isEqualTo("pay-77");
        assertThat(event.get("data").get("reservationId").asText()).startsWith("res-");
    }

    @Test
    void aRedeliveredEventIsAcknowledgedButStartsNothing() throws Exception {
        String orderId = unique("ord");
        String eventId = unique("evt");

        assertThat(orderPlaced(eventId, orderId, 1, TOKEN).statusCode()).isEqualTo(202);
        HttpResponse<String> again = orderPlaced(eventId, orderId, 1, TOKEN);

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(again.body()).get("status").asText()).isEqualTo("duplicate");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey(orderId)
                        .count())
                .isEqualTo(1);
    }

    @Test
    void anOrderThatCannotBeServedIsRejectedThroughTheErrorPath() throws Exception {
        String orderId = unique("ord");

        assertThat(orderPlaced(unique("evt"), orderId, 500, TOKEN).statusCode()).isEqualTo(202);

        HistoricProcessInstance done = finished(orderId);
        assertThat(ended(done.getId())).containsExactly("OrderRejected");
        List<LoggedRequest> sent = sent(1);
        assertThat(sent).hasSize(1);
        JsonNode event = JSON.readTree(sent.get(0).getBodyAsString());
        assertThat(event.get("type").asText()).isEqualTo("com.example.shop.order.rejected");
        assertThat(event.get("data").get("reason").asText()).isEqualTo("out of stock");
    }

    @Test
    void forgedAndMisroutedEventsAreRefusedAndStartNothing() throws Exception {
        String orderId = unique("ord");

        HttpResponse<String> forged = orderPlaced(unique("evt"), orderId, 1, "not-the-token");
        assertThat(forged.statusCode()).isEqualTo(403);
        assertThat(JSON.readTree(forged.body()).get("error").asText()).isEqualTo("invalid_token");

        // a payment for an order that does not exist (yet): the sender is told to retry later
        HttpResponse<String> early = paymentReceived(unique("evt"), orderId);
        assertThat(early.statusCode()).isEqualTo(404);
        assertThat(JSON.readTree(early.body()).get("error").asText()).isEqualTo("no_correlation_target");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey(orderId)
                        .count())
                .isZero();
    }

    @Test
    void anOutageOfTheNotificationsServiceDoesNotUndoTheFulfilment() throws Exception {
        NOTIFICATIONS.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(503)));
        String orderId = unique("ord");
        assertThat(orderPlaced(unique("evt"), orderId, 2, TOKEN).statusCode()).isEqualTo(202);

        // the payment is accepted and the process completes; the announcement is retried twice and then logged
        assertThat(paymentReceived(unique("evt"), orderId).statusCode()).isEqualTo(200);

        assertThat(ended(finished(orderId).getId())).containsExactly("OrderShipped");
        assertThat(sent(2)).hasSize(2);
    }
}
