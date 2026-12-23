/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksPlugin;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTaskClient;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTaskClientException;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.TaskResult;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.example.worker.OrderWorker;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.example.worker.Warehouse;
import io.grpc.Status;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the order process end to end against PostgreSQL: the engine with the plugin's gRPC server on a free
 * port, and the Java worker connected over gRPC with its bearer token. Covers the happy path, both error paths
 * (BPMN errors from the worker), long polling, and the engine's authorization of the worker's user.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "operaton.extensions.plugin.grpc-external-tasks.port=0",
            "operaton.extensions.plugin.grpc-external-tasks.poll-interval-millis=500",
            "operaton.extensions.plugin.grpc-external-tasks.bearer-tokens.worker=" + OrderFulfilmentIT.WORKER_TOKEN,
            "operaton.extensions.plugin.grpc-external-tasks.bearer-tokens.visitor=visitor-token-0123456789abcdef"
        })
@Testcontainers
class OrderFulfilmentIT {

    static final String WORKER_TOKEN = "it-worker-token-0123456789abcdef";
    static final String VISITOR_TOKEN = "visitor-token-0123456789abcdef";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Autowired
    IdentityService identityService;

    @Autowired
    GrpcExternalTasksPlugin plugin;

    Warehouse warehouse;
    OrderWorker worker;

    @BeforeEach
    void startWorker() {
        warehouse = new Warehouse(Map.of("widget", 10, "gadget", 1));
        worker = new OrderWorker(client(WORKER_TOKEN).workerId("it-worker").build(), warehouse).start();
    }

    @AfterEach
    void stopWorker() {
        worker.close();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(plugin.pendingRequests()).isZero());
    }

    private ExternalTaskClient.Builder client(String token) {
        return ExternalTaskClient.builder()
                .target("127.0.0.1:" + plugin.getPort())
                .plaintext()
                .bearerToken(token)
                .retryTimeout(Duration.ofMillis(200));
    }

    private ProcessInstance order(String sku, int quantity, double amount) {
        return runtimeService.startProcessInstanceByKey(
                "order-fulfilment", Map.of("customer", "alice", "sku", sku, "quantity", quantity, "amount", amount));
    }

    private void awaitEnd(ProcessInstance instance, String endEvent) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricActivityInstanceQuery()
                                .processInstanceId(instance.getId())
                                .activityId(endEvent)
                                .finished()
                                .count())
                        .as("the order ends in " + endEvent)
                        .isEqualTo(1));
    }

    private Object variable(ProcessInstance instance, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    @Test
    void anOrderIsReservedChargedAndShipped() {
        ProcessInstance instance = order("widget", 2, 99.5);

        awaitEnd(instance, "orderShipped");

        assertThat(variable(instance, "reservationId")).isInstanceOf(String.class);
        assertThat((String) variable(instance, "receiptId")).startsWith("receipt-");
        assertThat(variable(instance, "trackingNumber")).isEqualTo("TRK-" + instance.getId());
        assertThat(warehouse.available("widget")).isEqualTo(8);
    }

    @Test
    void anOrderForMoreThanTheWarehouseHasIsRejected() {
        ProcessInstance instance = order("gadget", 5, 20.0);

        awaitEnd(instance, "orderRejected");

        assertThat(variable(instance, "rejectionReason")).isEqualTo("out of stock: gadget");
        assertThat(warehouse.available("gadget")).isEqualTo(1);
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("chargePayment")
                        .count())
                .isZero();
    }

    @Test
    void aDeclinedPaymentReleasesTheStockAndCancelsTheOrder() {
        ProcessInstance instance = order("widget", 3, 900.0);

        awaitEnd(instance, "orderCancelled");

        assertThat(variable(instance, "declineReason")).isEqualTo("credit limit exceeded");
        assertThat(warehouse.available("widget")).isEqualTo(10);
        assertThat(warehouse.reservations()).isZero();
    }

    @Test
    void theWorkerIsWaitingBeforeTheOrderExistsAndTakesSeveralOrdersAtOnce() {
        // one waiting request per subscription, held by the server without a database connection
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(plugin.pendingRequests()).isEqualTo(4));

        ProcessInstance first = order("widget", 1, 10.0);
        ProcessInstance second = order("widget", 1, 20.0);
        ProcessInstance third = order("widget", 1, 30.0);

        awaitEnd(first, "orderShipped");
        awaitEnd(second, "orderShipped");
        awaitEnd(third, "orderShipped");
        assertThat(warehouse.available("widget")).isEqualTo(7);
    }

    @Test
    void aWorkerWithAnUnknownTokenIsRefusedWithoutBeingRetried() {
        AtomicReference<Throwable> reported = new AtomicReference<>();
        try (ExternalTaskClient intruder = client("not-a-token-of-the-engine-0123456789")
                .errorListener(reported::set)
                .build()) {
            intruder.subscribe("reserve-stock", Duration.ofSeconds(30), (task, context) -> TaskResult.complete());

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(reported.get()).isNotNull());

            assertThat(reported.get())
                    .isInstanceOfSatisfying(
                            ExternalTaskClientException.class,
                            e -> assertThat(e.code()).isEqualTo(Status.Code.UNAUTHENTICATED));
        }
    }

    @Test
    void theEngineAuthorizationKeepsAUserWithoutPermissionsAwayFromTheTasks() throws Exception {
        // visitor is a valid user with a valid token, but the engine grants it nothing
        if (identityService.createUserQuery().userId("visitor").count() == 0) {
            var visitor = identityService.newUser("visitor");
            visitor.setPassword("unused-password-1");
            identityService.saveUser(visitor);
        }
        AtomicReference<Object> seen = new AtomicReference<>();
        try (ExternalTaskClient visitor =
                client(VISITOR_TOKEN).workerId("visitor").build()) {
            visitor.subscribe("ship-order", Duration.ofSeconds(30), (task, context) -> {
                seen.set(task);
                return TaskResult.complete();
            });
            ProcessInstance instance = order("widget", 1, 10.0);

            awaitEnd(instance, "orderShipped"); // the warehouse worker did it
            assertThat(seen.get()).isNull();
        }
    }
}
