/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.matching.ContainsPattern;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the order fulfilment end to end against PostgreSQL, with a WireMock container standing in for the
 * Shopify Admin GraphQL API. There is no Shopify emulator image, so the container serves the same stubs as
 * compose.yaml (wiremock/mappings, in the shapes of the Admin API reference) and the test adds the error
 * answers through its admin API. The webhook is posted to the application's endpoint over HTTP, signed as
 * Shopify signs it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class OrderFulfilmentIT {

    static final String GRAPHQL = "/admin/api/2026-10/graphql.json";
    static final String SECRET = "it-client-secret";
    static final String SHOP = "demo-shop.myshopify.com";
    static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            // the data directory in memory: no anonymous Docker volume is left behind by every test run
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> shopify = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withExposedPorts(8080)
            .withCopyFileToContainer(MountableFile.forHostPath("wiremock/mappings"), "/home/wiremock/mappings")
            .waitingFor(Wait.forHttp("/__admin/health").forStatusCode(200));

    @DynamicPropertySource
    static void shopify(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.shopify.shops.store.";
        registry.add(prefix + "base-url", () -> "http://" + shopify.getHost() + ":" + shopify.getMappedPort(8080));
        // the stubs of wiremock/mappings expect the demo token of application.yaml; the test keeps it
        registry.add(prefix + "access-token", () -> "demo-admin-api-token");
        registry.add(prefix + "webhook-secret", () -> SECRET);
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
    }

    @LocalServerPort
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    WireMock stub;
    byte[] webhook;

    @BeforeEach
    void reset() throws Exception {
        stub = new WireMock(shopify.getHost(), shopify.getMappedPort(8080));
        stub.resetToDefaultMappings();
        stub.resetRequests();
        webhook = Files.readAllBytes(Path.of("webhooks/orders-create.json"));
    }

    @Test
    void anAuthenticOrderIsBookedOutTaggedAndFulfilledWithTheTrackingNumber() throws Exception {
        HttpResponse<String> response = deliver(webhook, sign(SECRET, webhook), "wh-1");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("accepted");
        Task pack = awaitTask("wh-1", "packParcel");
        assertThat(runtimeService.getVariable(pack.getProcessInstanceId(), "orderName"))
                .isEqualTo("#1001");
        stub.verifyThat(
                1,
                graphql("query GetOrder(")
                        .withHeader("X-Shopify-Access-Token", equalTo("demo-admin-api-token"))
                        .withRequestBody(matchingJsonPath("$.variables.id", equalTo("gid://shopify/Order/5550001"))));
        // one inventory adjustment per fulfillment order line, each with its own stable idempotency key
        stub.verifyThat(
                1,
                graphql("mutation AdjustInventory(")
                        .withRequestBody(matchingJsonPath(
                                "$.variables.input.changes[0].inventoryItemId",
                                equalTo("gid://shopify/InventoryItem/3310001")))
                        .withRequestBody(matchingJsonPath("$.variables.input.changes[0].delta", equalTo("-2")))
                        .withRequestBody(matchingJsonPath(
                                "$.variables.input.changes[0].locationId", equalTo("gid://shopify/Location/9910001")))
                        .withRequestBody(matchingJsonPath(
                                "$.variables.idempotencyKey",
                                equalTo(pack.getProcessInstanceId()
                                        + "-gid://shopify/FulfillmentOrderLineItem/2210001"))));
        stub.verifyThat(
                1,
                graphql("mutation AdjustInventory(")
                        .withRequestBody(matchingJsonPath("$.variables.input.changes[0].delta", equalTo("-1"))));
        stub.verifyThat(
                1,
                graphql("mutation AddTags(")
                        .withRequestBody(matchingJsonPath("$.variables.tags[0]", equalTo("picked"))));
        stub.verifyThat(0, graphql("mutation CreateFulfillment("));

        taskService.complete(pack.getId(), Map.of("trackingCompany", "DHL Express", "trackingNumber", "JD0146000062"));
        awaitEnd(pack.getProcessInstanceId());

        assertThat(endedActivities(pack.getProcessInstanceId())).contains("orderFulfilled");
        assertThat(historicVariable(pack.getProcessInstanceId(), "fulfillmentId"))
                .isEqualTo("gid://shopify/Fulfillment/1310001");
        stub.verifyThat(
                1,
                graphql("mutation CreateFulfillment(")
                        .withRequestBody(matchingJsonPath(
                                "$.variables.fulfillment.lineItemsByFulfillmentOrder[0].fulfillmentOrderId",
                                equalTo("gid://shopify/FulfillmentOrder/8810001")))
                        .withRequestBody(matchingJsonPath(
                                "$.variables.fulfillment.trackingInfo.number", equalTo("JD0146000062")))
                        .withRequestBody(matchingJsonPath("$.variables.fulfillment.notifyCustomer", equalTo("true"))));
    }

    @Test
    void aForgedWebhookIsRejectedWith401AndNothingIsCalled() throws Exception {
        HttpResponse<String> response = deliver(webhook, sign("not-the-secret", webhook), "wh-forged");

        assertThat(response.statusCode()).isEqualTo(401);
        String id = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey("wh-forged")
                .singleResult()
                .getId();
        assertThat(endedActivities(id)).contains("forged", "webhookRejected").doesNotContain("readOrder");
        stub.verifyThat(0, postRequestedFor(urlEqualTo(GRAPHQL)));
    }

    @Test
    void aRetriedDeliveryOfTheSameWebhookStartsNoSecondFulfilment() throws Exception {
        String hmac = sign(SECRET, webhook);

        assertThat(deliver(webhook, hmac, "wh-2").body()).isEqualTo("accepted");
        assertThat(deliver(webhook, hmac, "wh-2").body()).isEqualTo("duplicate");

        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("wh-2")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aThrottledReadWaitsForTheBucketAndGoesOn() throws Exception {
        stub.register(post(urlEqualTo(GRAPHQL))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.query", new ContainsPattern("query GetOrder(")))
                .inScenario("throttle")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"errors\":[{\"message\":\"Throttled\",\"extensions\":{\"code\":\"THROTTLED\","
                                + "\"documentation\":\"https://shopify.dev/api/usage/limits#rate-limits\"}}],"
                                + "\"extensions\":{\"cost\":{\"requestedQueryCost\":52,\"actualQueryCost\":null,"
                                + "\"throttleStatus\":{\"maximumAvailable\":2000.0,\"currentlyAvailable\":2,"
                                + "\"restoreRate\":100.0}}}}"))
                .willSetStateTo("restored"));

        deliver(webhook, sign(SECRET, webhook), "wh-3");

        awaitTask("wh-3", "packParcel");
        stub.verifyThat(2, graphql("query GetOrder("));
    }

    @Test
    void aRejectedFulfillmentGoesToAPersonAndAMissingScopeIsAnIncident() throws Exception {
        stub.register(post(urlEqualTo(GRAPHQL))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.query", new ContainsPattern("mutation CreateFulfillment(")))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"data\":{\"fulfillmentCreate\":{\"fulfillment\":null,\"userErrors\":[{\"field\":"
                                + "[\"fulfillment\"],\"message\":\"Fulfillment order is already closed\"}]}}}")));
        deliver(webhook, sign(SECRET, webhook), "wh-4");
        Task pack = awaitTask("wh-4", "packParcel");

        taskService.complete(pack.getId(), Map.of("trackingCompany", "DHL Express", "trackingNumber", "JD1"));

        awaitTask("wh-4", "checkFulfillment");

        stub.register(post(urlEqualTo(GRAPHQL))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.query", new ContainsPattern("mutation AddTags(")))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"errors\":[{\"message\":\"Access denied for tagsAdd field. Required access:"
                                + " `write_orders` access scope.\",\"extensions\":{\"code\":\"ACCESS_DENIED\"}}]}")));
        deliver(webhook, sign(SECRET, webhook), "wh-5");
        String id = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey("wh-5")
                .singleResult()
                .getId();
        Incident incident = await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .singleResult(),
                        i -> i != null);
        assertThat(incident.getActivityId()).isEqualTo("tagOrder");
        assertThat(incident.getIncidentMessage())
                .isEqualTo("Shopify shopify addTags (shop 'store') failed with HTTP 200 (GraphQL errors:"
                        + " ACCESS_DENIED)");
    }

    private HttpResponse<String> deliver(byte[] body, String hmac, String webhookId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/webhooks/shopify/orders-create"))
                .header("Content-Type", "application/json")
                .header("X-Shopify-Topic", "orders/create")
                .header("X-Shopify-Hmac-Sha256", hmac)
                .header("X-Shopify-Shop-Domain", SHOP)
                .header("X-Shopify-Webhook-Id", webhookId)
                .header("X-Shopify-API-Version", "2026-10")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String sign(String secret, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(body));
    }

    private static RequestPatternBuilder graphql(String operation) {
        return postRequestedFor(urlEqualTo(GRAPHQL))
                .withRequestBody(matchingJsonPath("$.query", new ContainsPattern(operation)));
    }

    private Task awaitTask(String businessKey, String taskKey) {
        return await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceBusinessKey(businessKey)
                                .taskDefinitionKey(taskKey)
                                .singleResult(),
                        task -> task != null);
    }

    private void awaitEnd(String processInstanceId) {
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(processInstanceId)
                                .finished()
                                .count())
                        .as("process instance %s has ended", processInstanceId)
                        .isEqualTo(1));
    }

    private Object historicVariable(String processInstanceId, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private List<String> endedActivities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
