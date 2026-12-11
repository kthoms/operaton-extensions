/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.stripe.internal.CallContext;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;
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
 * request fields it knows, so the assertions cover the echoed fields and the shape of the result.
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
    void customerCreateSendsEveryFieldInAFormStripeAccepts() {
        Map<String, Object> result = run(
                StripeAction.CUSTOMER_CREATE,
                "email",
                "jane@example.com",
                "name",
                "Jane Doe",
                "phone",
                "+4930123456",
                "description",
                "VIP customer",
                "paymentMethod",
                "pm_card_visa",
                "address",
                Map.of("city", "Berlin", "country", "DE"),
                "metadata",
                Map.of("order", "4711"));

        assertThat(result.get("id")).asString().startsWith("cus_");
        assertThat(result)
                .containsEntry("object", "customer")
                .containsEntry("email", "jane@example.com")
                .containsEntry("name", "Jane Doe")
                .containsEntry("phone", "+4930123456")
                .containsEntry("description", "VIP customer")
                .containsEntry("httpStatus", 200)
                .containsEntry("requestId", "req_123")
                .containsEntry("idempotencyKey", "operaton-pi-1-job-1-task-1")
                .containsEntry("idempotentReplayed", false)
                .containsEntry("livemode", false);
        assertThat(result.get("responseJson")).asString().contains("\"object\":\"customer\"");
    }

    @Test
    void customerRetrieveIsAGetWithExpandAndNoIdempotencyKey() {
        Map<String, Object> result = run(
                StripeAction.CUSTOMER_RETRIEVE,
                "customerId",
                "cus_abc123",
                "expand",
                List.of("subscriptions", "tax_ids"));

        assertThat(result).containsEntry("id", "cus_abc123").containsEntry("object", "customer");
        assertThat(result).doesNotContainKey("idempotencyKey");
    }

    @Test
    void expandAcceptsACommaSeparatedText() {
        assertThat(run(StripeAction.CUSTOMER_RETRIEVE, "customerId", "cus_1", "expand", "subscriptions, tax_ids"))
                .containsEntry("id", "cus_1");
    }

    @Test
    void paymentIntentCreateSendsEveryField() {
        Map<String, Object> result = run(
                StripeAction.PAYMENT_INTENT_CREATE,
                "amount",
                4242,
                "currency",
                "EUR",
                "customer",
                "cus_9",
                "description",
                "Order 4711",
                "paymentMethod",
                "pm_card_visa",
                "confirm",
                true,
                "captureMethod",
                "manual",
                "receiptEmail",
                "jane@example.com",
                "automaticPaymentMethods",
                true,
                "returnUrl",
                "https://shop.example/return",
                "offSession",
                false,
                "metadata",
                Map.of("order", "4711"));

        assertThat(result)
                .containsEntry("object", "payment_intent")
                .containsEntry("amount", 4242L)
                .containsEntry("currency", "eur")
                .containsEntry("customer", "cus_9")
                .containsEntry("description", "Order 4711")
                .containsEntry("captureMethod", "manual")
                .containsEntry("status", "requires_payment_method");
        assertThat(result.get("id")).asString().startsWith("pi_");
        assertThat(result.get("clientSecret")).asString().contains("_secret_");
    }

    @Test
    void paymentIntentCreateAcceptsTheAmountAsTextAndAsAWholeDouble() {
        assertThat(run(StripeAction.PAYMENT_INTENT_CREATE, "amount", "1999", "currency", "usd"))
                .containsEntry("amount", 1999L);
        assertThat(run(StripeAction.PAYMENT_INTENT_CREATE, "amount", 2000.0, "currency", "usd"))
                .containsEntry("amount", 2000L);
    }

    @Test
    void paymentIntentRetrieve() {
        assertThat(run(StripeAction.PAYMENT_INTENT_RETRIEVE, "paymentIntentId", "pi_77"))
                .containsEntry("id", "pi_77")
                .containsEntry("object", "payment_intent");
    }

    @Test
    void refundCreateByPaymentIntentAndByCharge() {
        Map<String, Object> byIntent = run(
                StripeAction.REFUND_CREATE,
                "paymentIntent",
                "pi_1",
                "amount",
                500,
                "reason",
                "duplicate",
                "metadata",
                Map.of("ticket", "T-1"));
        assertThat(byIntent)
                .containsEntry("object", "refund")
                .containsEntry("amount", 500L)
                .containsEntry("paymentIntent", "pi_1")
                .containsEntry("reason", "duplicate")
                .containsEntry("status", "succeeded");
        assertThat(byIntent.get("id")).asString().startsWith("re_");

        assertThat(run(StripeAction.REFUND_CREATE, "charge", "ch_5")).containsEntry("object", "refund");
    }

    @Test
    void chargeAndInvoiceRetrieve() {
        assertThat(run(StripeAction.CHARGE_RETRIEVE, "chargeId", "ch_1"))
                .containsEntry("id", "ch_1")
                .containsEntry("object", "charge");
        assertThat(run(StripeAction.INVOICE_RETRIEVE, "invoiceId", "in_1", "expand", List.of("customer")))
                .containsEntry("object", "invoice");
    }

    @Test
    void checkoutSessionCreateWithLineItemsAsAListAndAsJsonText() {
        Map<String, Object> item = Map.of(
                "price_data",
                Map.of("currency", "eur", "unit_amount", 1999, "product_data", Map.of("name", "T-shirt")),
                "quantity",
                2);
        Map<String, Object> asList = run(
                StripeAction.CHECKOUT_SESSION_CREATE,
                "mode",
                "payment",
                "successUrl",
                "https://shop.example/ok",
                "cancelUrl",
                "https://shop.example/cancel",
                "customer",
                "cus_1",
                "clientReferenceId",
                "order-4711",
                "lineItems",
                List.of(item),
                "metadata",
                Map.of("order", "4711"));
        assertThat(asList)
                .containsEntry("object", "checkout.session")
                .containsEntry("status", "open")
                .containsEntry("mode", "payment");
        assertThat(asList.get("id")).asString().startsWith("cs_test_");
        assertThat(asList.get("url")).asString().startsWith("https://checkout.stripe.com/");

        assertThat(run(
                        StripeAction.CHECKOUT_SESSION_CREATE,
                        "mode",
                        "payment",
                        "customerEmail",
                        "jane@example.com",
                        "lineItems",
                        "[{\"price\":\"price_1\",\"quantity\":1}]"))
                .containsEntry("object", "checkout.session");
    }

    @Test
    void theParametersMapReachesFieldsWithoutANamedParameter() {
        assertThat(run(
                        StripeAction.CUSTOMER_CREATE,
                        "parameters",
                        Map.of("tax_exempt", "none", "preferred_locales", List.of("de"))))
                .containsEntry("object", "customer");
        assertThat(run(StripeAction.CUSTOMER_CREATE, "parameters", "{\"tax_exempt\":\"reverse\"}"))
                .containsEntry("object", "customer");
    }

    @Test
    void aFieldStripeDoesNotKnowIsRejectedByStripeAsAnInvalidRequest() {
        assertThatThrownBy(() -> run(StripeAction.CUSTOMER_CREATE, "parameters", Map.of("no_such_field", "x")))
                .isInstanceOfSatisfying(StripeApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(400);
                    assertThat(e.getType()).isEqualTo("invalid_request_error");
                    assertThat(e.errorKind()).isEqualTo("INVALID_REQUEST");
                    assertThat(e.getMessage())
                            .startsWith(
                                    "Stripe rejected stripe-customer-create on Stripe account 'mock': HTTP 400, type"
                                            + " invalid_request_error")
                            .doesNotContain("additional properties");
                });
    }

    @Test
    void anInvalidEnumValueBecomesABpmnErrorWhenSelectedAndAnExceptionOtherwise() {
        assertThatThrownBy(() -> run(
                        StripeAction.PAYMENT_INTENT_CREATE,
                        "amount",
                        100,
                        "currency",
                        "eur",
                        "captureMethod",
                        "later",
                        "bpmnErrorOn",
                        "card_error, invalid_request"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("STRIPE_INVALID_REQUEST");
                    assertThat(e.getMessage()).contains("HTTP 400").contains("type invalid_request_error");
                    assertThat(e.getCause()).isInstanceOf(StripeApiException.class);
                });
        assertThatThrownBy(() -> run(
                        StripeAction.PAYMENT_INTENT_CREATE,
                        "amount",
                        100,
                        "currency",
                        "eur",
                        "captureMethod",
                        "later",
                        "bpmnErrorOn",
                        "NOT_FOUND"))
                .isInstanceOf(StripeApiException.class);
    }
}
