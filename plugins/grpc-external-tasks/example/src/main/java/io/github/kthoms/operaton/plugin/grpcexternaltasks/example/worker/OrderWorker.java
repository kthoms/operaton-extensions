/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.example.worker;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTask;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTaskClient;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.TaskResult;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * The warehouse and payment worker of the order process, a plain Java program that speaks gRPC to the engine and
 * needs no engine classes. It subscribes to the four topics of the process; every handler runs on the client's
 * own threads and decides the outcome of its task:
 * <ul>
 *   <li>{@code reserve-stock}: reserves the items or throws the BPMN error {@code OUT_OF_STOCK};
 *   <li>{@code charge-payment}: charges the card or throws the BPMN error {@code PAYMENT_DECLINED} above the
 *       credit limit;
 *   <li>{@code release-stock}: puts the reservation back after a declined payment;
 *   <li>{@code ship-order}: hands the parcel over and reports its tracking number.
 * </ul>
 * A handler that throws fails its task with a retry; after the retries the engine opens an incident.
 */
public final class OrderWorker implements AutoCloseable {

    /** Orders above this amount are declined. */
    public static final double CREDIT_LIMIT = 500.0;

    private final ExternalTaskClient client;
    private final Warehouse warehouse;

    public OrderWorker(ExternalTaskClient client, Warehouse warehouse) {
        this.client = client;
        this.warehouse = warehouse;
    }

    /** Subscribes to the topics of the order process. */
    public OrderWorker start() {
        Duration lock = Duration.ofSeconds(30);
        client.subscribe("reserve-stock", lock, (task, context) -> reserveStock(task));
        client.subscribe("charge-payment", lock, (task, context) -> chargePayment(task));
        client.subscribe("release-stock", lock, (task, context) -> releaseStock(task));
        client.subscribe("ship-order", lock, (task, context) -> shipOrder(task));
        return this;
    }

    TaskResult reserveStock(ExternalTask task) {
        String sku = (String) task.value("sku");
        int quantity = (Integer) task.value("quantity");
        Warehouse.Reservation reservation = warehouse.reserve(sku, quantity);
        if (reservation == null) {
            return new TaskResult.BpmnError(
                    "OUT_OF_STOCK", "not enough stock", Map.of("rejectionReason", "out of stock: " + sku));
        }
        return TaskResult.complete(Map.of("reservationId", reservation.id()));
    }

    TaskResult chargePayment(ExternalTask task) {
        double amount = (Double) task.value("amount");
        if (amount > CREDIT_LIMIT) {
            return new TaskResult.BpmnError(
                    "PAYMENT_DECLINED", "over the credit limit", Map.of("declineReason", "credit limit exceeded"));
        }
        return TaskResult.complete(Map.of("receiptId", "receipt-" + UUID.randomUUID()));
    }

    TaskResult releaseStock(ExternalTask task) {
        warehouse.release((String) task.value("reservationId"));
        return TaskResult.complete();
    }

    TaskResult shipOrder(ExternalTask task) {
        return TaskResult.complete(Map.of("trackingNumber", "TRK-" + task.processInstanceId()));
    }

    @Override
    public void close() {
        client.close();
    }

    /**
     * Runs the worker against an engine: {@code GRPC_TARGET} (default localhost:9090) and {@code GRPC_TOKEN} (the
     * bearer token of the engine user the worker runs as).
     */
    public static void main(String[] args) throws InterruptedException {
        String target = System.getenv().getOrDefault("GRPC_TARGET", "localhost:9090");
        String token = System.getenv("GRPC_TOKEN");
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("set GRPC_TOKEN to the bearer token of the worker's engine user");
        }
        ExternalTaskClient client = ExternalTaskClient.builder()
                .target(target)
                .plaintext() // use tls(ClientTls.caCertificate("ca.pem")) for an engine on another host
                .bearerToken(token)
                .workerId("warehouse-worker-" + UUID.randomUUID())
                .build();
        OrderWorker worker = new OrderWorker(client, new Warehouse(Map.of("widget", 10, "gadget", 2))).start();
        Runtime.getRuntime().addShutdownHook(new Thread(worker::close));
        Thread.currentThread().join();
    }
}
