/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.kthoms.operaton.plugin.scenariotesting.ProcessScenario;
import io.github.kthoms.operaton.plugin.scenariotesting.Scenario;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Scenario tests of the order fulfilment process on the Spring Boot engine and PostgreSQL. Every
 * test says how the process waits ("when the process is at X, do Y") and then asserts the path.
 *
 * <p>The job executor is switched off: scenarios fire timers themselves on a simulated clock, and
 * a running job executor would race with them.
 */
@SpringBootTest(properties = "operaton.bpm.job-execution.enabled=false")
@Testcontainers
class OrderFulfilmentScenarioIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    ProcessEngine engine;

    @Autowired
    StockService stock;

    ProcessScenario order = mock(ProcessScenario.class);
    ProcessScenario notification = mock(ProcessScenario.class);

    @BeforeEach
    void warehouse() {
        stock.setAvailable("laptop", 5);
        stock.setAvailable("monitor", 20);
        // the notification sub-process: the mail service is done as soon as the external task shows up
        when(notification.waitsAtServiceTask("sendConfirmation")).thenReturn(task -> task.complete());
        when(order.runsCallActivity("notifyCustomer")).thenReturn(Scenario.use(notification));
    }

    @Test
    void smallOrderIsPaidShippedAndTheCustomerNotified() {
        when(order.waitsAtServiceTask("chargePayment")).thenReturn(task -> task.complete(Map.of("paid", true)));
        when(order.waitsAtEventBasedGateway("awaitShipment"))
                .thenReturn(gateway -> gateway.defer(
                        "PT6H",
                        () -> gateway.getEventSubscription("shipmentConfirmed").receive()));

        Scenario run = Scenario.run(order)
                .startByKey("order-fulfilment", Map.of("sku", "monitor", "quantity", 2, "amount", 300))
                .engine(engine)
                .execute();

        InOrder path = inOrder(order);
        path.verify(order).hasCompleted("reserveStock");
        path.verify(order).hasCompleted("chargePayment");
        path.verify(order).hasCompleted("shipmentConfirmed");
        path.verify(order).hasCompleted("notifyCustomer");
        path.verify(order).hasCompleted("orderCompleted");
        verify(order, never()).hasStarted("reviewOrder");
        verify(notification).hasCompleted("customerNotified");
        assertThat(run.instances(notification)).hasSize(1);
        assertThat(stock.available("monitor")).isEqualTo(18);
    }

    @Test
    void highValueOrderWaitsForAnApprovalThatSalesGives() {
        when(order.waitsAtUserTask("reviewOrder")).thenReturn(task -> task.complete(Map.of("approved", true)));
        when(order.waitsAtServiceTask("chargePayment")).thenReturn(task -> task.complete());
        when(order.waitsAtEventBasedGateway("awaitShipment"))
                .thenReturn(gateway ->
                        gateway.getEventSubscription("shipmentConfirmed").receive());

        Scenario.run(order)
                .startByKey("order-fulfilment", Map.of("sku", "laptop", "quantity", 1, "amount", 1800))
                .engine(engine)
                .execute();

        InOrder path = inOrder(order);
        path.verify(order).hasCompleted("reviewOrder");
        path.verify(order).hasCompleted("chargePayment");
        path.verify(order).hasCompleted("orderCompleted");
        assertThat(stock.available("laptop")).isEqualTo(4);
    }

    @Test
    void declinedHighValueOrderIsCancelledAndTheStockComesBack() {
        when(order.waitsAtUserTask("reviewOrder")).thenReturn(task -> task.complete(Map.of("approved", false)));

        Scenario.run(order)
                .startByKey("order-fulfilment", Map.of("sku", "laptop", "quantity", 2, "amount", 3600))
                .engine(engine)
                .execute();

        verify(order).hasCompleted("cancelOrder");
        verify(order).hasCompleted("orderCancelled");
        verify(order, never()).hasStarted("chargePayment");
        assertThat(stock.available("laptop")).isEqualTo(5);
    }

    @Test
    void orderForUnavailableStockIsRejectedWithoutAnyWaitState() {
        // no actions at all: the process never waits, so a scenario with nothing stubbed is enough
        Scenario.run(order)
                .startByKey("order-fulfilment", Map.of("sku", "laptop", "quantity", 9, "amount", 200))
                .engine(engine)
                .execute();

        verify(order).hasCompleted("orderRejected");
        verify(order, never()).hasStarted("chargePayment");
        assertThat(stock.available("laptop")).isEqualTo(5);
    }

    @Test
    void orderForAnUnknownArticleFailsTheRunInsteadOfBeingRejectedForStock() {
        assertThatThrownBy(() -> Scenario.run(order)
                        .startByKey("order-fulfilment", Map.of("sku", "toaster", "quantity", 1, "amount", 20))
                        .engine(engine)
                        .execute())
                .hasMessageContaining("unknown article 'toaster'");

        verify(order, never()).hasCompleted("orderRejected");
    }

    @Test
    void orderThatIsNeverShippedIsCancelledAfterThreeDays() {
        when(order.waitsAtServiceTask("chargePayment")).thenReturn(task -> task.complete());
        when(order.waitsAtEventBasedGateway("awaitShipment")).thenReturn(gateway -> {});
        List<Date> clock = new ArrayList<>();
        doAnswer(call -> clock.add(ClockUtil.getCurrentTime())).when(order).hasStarted("orderReceived");
        doAnswer(call -> clock.add(ClockUtil.getCurrentTime())).when(order).hasStarted("cancelOrder");

        Scenario.run(order)
                .startByKey("order-fulfilment", Map.of("sku", "monitor", "quantity", 4, "amount", 500))
                .engine(engine)
                .execute();

        verify(order).hasCompleted("shipmentTimeout");
        verify(order).hasCompleted("orderCancelled");
        verify(order, never()).hasStarted("notifyCustomer");
        assertThat(Duration.ofMillis(clock.get(1).getTime() - clock.get(0).getTime()))
                .isEqualTo(Duration.ofDays(3));
        assertThat(stock.available("monitor")).isEqualTo(20);
    }

    @Test
    void forgottenWaitStateFailsTheScenarioAndNamesIt() {
        // chargePayment has no action: the scenario must not silently skip it
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Scenario.run(order)
                        .startByKey("order-fulfilment", Map.of("sku", "monitor", "quantity", 1, "amount", 100))
                        .engine(engine)
                        .execute())
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("waits at an unexpected ServiceTask 'chargePayment'");
        verify(order, never()).hasCompleted("orderCompleted");
    }
}
