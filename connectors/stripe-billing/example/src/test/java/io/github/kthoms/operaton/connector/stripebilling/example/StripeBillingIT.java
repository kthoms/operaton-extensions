/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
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
 * Runs both processes end to end: PostgreSQL for the engine, stripe-mock (Stripe's own mock server, built from the
 * OpenAPI spec of the real API) for Stripe, the job executor running the asynchronous Stripe tasks. stripe-mock keeps
 * no state, so the effect on "Stripe" is read from what it echoes of the requests.
 */
@SpringBootTest
@Testcontainers
class StripeBillingIT {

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
                "operaton.extensions.connector.stripe-billing.accounts.shop.base-url",
                () -> "http://" + stripe.getHost() + ":" + stripe.getMappedPort(12111));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private ProcessInstance subscribe(String customerId) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("customerId", customerId);
        variables.put("priceId", "price_demo_monthly");
        variables.put("quantity", 5L);
        variables.put("trialDays", 14L);
        variables.put("accountId", "acme-42");
        return runtimeService.startProcessInstanceByKey("subscription-lifecycle", variables);
    }

    private Task awaitTask(ProcessInstance instance, String taskDefinitionKey) {
        await().atMost(Duration.ofSeconds(60))
                .until(() -> taskService
                                .createTaskQuery()
                                .processInstanceId(instance.getId())
                                .taskDefinitionKey(taskDefinitionKey)
                                .count()
                        == 1);
        return taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey(taskDefinitionKey)
                .singleResult();
    }

    private void awaitFinished(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(60))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count()
                        == 1);
    }

    private Object variable(ProcessInstance instance, String name) {
        var value = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                // the process-instance scope only: a task's input parameter of the same name is a second, local
                // instance
                .activityInstanceIdIn(instance.getId())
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
    void aSubscriptionIsCreatedChangedAndCancelledAtThePeriodEnd() {
        ProcessInstance instance = subscribe("cus_demo123");

        Task review = awaitTask(instance, "reviewSubscription");
        assertThat(variable(instance, "subscriptionId")).asString().startsWith("sub_");
        assertThat(variable(instance, "itemId")).asString().startsWith("si_");
        assertThat(variable(instance, "subscriptionStatus")).isNotNull();

        taskService.complete(review.getId(), Map.of("decision", "changeSeats", "newQuantity", 8L));
        await().atMost(Duration.ofSeconds(60))
                .until(() -> taskService
                                .createTaskQuery()
                                .processInstanceId(instance.getId())
                                .taskDefinitionKey("reviewSubscription")
                                .count()
                        == 1);
        assertThat(runtimeService.getVariable(instance.getId(), "quantity")).isEqualTo(8L);

        Task second = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("reviewSubscription")
                .singleResult();
        taskService.complete(second.getId(), Map.of("decision", "cancelAtPeriodEnd"));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("cancellationScheduled");
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void aSubscriptionCancelledNowIsCancelledByTheDelegate() {
        ProcessInstance instance = subscribe("cus_demo456");
        Task review = awaitTask(instance, "reviewSubscription");

        taskService.complete(review.getId(), Map.of("decision", "cancelNow"));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("subscriptionCancelled");
        assertThat(variable(instance, "cancelledId")).isEqualTo(variable(instance, "subscriptionId"));
        assertThat(variable(instance, "cancelledObject")).isEqualTo("subscription");
        assertThat(variable(instance, "cancelledIdempotencyKey"))
                .as("Stripe ignores a key on DELETE, so none is derived or sent")
                .isNull();
    }

    @Test
    void aSubscriptionStripeRejectsEndsAsRejectedNotAsAnIncident() {
        // "tomorrow" is neither "now" nor a Unix timestamp: stripe-mock's schema check answers invalid_request_error
        Map<String, Object> variables = new HashMap<>();
        variables.put("customerId", "cus_demo123");
        variables.put("priceId", "price_demo_monthly");
        variables.put("quantity", 5L);
        variables.put("trialEnd", "tomorrow");
        variables.put("accountId", "acme-42");
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("subscription-lifecycle", variables);

        awaitFinished(instance);

        assertThat(endEvent(instance)).isEqualTo("subscriptionRejected");
        assertThat(variable(instance, "subscriptionError"))
                .asString()
                .startsWith(
                        "Stripe rejected stripe-billing-subscription-create on Stripe account 'shop': HTTP 400, type"
                                + " invalid_request_error")
                .contains("idempotency key operaton-" + instance.getId() + "-");
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void anAuthorizedPaymentIsCapturedWhenTheOrderShips() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "order-shipment", Map.of("orderId", "4711", "paymentIntentId", "pi_demo123", "amountToCapture", 1500L));
        Task ship = awaitTask(instance, "shipOrder");

        taskService.complete(ship.getId(), Map.of("shipped", true));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("paymentCaptured");
        assertThat(variable(instance, "paymentStatus")).isNotNull();
    }

    @Test
    void aPaymentIsReleasedWhenTheOrderCannotBeShipped() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "order-shipment", Map.of("orderId", "4712", "paymentIntentId", "pi_demo456"));
        Task ship = awaitTask(instance, "shipOrder");

        taskService.complete(ship.getId(), Map.of("shipped", false));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("paymentReleased");
        assertThat(variable(instance, "releasedId")).isEqualTo("pi_demo456");
        assertThat(variable(instance, "releasedObject")).isEqualTo("payment_intent");
        assertThat(variable(instance, "releasedIdempotencyKey"))
                .asString()
                .startsWith("operaton-" + instance.getId() + "-")
                .endsWith("-releasePayment-1");
    }
}
