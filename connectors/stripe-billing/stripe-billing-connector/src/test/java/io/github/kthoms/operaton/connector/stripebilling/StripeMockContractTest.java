/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every action against stripe-mock, Stripe's own server built from its OpenAPI spec: it rejects a request whose
 * parameters, types or enum values do not exist in the real API, so these tests prove the encoding of each action,
 * not only that the connector can talk HTTP. stripe-mock keeps no state and answers with fixtures that echo the
 * request fields it knows, so the assertions cover the shape of the result and the echoed scalar fields.
 */
class StripeMockContractTest {

    private static final CallContext CONTEXT = new CallContext("pi-1", "job-1", "task");
    private static StripeAccountRegistry registry;

    @BeforeAll
    static void registry() {
        StripeStubs.stripeMockUrl();
        registry = new StripeAccountRegistry(Map.of("mock", TestAccounts.stripeMock()), null);
    }

    private static Map<String, Object> run(StripeAction action, Object... namesAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            parameters.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return action.execute(registry, parameters, true, Set.of(), CONTEXT);
    }

    @Test
    void subscriptionCreateSendsEveryFieldInAFormStripeAccepts() {
        Map<String, Object> result = run(
                StripeAction.SUBSCRIPTION_CREATE,
                "customer",
                "cus_9",
                "items",
                List.of(Map.of("price", "price_basic", "quantity", 3), Map.of("price", "price_addon")),
                "trialPeriodDays",
                14,
                "defaultPaymentMethod",
                "pm_card_visa",
                "collectionMethod",
                "charge_automatically",
                "paymentBehavior",
                "default_incomplete",
                "prorationBehavior",
                "create_prorations",
                "cancelAtPeriodEnd",
                false,
                "description",
                "Pro plan",
                "metadata",
                Map.of("order", "4711"));

        assertThat(result.get("id")).asString().startsWith("sub_");
        assertThat(result)
                .containsEntry("object", "subscription")
                .containsEntry("httpStatus", 200)
                .containsEntry("requestId", "req_123")
                .containsEntry("idempotencyKey", "operaton-pi-1-job-1-task-1")
                .containsEntry("idempotentReplayed", false);
        assertThat(result.get("responseJson")).asString().contains("\"object\":\"subscription\"");
    }

    @Test
    void subscriptionCreateWithItemsAsJsonTextAndTheTrialEnd() {
        assertThat(run(
                        StripeAction.SUBSCRIPTION_CREATE,
                        "customer",
                        "cus_9",
                        "items",
                        "[{\"price\":\"price_basic\",\"quantity\":1}]",
                        "trialEnd",
                        "now"))
                .containsEntry("object", "subscription");
    }

    @Test
    void subscriptionUpdateChangesItemsQuantityAndProration() {
        Map<String, Object> result = run(
                StripeAction.SUBSCRIPTION_UPDATE,
                "subscriptionId",
                "sub_77",
                "items",
                List.of(Map.of("id", "si_1", "quantity", 5), Map.of("id", "si_2", "deleted", true)),
                "prorationBehavior",
                "always_invoice",
                "paymentBehavior",
                "error_if_incomplete",
                "cancelAtPeriodEnd",
                false,
                "metadata",
                Map.of("plan", "pro"));

        assertThat(result).containsEntry("id", "sub_77").containsEntry("object", "subscription");
    }

    @Test
    void subscriptionCancelNowIsADeleteStripeAccepts() {
        Map<String, Object> result = run(
                StripeAction.SUBSCRIPTION_CANCEL,
                "subscriptionId",
                "sub_77",
                "invoiceNow",
                true,
                "prorate",
                true,
                "cancellationDetails",
                Map.of("comment", "too expensive", "feedback", "too_expensive"));

        assertThat(result).containsEntry("id", "sub_77").containsEntry("object", "subscription");
        assertThat(result).doesNotContainKey("idempotencyKey");
    }

    @Test
    void subscriptionCancelAtPeriodEndAndRetrieve() {
        assertThat(run(
                        StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END,
                        "subscriptionId",
                        "sub_77",
                        "cancellationDetails",
                        Map.of("feedback", "switched_service")))
                .containsEntry("id", "sub_77")
                .containsEntry("object", "subscription");
        assertThat(run(StripeAction.SUBSCRIPTION_RETRIEVE, "subscriptionId", "sub_77", "expand", "latest_invoice"))
                .containsEntry("id", "sub_77")
                .containsEntry("object", "subscription")
                .doesNotContainKey("idempotencyKey");
    }

    @Test
    void paymentIntentCaptureFullAndPartial() {
        Map<String, Object> full = run(StripeAction.PAYMENT_INTENT_CAPTURE, "paymentIntentId", "pi_88");
        assertThat(full).containsEntry("id", "pi_88").containsEntry("object", "payment_intent");

        Map<String, Object> partial = run(
                StripeAction.PAYMENT_INTENT_CAPTURE,
                "paymentIntentId",
                "pi_88",
                "amountToCapture",
                1500,
                "finalCapture",
                true,
                "statementDescriptor",
                "ORDER 4711",
                "metadata",
                Map.of("shipment", "S-1"));
        assertThat(partial).containsEntry("id", "pi_88").containsEntry("object", "payment_intent");
        assertThat(partial.get("responseJson")).asString().doesNotContain("client_secret");
    }

    @Test
    void paymentIntentCancelWithAReason() {
        assertThat(run(
                        StripeAction.PAYMENT_INTENT_CANCEL,
                        "paymentIntentId",
                        "pi_88",
                        "cancellationReason",
                        "requested_by_customer"))
                .containsEntry("id", "pi_88")
                .containsEntry("object", "payment_intent");
    }

    @Test
    void payoutCreateAndRetrieve() {
        Map<String, Object> created = run(
                StripeAction.PAYOUT_CREATE,
                "amount",
                125000,
                "currency",
                "EUR",
                "description",
                "Weekly payout",
                "method",
                "standard",
                "sourceType",
                "card",
                "statementDescriptor",
                "WEEKLY",
                "metadata",
                Map.of("run", "2026-52"));
        assertThat(created.get("id")).asString().startsWith("po_");
        assertThat(created).containsEntry("object", "payout").containsEntry("idempotentReplayed", false);

        assertThat(run(StripeAction.PAYOUT_RETRIEVE, "payoutId", "po_12"))
                .containsEntry("id", "po_12")
                .containsEntry("object", "payout");
    }

    @Test
    void theParametersMapReachesFieldsWithoutANamedParameter() {
        assertThat(run(
                        StripeAction.SUBSCRIPTION_CREATE,
                        "customer",
                        "cus_9",
                        "items",
                        List.of(Map.of("price", "price_basic")),
                        "parameters",
                        Map.of("billing_cycle_anchor_config", Map.of("day_of_month", 1))))
                .containsEntry("object", "subscription");
    }

    @Test
    void aFieldStripeDoesNotKnowIsRejectedByStripeAsAnInvalidRequest() {
        assertThatThrownBy(() -> run(
                        StripeAction.PAYOUT_CREATE,
                        "amount",
                        100,
                        "currency",
                        "eur",
                        "parameters",
                        Map.of("no_such_field", "x")))
                .isInstanceOfSatisfying(StripeApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(400);
                    assertThat(e.getType()).isEqualTo("invalid_request_error");
                    assertThat(e.errorKind()).isEqualTo("INVALID_REQUEST");
                    assertThat(e.getMessage())
                            .startsWith("Stripe rejected stripe-billing-payout-create on Stripe account 'mock':"
                                    + " HTTP 400, type invalid_request_error");
                });
    }

    @Test
    void anInvalidRequestBecomesABpmnErrorWhenSelectedAndAnExceptionOtherwise() {
        assertThatThrownBy(() -> run(
                        StripeAction.PAYOUT_CREATE,
                        "amount",
                        100,
                        "currency",
                        "eur",
                        "parameters",
                        Map.of("no_such_field", "x"),
                        "bpmnErrorOn",
                        "card_error, invalid_request"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("STRIPE_INVALID_REQUEST");
                    assertThat(e.getMessage()).contains("HTTP 400").contains("type invalid_request_error");
                    assertThat(e.getCause()).isInstanceOf(StripeApiException.class);
                });
        assertThatThrownBy(() -> run(
                        StripeAction.PAYOUT_CREATE,
                        "amount",
                        100,
                        "currency",
                        "eur",
                        "parameters",
                        Map.of("no_such_field", "x"),
                        "bpmnErrorOn",
                        "NOT_FOUND"))
                .isInstanceOf(StripeApiException.class);
    }
}
