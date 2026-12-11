/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the order payment process end to end: PostgreSQL for the engine, stripe-mock (Stripe's own mock server, built
 * from the OpenAPI spec of the real API) for Stripe, the job executor running the asynchronous Stripe tasks.
 * stripe-mock keeps no state, so the effect on "Stripe" is read from what it echoes of the requests.
 */
@SpringBootTest
@Testcontainers
class OrderPaymentIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> stripe = new GenericContainer<>("stripe/stripe-mock:v0.207.0")
            .withExposedPorts(12111)
            .waitingFor(Wait.forListeningPort());

    @DynamicPropertySource
    static void stripeBaseUrl(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.stripe.accounts.shop.base-url",
                () -> "http://" + stripe.getHost() + ":" + stripe.getMappedPort(12111));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private ProcessInstance placeOrder(String orderId, String captureMethod) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("orderId", orderId);
        variables.put("email", "jane@example.com");
        variables.put("name", "Jane Doe");
        variables.put("amount", 4999L);
        variables.put("currency", "eur");
        if (captureMethod != null) {
            variables.put("captureMethod", captureMethod);
        }
        return runtimeService.startProcessInstanceByKey("order-payment", orderId, variables);
    }

    private void awaitPaymentWait(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(60))
                .until(() -> runtimeService
                                .createExecutionQuery()
                                .processInstanceId(instance.getId())
                                .messageEventSubscriptionName("payment-succeeded")
                                .count()
                        == 1);
    }

    private Task awaitReviewTask(ProcessInstance instance) {
        runtimeService
                .createMessageCorrelation("payment-succeeded")
                .processInstanceId(instance.getId())
                .correlate();
        return taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("reviewOrder")
                .singleResult();
    }

    private HistoricProcessInstance awaitFinished(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(60))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count()
                        == 1);
        return historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private Object variable(ProcessInstance instance, String name) {
        var value = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private String endEvent(ProcessInstance instance) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .filter(a -> "noneEndEvent".equals(a.getActivityType()))
                .map(a -> a.getActivityId())
                .findFirst()
                .orElseThrow(() -> new AssertionError("the process instance has not reached an end event"));
    }

    @Test
    void anOrderIsPaidWhenStripeConfirmsTheIntent() {
        ProcessInstance instance = placeOrder("order-paid-1", null);
        awaitPaymentWait(instance);

        assertThat(variable(instance, "customerId")).asString().startsWith("cus_");
        assertThat(variable(instance, "paymentIntentId")).asString().startsWith("pi_");
        assertThat(variable(instance, "paymentStatus")).isEqualTo("requires_payment_method");

        Task review = awaitReviewTask(instance);
        taskService.complete(review.getId(), Map.of("refundRequested", false));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("orderPaid");
        assertThat(variable(instance, "refundId")).isNull();
    }

    @Test
    void aRefundedOrderRefundsTheIntentThatWasCreated() {
        ProcessInstance instance = placeOrder("order-refunded-1", null);
        awaitPaymentWait(instance);
        Task review = awaitReviewTask(instance);

        taskService.complete(review.getId(), Map.of("refundRequested", true));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("orderRefunded");
        assertThat(variable(instance, "refundId")).asString().startsWith("re_");
        assertThat(variable(instance, "refundStatus")).isEqualTo("succeeded");
        assertThat(variable(instance, "refundPaymentIntent")).isEqualTo(variable(instance, "paymentIntentId"));
        assertThat(variable(instance, "refundReason")).isEqualTo("requested_by_customer");
        assertThat(variable(instance, "refundIdempotencyKey"))
                .asString()
                .startsWith("operaton-" + instance.getId() + "-")
                .endsWith("-refundPayment-1");
    }

    @Test
    void anOrderStripeRejectsEndsAsRejectedNotAsAnIncident() {
        ProcessInstance instance = placeOrder("order-rejected-1", "later");

        awaitFinished(instance);

        assertThat(endEvent(instance)).isEqualTo("orderRejected");
        assertThat(variable(instance, "paymentError"))
                .asString()
                .startsWith("Stripe rejected stripe-payment-intent-create on Stripe account 'shop': HTTP 400, type"
                        + " invalid_request_error")
                .contains("idempotency key operaton-" + instance.getId() + "-");
        assertThat(variable(instance, "paymentIntentId")).isNull();
        assertThat(variable(instance, "customerId")).asString().startsWith("cus_");
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }
}
