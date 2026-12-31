/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.example;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.matching.ContainsPattern;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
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
 * compose.yaml (wiremock/mappings, in the shapes of the Admin API reference), whose error answers are keyed
 * by the order ids of the sample webhooks (webhooks/); the test registers no stubs of its own. The webhook is
 * posted to the application's endpoint over HTTP, signed as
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

    @Autowired
    ManagementService managementService;

    WireMock stub;

    @BeforeEach
    void reset() throws Exception {
        // an earlier test may leave a job running (it started an instance and asserted on the answer only): its
        // Shopify calls must not land in this test's request journal
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(managementService
                                .createJobQuery()
                                .withRetriesLeft()
                                .count())
                        .isZero());
        stub = new WireMock(shopify.getHost(), shopify.getMappedPort(8080));
        // the stubs of wiremock/mappings, as compose.yaml serves them, with their scenarios at the start
        stub.resetToDefaultMappings();
        stub.resetScenarios();
        stub.resetRequests();
    }

    @Test
    void anAuthenticOrderIsTaggedAndFulfilledWithTheTrackingNumberAndNoStockIsBookedByHand() throws Exception {
        byte[] webhook = webhook("orders-create.json");
        HttpResponse<String> response = deliver(webhook, sign(SECRET, webhook), "wh-1");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("accepted");
        Task pack = awaitTask(key(5550001), "packParcel");
        assertThat(runtimeService.getVariable(pack.getProcessInstanceId(), "orderName"))
                .isEqualTo("#1001");
        stub.verifyThat(
                1,
                graphql("query GetOrder(")
                        .withHeader("X-Shopify-Access-Token", equalTo("demo-admin-api-token"))
                        .withRequestBody(matchingJsonPath("$.variables.id", equalTo("gid://shopify/Order/5550001"))));
        // Shopify moves the stock itself (available on order, committed on fulfilment): the process books none
        stub.verifyThat(0, graphql("mutation AdjustInventory("));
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
    void aForgedOrTamperedWebhookIsRejectedWith401AndNothingIsStartedOrCalled() throws Exception {
        byte[] webhook = withOrder(webhook("orders-create.json"), 5550006);
        long before = historyService.createHistoricProcessInstanceQuery().count();

        HttpResponse<String> forged = deliver(webhook, sign("not-the-secret", webhook), "wh-forged");
        HttpResponse<String> tampered = deliver(
                new String(webhook, StandardCharsets.UTF_8)
                        .replace("59.80", "0.01")
                        .getBytes(StandardCharsets.UTF_8),
                sign(SECRET, webhook),
                "wh-tampered");

        assertThat(forged.statusCode()).isEqualTo(401);
        assertThat(forged.body()).isEqualTo("rejected");
        assertThat(tampered.statusCode()).isEqualTo(401);
        assertThat(historyService.createHistoricProcessInstanceQuery().count()).isEqualTo(before);
        stub.verifyThat(0, postRequestedFor(urlEqualTo(GRAPHQL)));
    }

    @Test
    void aGenuineDeliveryOfAnotherTopicOrResourceIsRefusedWith400AndNothingIsStarted() throws Exception {
        byte[] webhook = withOrder(webhook("orders-create.json"), 5550007);
        byte[] product = new String(webhook, StandardCharsets.UTF_8)
                .replace("gid://shopify/Order/", "gid://shopify/Product/")
                .getBytes(StandardCharsets.UTF_8);
        long before = historyService.createHistoricProcessInstanceQuery().count();

        HttpResponse<String> otherTopic = deliver(webhook, sign(SECRET, webhook), "wh-cancelled", "orders/cancelled");
        HttpResponse<String> otherResource = deliver(product, sign(SECRET, product), "wh-product");

        assertThat(otherTopic.statusCode()).isEqualTo(400);
        assertThat(otherResource.statusCode()).isEqualTo(400);
        assertThat(historyService.createHistoricProcessInstanceQuery().count()).isEqualTo(before);
        stub.verifyThat(0, postRequestedFor(urlEqualTo(GRAPHQL)));
    }

    @Test
    void aBodyOverOneMebibyteIsRefusedWith413BeforeItIsVerified() throws Exception {
        byte[] large = new byte[OrderWebhookController.MAX_BODY_BYTES + 1];
        Arrays.fill(large, (byte) ' ');
        large[0] = '{';
        large[large.length - 1] = '}';
        long before = historyService.createHistoricProcessInstanceQuery().count();

        HttpResponse<String> response = deliver(large, sign(SECRET, large), "wh-large");

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(historyService.createHistoricProcessInstanceQuery().count()).isEqualTo(before);
        stub.verifyThat(0, postRequestedFor(urlEqualTo(GRAPHQL)));
    }

    @Test
    void aRetriedOrReplayedDeliveryOfTheSameOrderStartsNoSecondFulfilment() throws Exception {
        byte[] webhook = withOrder(webhook("orders-create.json"), 5550005);
        String hmac = sign(SECRET, webhook);

        HttpResponse<String> first = deliver(webhook, hmac, "wh-2");
        // Shopify's retry carries the same webhook id; a replay of the captured delivery may carry any id
        HttpResponse<String> retried = deliver(webhook, hmac, "wh-2");
        HttpResponse<String> replayed = deliver(webhook, hmac, "wh-replayed-with-a-new-id");

        assertThat(first.body()).isEqualTo("accepted");
        assertThat(retried.body()).isEqualTo("duplicate");
        assertThat(replayed.statusCode()).isEqualTo(200);
        assertThat(replayed.body()).isEqualTo("duplicate");
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey(key(5550005))
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aThrottledReadWaitsForTheBucketAndGoesOn() throws Exception {
        byte[] webhook = webhook("orders-create-throttled.json");

        deliver(webhook, sign(SECRET, webhook), "wh-3");

        Task pack = awaitTask(key(5550002), "packParcel");
        assertThat(runtimeService.getVariable(pack.getProcessInstanceId(), "orderName"))
                .isEqualTo("#1002");
        stub.verifyThat(2, graphql("query GetOrder("));
    }

    @Test
    void aRejectedFulfillmentGoesToAPerson() throws Exception {
        byte[] webhook = webhook("orders-create-closed.json");
        deliver(webhook, sign(SECRET, webhook), "wh-4");
        Task pack = awaitTask(key(5550004), "packParcel");

        taskService.complete(pack.getId(), Map.of("trackingCompany", "DHL Express", "trackingNumber", "JD1"));

        awaitTask(key(5550004), "checkFulfillment");
        assertThat(endedActivities(pack.getProcessInstanceId())).contains("fulfillmentRejected");
    }

    @Test
    void aMissingScopeIsAnIncidentOnTheFailingTaskOnly() throws Exception {
        byte[] webhook = webhook("orders-create-missing-scope.json");
        deliver(webhook, sign(SECRET, webhook), "wh-5");
        String id = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(key(5550003))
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
        // the engine retried the tag job 3 times in all, and the process never touches the stock
        stub.verifyThat(0, graphql("mutation AdjustInventory("));
        stub.verifyThat(3, graphql("mutation AddTags("));
    }

    @Test
    void anOrderWithoutAFulfillmentOrderEndsAtNothingToFulfilWithoutTaggingOrFulfilling() throws Exception {
        byte[] webhook = webhook("orders-create-nothing-to-fulfil.json");

        deliver(webhook, sign(SECRET, webhook), "wh-6");

        String id = awaitFinishedInstance(key(5550008));
        assertThat(endedActivities(id)).contains("nothingToFulfil").doesNotContain("tagOrder", "orderFulfilled");
        assertThat(runtimeService.createIncidentQuery().processInstanceId(id).count())
                .isZero();
        stub.verifyThat(1, graphql("query GetOrder("));
        stub.verifyThat(0, graphql("mutation AddTags("));
        stub.verifyThat(0, graphql("mutation CreateFulfillment("));
    }

    @Test
    void anOrderWhoseFulfillmentOrderIsClosedWithNothingRemainingEndsAtNothingToFulfil() throws Exception {
        byte[] webhook = webhook("orders-create-already-fulfilled.json");

        deliver(webhook, sign(SECRET, webhook), "wh-7");

        String id = awaitFinishedInstance(key(5550009));
        assertThat(endedActivities(id)).contains("nothingToFulfil").doesNotContain("tagOrder", "orderFulfilled");
        stub.verifyThat(0, graphql("mutation AddTags("));
        stub.verifyThat(0, graphql("mutation CreateFulfillment("));
    }

    @Test
    void theOpenFulfillmentOrderIsFulfilledEvenWhenAClosedOneComesFirst() throws Exception {
        byte[] webhook = withOrder(webhook("orders-create.json"), 5550010);
        deliver(webhook, sign(SECRET, webhook), "wh-8");
        Task pack = awaitTask(key(5550010), "packParcel");

        taskService.complete(pack.getId(), Map.of("trackingCompany", "DHL Express", "trackingNumber", "JD2"));
        awaitEnd(pack.getProcessInstanceId());

        assertThat(endedActivities(pack.getProcessInstanceId())).contains("orderFulfilled");
        stub.verifyThat(
                1,
                graphql("mutation CreateFulfillment(")
                        .withRequestBody(matchingJsonPath(
                                "$.variables.fulfillment.lineItemsByFulfillmentOrder[0].fulfillmentOrderId",
                                equalTo("gid://shopify/FulfillmentOrder/8810010"))));
    }

    @Test
    void anOpenFulfillmentOrderWithNothingRemainingEndsAtNothingToFulfilEvenWhenAClosedOneHasQuantityLeft()
            throws Exception {
        // the open order (8810011) has nothing remaining, a closed one (8810012) a quantity: the gate checks the
        // fulfillment order that would be fulfilled, not any line of any fulfillment order
        byte[] webhook = new String(webhook("orders-create-already-fulfilled.json"), StandardCharsets.UTF_8)
                .replace("5550009", "5550011")
                .getBytes(StandardCharsets.UTF_8);

        deliver(webhook, sign(SECRET, webhook), "wh-9");

        String id = awaitFinishedInstance(key(5550011));
        assertThat(endedActivities(id)).contains("nothingToFulfil").doesNotContain("tagOrder", "orderFulfilled");
        stub.verifyThat(0, graphql("mutation AddTags("));
        stub.verifyThat(0, graphql("mutation CreateFulfillment("));
    }

    /** The business key the controller derives from the signed body. */
    private static String key(long orderNumber) {
        return "orders/create:gid://shopify/Order/" + orderNumber;
    }

    private static byte[] webhook(String name) throws Exception {
        return Files.readAllBytes(Path.of("webhooks", name));
    }

    private static byte[] withOrder(byte[] body, long orderNumber) {
        return new String(body, StandardCharsets.UTF_8)
                .replace("5550001", Long.toString(orderNumber))
                .getBytes(StandardCharsets.UTF_8);
    }

    private HttpResponse<String> deliver(byte[] body, String hmac, String webhookId) throws Exception {
        return deliver(body, hmac, webhookId, "orders/create");
    }

    private HttpResponse<String> deliver(byte[] body, String hmac, String webhookId, String topic) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/webhooks/shopify/orders-create"))
                .header("Content-Type", "application/json")
                .header("X-Shopify-Topic", topic)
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

    /** Waits for the process instance with this business key to end and returns its id. */
    private String awaitFinishedInstance(String businessKey) {
        return await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(businessKey)
                                .finished()
                                .singleResult(),
                        instance -> instance != null)
                .getId();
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
