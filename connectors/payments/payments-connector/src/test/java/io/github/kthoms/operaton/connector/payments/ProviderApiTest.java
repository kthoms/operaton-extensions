/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.payments.PaymentsTestSupport.WIREMOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import io.github.kthoms.operaton.connector.payments.internal.Money;
import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation of every provider against a WireMock stand-in whose answers have the shape of the provider's
 * documentation (Adyen Checkout API v71, Mollie API v2, PayPal Orders v2): the request that reaches the provider (path,
 * credentials, idempotency key, body) and the neutral result.
 */
class ProviderApiTest {

    private final PaymentsRegistry registry = PaymentsTestSupport.registry();

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
    }

    private Map<String, Object> run(PaymentsAction action, String connection, Object... pairs) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("connection", connection);
        for (int i = 0; i < pairs.length; i += 2) {
            parameters.put((String) pairs[i], pairs[i + 1]);
        }
        return action.execute(registry, parameters, Set.of());
    }

    private static void json(MappingBuilder mapping, int status, String body) {
        WIREMOCK.stubFor(mapping.willReturn(aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body)));
    }

    private static Object[] create(String... extra) {
        Object[] base = {
            "reference", "order-4711", "amount", "10.00", "currency", "EUR", "returnUrl", PaymentsTestSupport.RETURN_URL
        };
        Object[] all = new Object[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return all;
    }

    // ---- Adyen

    @Test
    void adyenCreatesAPaymentLinkWithMinorUnitsAndAnIdempotencyKey() {
        json(post(urlEqualTo("/v71/paymentLinks")), 201, """
                {"id":"PL61C5A4FC22F8B0A4","url":"https://test.adyen.link/PL61C5A4FC22F8B0A4","status":"active",
                 "reference":"order-4711","expiresAt":"2026-12-31T10:00:00Z","amount":{"currency":"EUR","value":1000}}
                """);

        Map<String, Object> result = run(PaymentsAction.CREATE, "adyen", create("description", "Order 4711"));

        assertThat(result)
                .containsEntry("provider", "adyen")
                .containsEntry("paymentId", "PL61C5A4FC22F8B0A4")
                .containsEntry("checkoutUrl", "https://test.adyen.link/PL61C5A4FC22F8B0A4")
                .containsEntry("status", "CREATED")
                .containsEntry("reference", "order-4711")
                .containsEntry("expiresAt", "2026-12-31T10:00:00Z");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v71/paymentLinks"))
                .withHeader("X-API-Key", equalTo(PaymentsTestSupport.ADYEN_KEY))
                .withHeader("Idempotency-Key", matching("[0-9a-f]{64}"))
                .withRequestBody(equalToJson("""
                        {"reference":"order-4711","amount":{"currency":"EUR","value":1000},"merchantAccount":"ShopECOM",
                         "returnUrl":"https://shop.example.com/checkout/done","description":"Order 4711"}
                        """)));
    }

    @Test
    void theDerivedIdempotencyKeyIsTheSameOnARepeatAndDiffersForAnotherReference() {
        json(
                post(urlEqualTo("/v71/paymentLinks")),
                201,
                "{\"id\":\"PL1\",\"url\":\"https://test.adyen.link/PL1\",\"status\":\"active\"}");

        run(PaymentsAction.CREATE, "adyen", create());
        run(PaymentsAction.CREATE, "adyen", create());
        run(
                PaymentsAction.CREATE,
                "adyen",
                "reference",
                "order-4712",
                "amount",
                "10.00",
                "currency",
                "EUR",
                "returnUrl",
                PaymentsTestSupport.RETURN_URL);
        run(PaymentsAction.CREATE, "adyen", create("idempotencyKey", "my-key-1"));

        List<String> keys = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v71/paymentLinks"))).stream()
                .map(r -> r.getHeader("Idempotency-Key"))
                .toList();
        assertThat(keys.get(0)).isEqualTo(keys.get(1)).isNotEqualTo(keys.get(2));
        assertThat(keys.get(3)).isEqualTo("my-key-1:payments-create");
    }

    @Test
    void adyenReadsThePaymentLinkStatus() {
        json(get(urlEqualTo("/v71/paymentLinks/PL1")), 200, """
                {"id":"PL1","status":"paymentPending","reference":"order-4711","amount":{"currency":"EUR","value":1050}}
                """);

        assertThat(run(PaymentsAction.STATUS, "adyen", "paymentId", "PL1"))
                .containsEntry("status", "PENDING")
                .containsEntry("providerStatus", "paymentPending")
                .containsEntry("amount", "10.50")
                .containsEntry("currency", "EUR")
                .containsEntry("reference", "order-4711");
    }

    @Test
    void adyenCaptureCancelAndRefundAddressThePspReference() {
        json(
                post(urlEqualTo("/v71/payments/853584712345678A/captures")),
                201,
                "{\"status\":\"received\",\"pspReference\":\"CAP0000000000001\",\"paymentPspReference\":\"853584712345678A\"}");
        json(
                post(urlEqualTo("/v71/payments/853584712345678A/cancels")),
                201,
                "{\"status\":\"received\",\"pspReference\":\"CAN0000000000001\"}");
        json(
                post(urlEqualTo("/v71/payments/853584712345678A/refunds")),
                201,
                "{\"status\":\"received\",\"pspReference\":\"REF0000000000001\"}");

        assertThat(run(
                        PaymentsAction.CAPTURE,
                        "adyen",
                        "paymentId",
                        "853584712345678A",
                        "amount",
                        "10.00",
                        "currency",
                        "EUR"))
                .containsEntry("status", "PENDING")
                .containsEntry("captureId", "CAP0000000000001");
        assertThat(run(PaymentsAction.CANCEL, "adyen", "paymentId", "853584712345678A"))
                .containsEntry("status", "PENDING");
        assertThat(run(
                        PaymentsAction.REFUND,
                        "adyen",
                        "paymentId",
                        "853584712345678A",
                        "reference",
                        "refund-1",
                        "amount",
                        "2.50",
                        "currency",
                        "EUR"))
                .containsEntry("refundId", "REF0000000000001");

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v71/payments/853584712345678A/captures"))
                .withRequestBody(equalToJson(
                        "{\"merchantAccount\":\"ShopECOM\",\"amount\":{\"currency\":\"EUR\",\"value\":1000}}")));
        WIREMOCK.verify(
                postRequestedFor(urlEqualTo("/v71/payments/853584712345678A/refunds"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"merchantAccount\":\"ShopECOM\",\"amount\":{\"currency\":\"EUR\",\"value\":250},\"reference\":\"refund-1\"}")));
    }

    @Test
    void adyenRefusesAManualCaptureModeAndAnUnknownParameter() {
        assertThatThrownBy(() -> run(PaymentsAction.CREATE, "adyen", create("captureMode", "manual")))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("'captureMode' is not supported for provider adyen");
        assertThatThrownBy(() -> run(PaymentsAction.CREATE, "adyen", create("returnURL", "x")))
                .hasMessageContaining("unknown parameter(s) [returnURL]");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // ---- Mollie

    @Test
    void mollieCreatesAPaymentWithTheReferenceInMetadata() {
        json(post(urlEqualTo("/v2/payments")), 201, """
                {"resource":"payment","id":"tr_7UhSN1zuXS","status":"open","amount":{"value":"10.00","currency":"EUR"},
                 "expiresAt":"2026-12-24T12:00:00+00:00","_links":{"checkout":{"href":"https://www.mollie.com/checkout/select-method/7UhSN1zuXS","type":"text/html"}}}
                """);

        Map<String, Object> result = run(PaymentsAction.CREATE, "mollie", create("captureMode", "manual"));

        assertThat(result)
                .containsEntry("paymentId", "tr_7UhSN1zuXS")
                .containsEntry("checkoutUrl", "https://www.mollie.com/checkout/select-method/7UhSN1zuXS")
                .containsEntry("status", "CREATED");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/payments"))
                .withHeader("Authorization", equalTo("Bearer " + PaymentsTestSupport.MOLLIE_KEY))
                .withHeader("Idempotency-Key", matching("[0-9a-f]{64}"))
                .withRequestBody(equalToJson("""
                        {"amount":{"currency":"EUR","value":"10.00"},"description":"order-4711",
                         "redirectUrl":"https://shop.example.com/checkout/done",
                         "webhookUrl":"https://shop.example.com/operaton-payments/notifications/mollie",
                         "metadata":{"reference":"order-4711"},"captureMode":"manual"}
                        """)));
    }

    @Test
    void mollieReadsCapturesCancelsAndRefunds() {
        json(get(urlEqualTo("/v2/payments/tr_1")), 200, """
                {"id":"tr_1","status":"authorized","amount":{"value":"10.00","currency":"EUR"},"metadata":{"reference":"order-4711"}}
                """);
        json(post(urlEqualTo("/v2/payments/tr_1/captures")), 201, "{\"id\":\"cpt_1\",\"status\":\"succeeded\"}");
        json(delete(urlEqualTo("/v2/payments/tr_2")), 200, "{\"id\":\"tr_2\",\"status\":\"canceled\"}");
        json(post(urlEqualTo("/v2/payments/tr_1/refunds")), 201, "{\"id\":\"re_1\",\"status\":\"queued\"}");

        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_1"))
                .containsEntry("status", "AUTHORIZED")
                .containsEntry("reference", "order-4711")
                .containsEntry("amount", "10.00");
        assertThat(run(PaymentsAction.CAPTURE, "mollie", "paymentId", "tr_1"))
                .containsEntry("captureId", "cpt_1")
                .containsEntry("status", "PAID");
        assertThat(run(PaymentsAction.CANCEL, "mollie", "paymentId", "tr_2")).containsEntry("status", "CANCELED");
        assertThat(run(
                        PaymentsAction.REFUND,
                        "mollie",
                        "paymentId",
                        "tr_1",
                        "reference",
                        "refund-1",
                        "amount",
                        "4.00",
                        "currency",
                        "EUR"))
                .containsEntry("refundId", "re_1")
                .containsEntry("status", "PENDING");

        WIREMOCK.verify(deleteRequestedFor(urlEqualTo("/v2/payments/tr_2"))
                .withHeader("Idempotency-Key", matching("[0-9a-f]{64}")));
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/payments/tr_1/refunds"))
                .withRequestBody(equalToJson(
                        "{\"amount\":{\"currency\":\"EUR\",\"value\":\"4.00\"},\"description\":\"refund-1\"}")));
    }

    // ---- PayPal

    private static void paypalToken() {
        json(
                post(urlEqualTo("/v1/oauth2/token")),
                200,
                "{\"access_token\":\"A21AAL-throwaway-token\",\"token_type\":\"Bearer\",\"expires_in\":32400}");
    }

    @Test
    void paypalCreatesAnOrderWithTheTokenFromTheClientCredentials() {
        paypalToken();
        json(post(urlEqualTo("/v2/checkout/orders")), 201, """
                {"id":"5O190127TN364715T","status":"PAYER_ACTION_REQUIRED","links":[
                  {"href":"https://api.sandbox.paypal.com/v2/checkout/orders/5O190127TN364715T","rel":"self","method":"GET"},
                  {"href":"https://www.sandbox.paypal.com/checkoutnow?token=5O190127TN364715T","rel":"payer-action","method":"GET"}]}
                """);

        Map<String, Object> result = run(PaymentsAction.CREATE, "paypal", create());

        assertThat(result)
                .containsEntry("paymentId", "5O190127TN364715T")
                .containsEntry("checkoutUrl", "https://www.sandbox.paypal.com/checkoutnow?token=5O190127TN364715T")
                .containsEntry("status", "CREATED");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v1/oauth2/token"))
                .withHeader("Authorization", matching("Basic .+"))
                .withRequestBody(equalTo("grant_type=client_credentials")));
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/checkout/orders"))
                .withHeader("Authorization", equalTo("Bearer A21AAL-throwaway-token"))
                .withHeader("PayPal-Request-Id", matching("[0-9a-f]{64}"))
                .withRequestBody(equalToJson("""
                        {"intent":"CAPTURE","purchase_units":[{"reference_id":"order-4711","custom_id":"order-4711",
                          "amount":{"currency_code":"EUR","value":"10.00"}}],
                         "payment_source":{"paypal":{"experience_context":{"return_url":"https://shop.example.com/checkout/done",
                          "cancel_url":"https://shop.example.com/checkout/done","user_action":"PAY_NOW"}}}}
                        """)));
    }

    @Test
    void theTokenIsCachedAndAnExpiredOneIsReplacedAfterA401() {
        paypalToken();
        json(
                get(urlEqualTo("/v2/checkout/orders/O1")),
                200,
                "{\"id\":\"O1\",\"status\":\"CREATED\",\"intent\":\"CAPTURE\",\"purchase_units\":[{\"reference_id\":\"r\",\"amount\":{\"currency_code\":\"EUR\",\"value\":\"1.00\"}}]}");

        run(PaymentsAction.STATUS, "paypal", "paymentId", "O1");
        run(PaymentsAction.STATUS, "paypal", "paymentId", "O1");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v1/oauth2/token")));

        WIREMOCK.stubFor(get(urlEqualTo("/v2/checkout/orders/O1"))
                .inScenario("revoked")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(401).withBody("{\"name\":\"AUTHENTICATION_FAILURE\"}"))
                .willSetStateTo("fresh"));
        WIREMOCK.stubFor(get(urlEqualTo("/v2/checkout/orders/O1"))
                .inScenario("revoked")
                .whenScenarioStateIs("fresh")
                .willReturn(aResponse().withStatus(200).withBody("{\"id\":\"O1\",\"status\":\"CREATED\"}")));
        assertThat(run(PaymentsAction.STATUS, "paypal", "paymentId", "O1")).containsEntry("status", "CREATED");
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/v1/oauth2/token")));
    }

    @Test
    void paypalCapturesAnApprovedOrderOnceAndFindsTheWorkDoneOnARepeat() {
        paypalToken();
        WIREMOCK.stubFor(get(urlEqualTo("/v2/checkout/orders/O2"))
                .inScenario("capture")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":\"O2\",\"status\":\"APPROVED\",\"intent\":\"CAPTURE\"}")));
        WIREMOCK.stubFor(get(urlEqualTo("/v2/checkout/orders/O2"))
                .inScenario("capture")
                .whenScenarioStateIs("captured")
                .willReturn(aResponse().withStatus(200).withBody("""
                        {"id":"O2","status":"COMPLETED","intent":"CAPTURE","purchase_units":[{"payments":{"captures":[{"id":"CAP-9","status":"COMPLETED"}]}}]}
                        """)));
        WIREMOCK.stubFor(post(urlEqualTo("/v2/checkout/orders/O2/capture"))
                .inScenario("capture")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(201).withBody("""
                        {"id":"O2","status":"COMPLETED","purchase_units":[{"payments":{"captures":[{"id":"CAP-9","status":"COMPLETED"}]}}]}
                        """))
                .willSetStateTo("captured"));

        assertThat(run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O2"))
                .containsEntry("captureId", "CAP-9")
                .containsEntry("status", "PAID");
        assertThat(run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O2"))
                .containsEntry("captureId", "CAP-9")
                .containsEntry("status", "PAID");

        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/checkout/orders/O2/capture")));
    }

    @Test
    void paypalAuthorizesThenCapturesTheAuthorizationAndVoidsAnOpenOne() {
        paypalToken();
        json(
                get(urlEqualTo("/v2/checkout/orders/O3")),
                200,
                "{\"id\":\"O3\",\"status\":\"APPROVED\",\"intent\":\"AUTHORIZE\"}");
        json(post(urlEqualTo("/v2/checkout/orders/O3/authorize")), 201, """
                {"id":"O3","status":"COMPLETED","purchase_units":[{"payments":{"authorizations":[{"id":"AUTH-1","status":"CREATED"}]}}]}
                """);
        json(
                post(urlEqualTo("/v2/payments/authorizations/AUTH-1/capture")),
                201,
                "{\"id\":\"CAP-1\",\"status\":\"COMPLETED\"}");
        json(get(urlEqualTo("/v2/checkout/orders/O4")), 200, """
                {"id":"O4","status":"COMPLETED","intent":"AUTHORIZE","purchase_units":[{"payments":{"authorizations":[{"id":"AUTH-2","status":"CREATED"}]}}]}
                """);
        json(post(urlEqualTo("/v2/payments/authorizations/AUTH-2/void")), 204, "");

        assertThat(run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O3", "amount", "5.00", "currency", "EUR"))
                .containsEntry("captureId", "CAP-1")
                .containsEntry("status", "PAID");
        assertThat(run(PaymentsAction.CANCEL, "paypal", "paymentId", "O4")).containsEntry("status", "CANCELED");

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/payments/authorizations/AUTH-1/capture"))
                .withRequestBody(equalToJson(
                        "{\"final_capture\":true,\"amount\":{\"currency_code\":\"EUR\",\"value\":\"5.00\"}}")));
    }

    @Test
    void paypalRefundsTheCaptureOfTheOrderAndCannotCancelAnOrderWithoutAnAuthorization() {
        paypalToken();
        json(get(urlEqualTo("/v2/checkout/orders/O5")), 200, """
                {"id":"O5","status":"COMPLETED","intent":"CAPTURE","purchase_units":[{"payments":{"captures":[{"id":"CAP-5","status":"COMPLETED","custom_id":"order-4711"}]}}]}
                """);
        json(
                post(urlEqualTo("/v2/payments/captures/CAP-5/refund")),
                201,
                "{\"id\":\"REF-5\",\"status\":\"COMPLETED\"}");
        json(
                get(urlEqualTo("/v2/checkout/orders/O6")),
                200,
                "{\"id\":\"O6\",\"status\":\"CREATED\",\"intent\":\"CAPTURE\"}");

        assertThat(run(
                        PaymentsAction.REFUND,
                        "paypal",
                        "paymentId",
                        "O5",
                        "reference",
                        "refund-1",
                        "amount",
                        "3.00",
                        "currency",
                        "EUR"))
                .containsEntry("refundId", "REF-5")
                .containsEntry("status", "REFUNDED");
        WIREMOCK.verify(
                postRequestedFor(urlEqualTo("/v2/payments/captures/CAP-5/refund"))
                        .withHeader("PayPal-Request-Id", matching("[0-9a-f]{64}"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"amount\":{\"currency_code\":\"EUR\",\"value\":\"3.00\"},\"custom_id\":\"order-4711\",\"invoice_id\":\"refund-1\"}")));

        assertThatThrownBy(() -> run(PaymentsAction.CANCEL, "paypal", "paymentId", "O6"))
                .isInstanceOf(PaymentsFailureException.class)
                .hasMessageContaining("can only cancel an authorization");
    }

    // ---- errors, business outcomes

    @Test
    void aProviderRejectionIsAnExceptionWithTheErrorTypeAndNoProviderText() {
        json(
                post(urlEqualTo("/v71/payments/853584712345678A/captures")),
                422,
                "{\"status\":422,\"errorCode\":\"167\",\"message\":\"Original pspReference required for this operation. Customer jane.doe@example.com\",\"errorType\":\"validation\"}");

        assertThatThrownBy(() -> run(
                        PaymentsAction.CAPTURE,
                        "adyen",
                        "paymentId",
                        "853584712345678A",
                        "amount",
                        "1.00",
                        "currency",
                        "EUR"))
                .isInstanceOfSatisfying(PaymentsApiException.class, e -> {
                    assertThat(e.httpStatus()).isEqualTo(422);
                    assertThat(e.errorType()).isEqualTo("167");
                    assertThat(e.getMessage())
                            .contains("HTTP 422", "type 167", "payments-capture on connection 'adyen'")
                            .doesNotContain("jane.doe")
                            .doesNotContain("Original pspReference");
                });
    }

    @Test
    void bpmnErrorOnTurnsARejectionAndAFailedStatusIntoBpmnErrors() {
        json(
                post(urlEqualTo("/v2/payments/tr_9/refunds")),
                404,
                "{\"status\":404,\"title\":\"Not Found\",\"detail\":\"No payment exists with token tr_9\"}");
        json(get(urlEqualTo("/v2/payments/tr_8")), 200, "{\"id\":\"tr_8\",\"status\":\"failed\"}");
        json(get(urlEqualTo("/v2/payments/tr_7")), 200, "{\"id\":\"tr_7\",\"status\":\"expired\"}");

        assertThatThrownBy(() -> run(
                        PaymentsAction.REFUND,
                        "mollie",
                        "paymentId",
                        "tr_9",
                        "reference",
                        "r",
                        "amount",
                        "99.00",
                        "currency",
                        "EUR",
                        "bpmnErrorOn",
                        "PAYMENT_REJECTED"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REJECTED"));
        assertThatThrownBy(() -> run(
                        PaymentsAction.STATUS,
                        "mollie",
                        "paymentId",
                        "tr_8",
                        "bpmnErrorOn",
                        "PAYMENT_FAILED,PAYMENT_EXPIRED"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_FAILED"));
        assertThatThrownBy(() -> run(
                        PaymentsAction.STATUS,
                        "mollie",
                        "paymentId",
                        "tr_7",
                        "bpmnErrorOn",
                        "PAYMENT_FAILED,PAYMENT_EXPIRED"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_EXPIRED"));
        // not selected: the same outcomes are plain results or plain exceptions
        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_8")).containsEntry("status", "FAILED");
        assertThatThrownBy(() -> run(
                        PaymentsAction.REFUND,
                        "mollie",
                        "paymentId",
                        "tr_9",
                        "reference",
                        "r",
                        "amount",
                        "99.00",
                        "currency",
                        "EUR"))
                .isInstanceOf(PaymentsApiException.class);
        assertThatThrownBy(
                        () -> run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_8", "bpmnErrorOn", "PAYMENT_LOST"))
                .hasMessageContaining("unknown value");
    }

    @Test
    void aCanceledPaymentSelectedByBpmnErrorOnIsABpmnErrorWithTheCodePaymentCanceled() {
        json(get(urlEqualTo("/v2/payments/tr_6")), 200, "{\"id\":\"tr_6\",\"status\":\"canceled\"}");

        assertThatThrownBy(() ->
                        run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_6", "bpmnErrorOn", "PAYMENT_CANCELED"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_CANCELED"));
        // PAYMENT_FAILED alone does not select a canceled payment
        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_6", "bpmnErrorOn", "PAYMENT_FAILED"))
                .containsEntry("status", "CANCELED");
    }

    @Test
    void aPayPalTokenCallWhoseBodyStallsEndsWithinTheOperationDeadline() {
        PaymentsConfig paypal = PaymentsTestSupport.paypal();
        paypal.setRequestTimeout(Duration.ofMillis(400));
        paypal.setMaxCallDuration(Duration.ofMillis(400));
        paypal.setMaxOperationDuration(Duration.ofMillis(800));
        paypal.setMaxRetries(0);
        PaymentsRegistry slow = new PaymentsRegistry(Map.of("paypal", paypal), null);
        // the headers arrive at once, the body of the token answer is spread over 20 s
        WIREMOCK.stubFor(post(urlEqualTo("/v1/oauth2/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"access_token\":\"" + "t".repeat(200) + "\",\"expires_in\":32400}")
                        .withChunkedDribbleDelay(10, 20_000)));
        long start = System.nanoTime();

        assertThatThrownBy(() -> PaymentsAction.STATUS.execute(
                        slow, Map.of("connection", "paypal", "paymentId", "O1"), Set.of()))
                .isInstanceOf(PaymentsException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .isLessThan(Duration.ofMillis(800).plusSeconds(1));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/v2/checkout/orders/O1")));
    }

    @Test
    void anAuthenticationFailureIsNeverABpmnError() {
        json(get(urlEqualTo("/v2/payments/tr_1")), 401, "{\"status\":401,\"title\":\"Unauthorized Request\"}");

        assertThatThrownBy(() ->
                        run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_1", "bpmnErrorOn", "PAYMENT_REJECTED"))
                .isInstanceOf(PaymentsApiException.class);
    }

    // ---- amounts and parameters (boundaries)

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1.00", "10.001", "abc", "1e2x"})
    void anInvalidAmountFailsBeforeAnyCall(String amount) {
        assertThatThrownBy(() -> run(
                        PaymentsAction.CREATE,
                        "mollie",
                        "reference",
                        "o",
                        "amount",
                        amount,
                        "currency",
                        "EUR",
                        "returnUrl",
                        PaymentsTestSupport.RETURN_URL))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("'amount'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void theCurrencyDecidesTheDecimalsAndTheMinorUnits() {
        json(
                post(urlEqualTo("/v71/paymentLinks")),
                201,
                "{\"id\":\"PL1\",\"url\":\"https://x.example/1\",\"status\":\"active\"}");

        run(
                PaymentsAction.CREATE,
                "adyen",
                "reference",
                "o1",
                "amount",
                "1500",
                "currency",
                "JPY",
                "returnUrl",
                PaymentsTestSupport.RETURN_URL);
        run(
                PaymentsAction.CREATE,
                "adyen",
                "reference",
                "o2",
                "amount",
                "1.234",
                "currency",
                "BHD",
                "returnUrl",
                PaymentsTestSupport.RETURN_URL);

        List<String> bodies = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v71/paymentLinks"))).stream()
                .map(r -> r.getBodyAsString())
                .toList();
        assertThat(bodies.get(0)).contains("\"value\":1500");
        assertThat(bodies.get(1)).contains("\"value\":1234");
        assertThatThrownBy(() -> run(
                        PaymentsAction.CREATE,
                        "adyen",
                        "reference",
                        "o3",
                        "amount",
                        "1.5",
                        "currency",
                        "JPY",
                        "returnUrl",
                        PaymentsTestSupport.RETURN_URL))
                .hasMessageContaining("amounts are never rounded");
        assertThatThrownBy(() -> run(
                        PaymentsAction.CREATE,
                        "adyen",
                        "reference",
                        "o3",
                        "amount",
                        "1.00",
                        "currency",
                        "eur",
                        "returnUrl",
                        PaymentsTestSupport.RETURN_URL))
                .hasMessageContaining("ISO 4217");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://shop.example.com/checkout/done",
                "https://evil.example.com/checkout/done",
                "https://shop.example.com/checkout-other",
                "https://user:pw@shop.example.com/checkout/done",
                "https://shop.example.com/checkout/../admin",
                "not a url"
            })
    void aReturnUrlOutsideTheAllowListFailsBeforeAnyCallAndIsNotQuoted(String url) {
        assertThatThrownBy(() -> run(
                        PaymentsAction.CREATE,
                        "mollie",
                        "reference",
                        "o",
                        "amount",
                        "1.00",
                        "currency",
                        "EUR",
                        "returnUrl",
                        url))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("'returnUrl'")
                .satisfies(
                        e -> assertThat(e.getMessage()).doesNotContain("evil").doesNotContain("pw@"));
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aRefundNeedsItsOwnReferenceAndAPaymentIdIsAPathSafeIdentifier() {
        assertThatThrownBy(() ->
                        run(PaymentsAction.REFUND, "mollie", "paymentId", "tr_1", "amount", "1.00", "currency", "EUR"))
                .hasMessageContaining("parameter 'reference' is required");
        assertThatThrownBy(() -> run(PaymentsAction.STATUS, "mollie", "paymentId", ".."))
                .hasMessageContaining("dots only");
        assertThatThrownBy(() -> run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_1/../x"))
                .hasMessageContaining("letters, digits");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // ---- ERR-9: a confirmed effect is never failed afterwards

    @Test
    void aConfirmedCreationWhoseAnswerCannotBeReadCompletesWithTheResultsUnset() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/payments"))
                .willReturn(aResponse().withStatus(201).withBody("<html>created</html>")));

        Map<String, Object> result = run(PaymentsAction.CREATE, "mollie", create());

        assertThat(result).containsEntry("provider", "mollie").containsEntry("reference", "order-4711");
        assertThat(result).doesNotContainKeys("paymentId", "checkoutUrl", "status");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/payments")));
    }

    @Test
    void aConfirmedCreationWithAnIncompleteAnswerKeepsWhatItCanRead() {
        json(
                post(urlEqualTo("/v71/paymentLinks")),
                201,
                "{\"id\":\"PL1\",\"url\":{\"nested\":true},\"status\":\"active\"}");

        Map<String, Object> result = run(PaymentsAction.CREATE, "adyen", create());

        assertThat(result)
                .containsEntry("paymentId", "PL1")
                .containsEntry("status", "CREATED")
                .doesNotContainKey("checkoutUrl");
    }

    @Test
    void aConfirmedRefundWhoseAnswerIsTooLargeCompletesAndIsNotRepeated() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/payments/tr_1/refunds"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":\"re_1\",\"x\":\"" + "y".repeat(1024 * 1024) + "\"}")));

        Map<String, Object> result = run(
                PaymentsAction.REFUND,
                "mollie",
                "paymentId",
                "tr_1",
                "reference",
                "r",
                "amount",
                "1.00",
                "currency",
                "EUR");

        assertThat(result).containsEntry("paymentId", "tr_1").doesNotContainKeys("refundId", "status");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/payments/tr_1/refunds")));
    }

    @Test
    void anUnreadableAnswerToARead_failsLoudly() {
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_1"))
                .willReturn(aResponse().withStatus(200).withBody("<html/>")));

        assertThatThrownBy(() -> run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_1"))
                .hasMessageContaining("no JSON object");
    }

    @Test
    void anUnknownProviderStatusFailsLoudly() {
        json(get(urlEqualTo("/v2/payments/tr_1")), 200, "{\"id\":\"tr_1\",\"status\":\"teleported\"}");

        assertThatThrownBy(() -> run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_1"))
                .hasMessageContaining("does not know ('teleported')");
    }

    @Test
    void aResultVerifyIsUsedOnlyForReads() {
        // the status read sends no idempotency key and no body
        json(get(urlEqualTo("/v2/payments/tr_1")), 200, "{\"id\":\"tr_1\",\"status\":\"open\"}");
        run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_1");
        RequestPatternBuilder read = getRequestedFor(urlEqualTo("/v2/payments/tr_1"));
        assertThat(WIREMOCK.findAll(read).get(0).getHeader("Idempotency-Key")).isNull();
    }

    // ---- amounts: exponent bound, Adyen's table of currency exponents

    @ParameterizedTest
    @ValueSource(strings = {"1e600000000", "1E+999999999", "1e-999999999", "1e31", "1E+31"})
    void anAmountWithAnAbsurdExponentIsRefusedFastWithoutQuotingIt(String amount) {
        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThatThrownBy(() -> run(
                                PaymentsAction.CREATE,
                                "mollie",
                                "reference",
                                "o",
                                "amount",
                                amount,
                                "currency",
                                "EUR",
                                "returnUrl",
                                PaymentsTestSupport.RETURN_URL))
                        .isInstanceOf(PaymentsException.class)
                        .hasMessageContaining("parameter 'amount' has an absurd exponent")
                        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("999999999", "600000000")));
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void anAdyenAmountBeyondWhatMinorUnitsHoldIsAPaymentsExceptionNotAnArithmeticException() {
        // 92233720368547758.07 EUR is 9223372036854775807 cent, Long.MAX_VALUE; one cent more does not fit
        json(
                post(urlEqualTo("/v71/paymentLinks")),
                201,
                "{\"id\":\"PL1\",\"url\":\"https://x.example/1\",\"status\":\"active\"}");
        run(
                PaymentsAction.CREATE,
                "adyen",
                "reference",
                "o1",
                "amount",
                "92233720368547758.07",
                "currency",
                "EUR",
                "returnUrl",
                PaymentsTestSupport.RETURN_URL);
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/v71/paymentLinks"))
                        .withRequestBody(matching(".*\"value\":9223372036854775807.*")));

        assertThatThrownBy(() -> run(
                        PaymentsAction.CREATE,
                        "adyen",
                        "reference",
                        "o2",
                        "amount",
                        "92233720368547758.08",
                        "currency",
                        "EUR",
                        "returnUrl",
                        PaymentsTestSupport.RETURN_URL))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("parameter 'amount' is too large for the provider's minor units")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("92233720368547758"));
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v71/paymentLinks")));
    }

    @ParameterizedTest
    @CsvSource({
        // currency, amount as the process writes it (ISO 4217 decimals), value in Adyen's minor units
        "EUR, 10.00, 1000",
        "JPY, 1500, 1500",
        "BHD, 1.234, 1234",
        "CLP, 1500, 150000", // ISO 4217: 0 decimals, Adyen: 2
        "ISK, 1000, 100000", // ISO 4217: 0 decimals, Adyen: 2
        "CVE, 10.00, 10", // ISO 4217: 2 decimals, Adyen: 0
        "IDR, 10000.00, 10000" // ISO 4217: 2 decimals, Adyen: 0
    })
    void adyenGetsTheMinorUnitsOfItsOwnTableOfCurrencyExponents(String currency, String amount, long minor) {
        json(
                post(urlEqualTo("/v71/paymentLinks")),
                201,
                "{\"id\":\"PL1\",\"url\":\"https://x.example/1\",\"status\":\"active\"}");

        run(
                PaymentsAction.CREATE,
                "adyen",
                "reference",
                "o1",
                "amount",
                amount,
                "currency",
                currency,
                "returnUrl",
                PaymentsTestSupport.RETURN_URL);

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v71/paymentLinks"))
                .withRequestBody(equalToJson(
                        "{\"amount\":{\"currency\":\"" + currency + "\",\"value\":" + minor + "}}", true, true)));
    }

    @ParameterizedTest
    @CsvSource({"CVE, 10.50, 0", "IDR, 1.5, 0"})
    void anAmountFinerThanAdyensExponentIsRefusedNotRounded(String currency, String amount, int digits) {
        assertThatThrownBy(() -> run(
                        PaymentsAction.CREATE,
                        "adyen",
                        "reference",
                        "o1",
                        "amount",
                        amount,
                        "currency",
                        currency,
                        "returnUrl",
                        PaymentsTestSupport.RETURN_URL))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining(
                        "more than the " + digits + " decimal(s) that the provider counts for " + currency);
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"CLP, 150000, 1500", "ISK, 100000, 1000", "CVE, 10, 10.00", "IDR, 10000, 10000.00", "EUR, 1050, 10.50"})
    void anAdyenAmountInTheAnswerIsReadWithAdyensExponentAndReportedWithTheDecimalsOfIso4217(
            String currency, String value, String expected) {
        json(
                get(urlEqualTo("/v71/paymentLinks/PL1")),
                200,
                "{\"id\":\"PL1\",\"status\":\"active\",\"amount\":{\"currency\":\"" + currency + "\",\"value\":" + value
                        + "}}");

        assertThat(run(PaymentsAction.STATUS, "adyen", "paymentId", "PL1"))
                .containsEntry("currency", currency)
                .containsEntry("amount", expected);
    }

    @Test
    void anAbsurdAmountInAnAdyenAnswerIsRefusedFast() {
        json(
                get(urlEqualTo("/v71/paymentLinks/PL1")),
                200,
                "{\"id\":\"PL1\",\"status\":\"active\",\"amount\":{\"currency\":\"EUR\",\"value\":\"1e999999999\"}}");

        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThatThrownBy(() -> run(PaymentsAction.STATUS, "adyen", "paymentId", "PL1"))
                        .hasMessageContaining("an amount with an absurd exponent"));
    }

    // ---- idempotency keys: one per provider call, derived from an explicit key

    @Test
    void anExplicitKeyIsDerivedPerOperationSoThatNoProviderSeesItOnTwoEndpoints() {
        json(post(urlEqualTo("/v2/payments/tr_1/captures")), 201, "{\"id\":\"cpt_1\",\"status\":\"succeeded\"}");
        json(post(urlEqualTo("/v2/payments/tr_1/refunds")), 201, "{\"id\":\"re_1\",\"status\":\"queued\"}");
        json(delete(urlEqualTo("/v2/payments/tr_1")), 200, "{\"id\":\"tr_1\",\"status\":\"canceled\"}");

        run(PaymentsAction.CAPTURE, "mollie", "paymentId", "tr_1", "idempotencyKey", "order-1");
        run(PaymentsAction.CANCEL, "mollie", "paymentId", "tr_1", "idempotencyKey", "order-1");
        run(
                PaymentsAction.REFUND,
                "mollie",
                "paymentId",
                "tr_1",
                "reference",
                "r1",
                "amount",
                "1.00",
                "currency",
                "EUR",
                "idempotencyKey",
                "order-1");

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/payments/tr_1/captures"))
                .withHeader("Idempotency-Key", equalTo("order-1:payments-capture")));
        WIREMOCK.verify(deleteRequestedFor(urlEqualTo("/v2/payments/tr_1"))
                .withHeader("Idempotency-Key", equalTo("order-1:payments-cancel")));
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/payments/tr_1/refunds"))
                .withHeader("Idempotency-Key", equalTo("order-1:payments-refund")));
    }

    @Test
    void anExplicitKeyThatIsTooLongOnceDerivedIsHashedToAdyensLimitAndStaysDistinctPerOperation() {
        String explicit = "k".repeat(64);
        json(
                post(urlEqualTo("/v71/payments/853584712345678A/captures")),
                201,
                "{\"status\":\"received\",\"pspReference\":\"CAP1\"}");
        json(
                post(urlEqualTo("/v71/payments/853584712345678A/cancels")),
                201,
                "{\"status\":\"received\",\"pspReference\":\"CAN1\"}");

        run(
                PaymentsAction.CAPTURE,
                "adyen",
                "paymentId",
                "853584712345678A",
                "amount",
                "1.00",
                "currency",
                "EUR",
                "idempotencyKey",
                explicit);
        run(PaymentsAction.CANCEL, "adyen", "paymentId", "853584712345678A", "idempotencyKey", explicit);

        String capture = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v71/payments/853584712345678A/captures")))
                .get(0)
                .getHeader("Idempotency-Key");
        String cancel = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v71/payments/853584712345678A/cancels")))
                .get(0)
                .getHeader("Idempotency-Key");
        assertThat(capture).matches("[0-9a-f]{64}").isNotEqualTo(cancel);
        assertThat(cancel).matches("[0-9a-f]{64}");
    }

    @Test
    void aPayPalCaptureOfAnAuthorizeOrderSendsADifferentRequestIdToEachOfItsTwoEndpoints() {
        paypalToken();
        json(
                get(urlEqualTo("/v2/checkout/orders/O3")),
                200,
                "{\"id\":\"O3\",\"status\":\"APPROVED\",\"intent\":\"AUTHORIZE\"}");
        json(post(urlEqualTo("/v2/checkout/orders/O3/authorize")), 201, """
                {"id":"O3","status":"COMPLETED","purchase_units":[{"payments":{"authorizations":[{"id":"AUTH-1","status":"CREATED"}]}}]}
                """);
        json(
                post(urlEqualTo("/v2/payments/authorizations/AUTH-1/capture")),
                201,
                "{\"id\":\"CAP-1\",\"status\":\"COMPLETED\"}");

        run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O3", "idempotencyKey", "order-1");

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/checkout/orders/O3/authorize"))
                .withHeader("PayPal-Request-Id", equalTo("order-1:payments-capture:authorize")));
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/payments/authorizations/AUTH-1/capture"))
                .withHeader("PayPal-Request-Id", equalTo("order-1:payments-capture:capture")));
    }

    @Test
    void theDerivedKeysOfTheTwoPayPalStepsDiffer() {
        paypalToken();
        json(
                get(urlEqualTo("/v2/checkout/orders/O3")),
                200,
                "{\"id\":\"O3\",\"status\":\"APPROVED\",\"intent\":\"AUTHORIZE\"}");
        json(post(urlEqualTo("/v2/checkout/orders/O3/authorize")), 201, """
                {"id":"O3","status":"COMPLETED","purchase_units":[{"payments":{"authorizations":[{"id":"AUTH-1","status":"CREATED"}]}}]}
                """);
        json(
                post(urlEqualTo("/v2/payments/authorizations/AUTH-1/capture")),
                201,
                "{\"id\":\"CAP-1\",\"status\":\"COMPLETED\"}");

        run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O3");

        String authorize = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v2/checkout/orders/O3/authorize")))
                .get(0)
                .getHeader("PayPal-Request-Id");
        String capture = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v2/payments/authorizations/AUTH-1/capture")))
                .get(0)
                .getHeader("PayPal-Request-Id");
        assertThat(authorize).matches("[0-9a-f]{64}").isNotEqualTo(capture);
    }

    // ---- PayPal: an answer that cannot be read after a confirmed write

    @Test
    void aPayPalCaptureWhoseConfirmationHasNoCaptureCompletesWithTheResultsUnset() {
        paypalToken();
        json(
                get(urlEqualTo("/v2/checkout/orders/O8")),
                200,
                "{\"id\":\"O8\",\"status\":\"APPROVED\",\"intent\":\"CAPTURE\"}");
        json(post(urlEqualTo("/v2/checkout/orders/O8/capture")), 201, "{\"id\":\"O8\",\"status\":\"COMPLETED\"}");

        Map<String, Object> result = run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O8");

        assertThat(result).containsEntry("provider", "paypal").containsEntry("paymentId", "O8");
        assertThat(result).doesNotContainKeys("captureId", "status");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/checkout/orders/O8/capture")));
    }

    @Test
    void aPayPalCaptureWhoseConfirmationIsNoJsonObjectCompletesWithTheResultsUnset() {
        paypalToken();
        json(
                get(urlEqualTo("/v2/checkout/orders/O9")),
                200,
                "{\"id\":\"O9\",\"status\":\"APPROVED\",\"intent\":\"CAPTURE\"}");
        WIREMOCK.stubFor(post(urlEqualTo("/v2/checkout/orders/O9/capture"))
                .willReturn(aResponse().withStatus(201).withBody("<html>ok</html>")));

        Map<String, Object> result = run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O9");

        assertThat(result).doesNotContainKeys("captureId", "status");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/checkout/orders/O9/capture")));
    }

    @Test
    void anAuthorizeAnswerWithoutTheAuthorizationIsCompletedFromTheOrderAndTheCaptureGoesOn() {
        paypalToken();
        WIREMOCK.stubFor(get(urlEqualTo("/v2/checkout/orders/O7"))
                .inScenario("authorize")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":\"O7\",\"status\":\"APPROVED\",\"intent\":\"AUTHORIZE\"}")));
        WIREMOCK.stubFor(get(urlEqualTo("/v2/checkout/orders/O7"))
                .inScenario("authorize")
                .whenScenarioStateIs("authorized")
                .willReturn(aResponse().withStatus(200).withBody("""
                        {"id":"O7","status":"COMPLETED","intent":"AUTHORIZE","purchase_units":[{"payments":{"authorizations":[{"id":"AUTH-7","status":"CREATED"}]}}]}
                        """)));
        WIREMOCK.stubFor(post(urlEqualTo("/v2/checkout/orders/O7/authorize"))
                .inScenario("authorize")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"O7\",\"status\":\"COMPLETED\"}"))
                .willSetStateTo("authorized"));
        json(
                post(urlEqualTo("/v2/payments/authorizations/AUTH-7/capture")),
                201,
                "{\"id\":\"CAP-7\",\"status\":\"COMPLETED\"}");

        Map<String, Object> result = run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O7");

        assertThat(result).containsEntry("captureId", "CAP-7").containsEntry("status", "PAID");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/checkout/orders/O7/authorize")));
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/payments/authorizations/AUTH-7/capture")));
    }

    @Test
    void anAuthorizeAnswerWithoutTheAuthorizationThatTheOrderDoesNotShowEitherFailsLoudlyBeforeAnyCapture() {
        paypalToken();
        json(
                get(urlEqualTo("/v2/checkout/orders/O6")),
                200,
                "{\"id\":\"O6\",\"status\":\"APPROVED\",\"intent\":\"AUTHORIZE\"}");
        json(post(urlEqualTo("/v2/checkout/orders/O6/authorize")), 201, "{\"id\":\"O6\",\"status\":\"COMPLETED\"}");

        assertThatThrownBy(() -> run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O6"))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("neither its answer nor the order names the authorization");

        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/v2/payments/authorizations/AUTH-6/capture")));
        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v2/checkout/orders/O6/authorize"))))
                .hasSize(1);
    }

    // ---- PayPal token

    @Test
    void aTokenWithAnExpiresInThatIsNoNumberFailsWithoutQuotingTheProvider() {
        json(
                post(urlEqualTo("/v1/oauth2/token")),
                200,
                "{\"access_token\":\"tok\",\"expires_in\":\"PROVIDER-SECRET-TEXT\"}");

        assertThatThrownBy(() -> run(PaymentsAction.STATUS, "paypal", "paymentId", "O1"))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("expires_in that is no number")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("PROVIDER-SECRET-TEXT"));
    }

    @Test
    void thePayPalTokenExpiresByTheInjectedClock() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-24T10:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        PaymentsRegistry clocked = new PaymentsRegistry(PaymentsTestSupport.connections(), null, 2000, d -> {}, clock);
        json(post(urlEqualTo("/v1/oauth2/token")), 200, "{\"access_token\":\"tok\",\"expires_in\":3600}");
        json(get(urlEqualTo("/v2/checkout/orders/O1")), 200, "{\"id\":\"O1\",\"status\":\"CREATED\"}");
        Map<String, Object> parameters = Map.of("connection", "paypal", "paymentId", "O1");

        PaymentsAction.STATUS.execute(clocked, parameters, Set.of());
        now.set(now.get().plus(Duration.ofMinutes(30)));
        PaymentsAction.STATUS.execute(clocked, parameters, Set.of());
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v1/oauth2/token")));

        now.set(now.get().plus(Duration.ofHours(2)));
        PaymentsAction.STATUS.execute(clocked, parameters, Set.of());
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/v1/oauth2/token")));
    }

    @Test
    void anExpiredAuthorizationIsReportedAsExpired() {
        paypalToken();
        json(get(urlEqualTo("/v2/checkout/orders/OE")), 200, """
                {"id":"OE","status":"COMPLETED","purchase_units":[{"payments":{"authorizations":[{"id":"A","status":"EXPIRED"}]}}]}
                """);

        assertThat(run(PaymentsAction.STATUS, "paypal", "paymentId", "OE")).containsEntry("status", "EXPIRED");
    }

    @Test
    void aMollieCancellationReportsTheStatusOfTheAnswerAndLeavesItUnsetWhenTheAnswerCannotBeRead() {
        json(delete(urlEqualTo("/v2/payments/tr_ok")), 200, "{\"id\":\"tr_ok\",\"status\":\"canceled\"}");
        WIREMOCK.stubFor(delete(urlEqualTo("/v2/payments/tr_bad"))
                .willReturn(aResponse().withStatus(200).withBody("<html>deleted</html>")));
        json(delete(urlEqualTo("/v2/payments/tr_gap")), 200, "{\"id\":\"tr_gap\"}");

        assertThat(run(PaymentsAction.CANCEL, "mollie", "paymentId", "tr_ok")).containsEntry("status", "CANCELED");
        Map<String, Object> unreadable = run(PaymentsAction.CANCEL, "mollie", "paymentId", "tr_bad");
        Map<String, Object> gap = run(PaymentsAction.CANCEL, "mollie", "paymentId", "tr_gap");

        assertThat(unreadable).containsEntry("paymentId", "tr_bad").doesNotContainKey("status");
        assertThat(gap).containsEntry("paymentId", "tr_gap").doesNotContainKey("status");
        WIREMOCK.verify(1, deleteRequestedFor(urlEqualTo("/v2/payments/tr_bad")));
    }

    // ---- round 2

    @ParameterizedTest
    @CsvSource({
        "active,CREATED",
        "paymentPending,PENDING",
        "completed,AUTHORIZED",
        "paid,PAID",
        "expired,EXPIRED",
    })
    void everyAdyenPaymentLinkStatusHasItsNeutralStatus(String provider, String neutral) {
        json(get(urlEqualTo("/v71/paymentLinks/PL1")), 200, "{\"id\":\"PL1\",\"status\":\"" + provider + "\"}");

        assertThat(run(PaymentsAction.STATUS, "adyen", "paymentId", "PL1"))
                .containsEntry("status", neutral)
                .containsEntry("providerStatus", provider);
    }

    @Test
    void anUnknownAdyenPaymentLinkStatusFailsQuotingOnlyAShortIdentifier() {
        json(get(urlEqualTo("/v71/paymentLinks/PL1")), 200, "{\"id\":\"PL1\",\"status\":\"brandNew\"}");

        assertThatThrownBy(() -> run(PaymentsAction.STATUS, "adyen", "paymentId", "PL1"))
                .hasMessageContaining("payments-status on connection 'adyen'")
                .hasMessageContaining("('brandNew')");
    }

    private static void paypalAuthorizedOrder(String id, String authorizationStatus, String captures) {
        json(
                get(urlEqualTo("/v2/checkout/orders/" + id)),
                200,
                "{\"id\":\"" + id
                        + "\",\"status\":\"COMPLETED\",\"intent\":\"AUTHORIZE\",\"purchase_units\":[{\"payments\":{"
                        + "\"authorizations\":[{\"id\":\"AUTH-" + id + "\",\"status\":\"" + authorizationStatus + "\"}]"
                        + captures + "}}]}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CAPTURED", "PARTIALLY_CAPTURED"})
    void aCapturedAuthorizationReportsItsCaptureAndCapturesNothingAgain(String authorizationStatus) {
        paypalToken();
        paypalAuthorizedOrder("O7", authorizationStatus, ",\"captures\":[{\"id\":\"CAP-7\",\"status\":\"COMPLETED\"}]");

        assertThat(run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O7"))
                .containsEntry("captureId", "CAP-7")
                .containsEntry("status", "PAID");

        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/v2/payments/authorizations/AUTH-O7/capture")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"VOIDED", "EXPIRED", "DENIED"})
    void anAuthorizationThatCannotBeCapturedFailsAsARejectionThatBpmnErrorOnCatches(String authorizationStatus) {
        paypalToken();
        paypalAuthorizedOrder("O8", authorizationStatus, "");

        assertThatThrownBy(() -> run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O8"))
                .isInstanceOf(PaymentsFailureException.class)
                .hasMessageContaining(authorizationStatus);
        assertThatThrownBy(() ->
                        run(PaymentsAction.CAPTURE, "paypal", "paymentId", "O8", "bpmnErrorOn", "PAYMENT_REJECTED"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REJECTED"));

        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/v2/payments/authorizations/AUTH-O8/capture")));
    }

    @ParameterizedTest
    @CsvSource({"HUF,1500", "JPY,1500", "TWD,1500"})
    void payPalTakesHufTwdAndJpyWithoutDecimalsAndRefusesFinerAmounts(String currency, String amount) {
        paypalToken();
        json(post(urlEqualTo("/v2/checkout/orders")), 201, "{\"id\":\"O9\",\"status\":\"CREATED\",\"links\":[]}");

        run(
                PaymentsAction.CREATE,
                "paypal",
                "reference",
                "order-4711",
                "amount",
                amount,
                "currency",
                currency,
                "returnUrl",
                PaymentsTestSupport.RETURN_URL);
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/checkout/orders"))
                .withRequestBody(matching(".*\"currency_code\":\"" + currency + "\",\"value\":\"1500\".*")));

        for (String finer : new String[] {"1500.5", "1500.50", "1500.01"}) {
            assertThatThrownBy(() -> run(
                            PaymentsAction.CREATE,
                            "paypal",
                            "reference",
                            "order-4712",
                            "amount",
                            finer,
                            "currency",
                            currency,
                            "returnUrl",
                            PaymentsTestSupport.RETURN_URL))
                    .isInstanceOf(PaymentsException.class)
                    .hasMessageContaining("more than the 0 decimal(s)");
        }
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/checkout/orders")));
    }

    @Test
    void payPalStillTakesTheDecimalsOfIso4217ForOtherCurrencies() {
        assertThat(Money.paypalFractionDigits("t", "EUR")).isEqualTo(2);
        assertThat(Money.paypalFractionDigits("t", "BHD")).isEqualTo(3);
        assertThat(Money.paypalFractionDigits("t", "HUF")).isZero();
    }

    @Test
    void aPayPalCancelUrlInsideTheAllowListGoesToTheExperienceContextAndOneOutsideIsRefusedBeforeAnyCall() {
        paypalToken();
        json(post(urlEqualTo("/v2/checkout/orders")), 201, "{\"id\":\"O9\",\"status\":\"CREATED\",\"links\":[]}");

        run(PaymentsAction.CREATE, "paypal", create("cancelUrl", "https://shop.example.com/checkout/cancel"));
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/checkout/orders"))
                .withRequestBody(matching(".*\"return_url\":\"https://shop.example.com/checkout/done\","
                        + "\"cancel_url\":\"https://shop.example.com/checkout/cancel\".*")));

        WIREMOCK.resetRequests();
        assertThatThrownBy(
                        () -> run(PaymentsAction.CREATE, "paypal", create("cancelUrl", "https://evil.example.com/x")))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("'cancelUrl'")
                .hasMessageContaining("allowed-return-urls");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"adyen", "mollie"})
    void adyenAndMollieRefuseACancelUrlBeforeAnyCall(String connection) {
        assertThatThrownBy(() -> run(
                        PaymentsAction.CREATE,
                        connection,
                        create("cancelUrl", "https://shop.example.com/checkout/cancel")))
                .hasMessageContaining("'cancelUrl' is not supported for provider " + connection);
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void onlyA402A404AMollie422AndAPayPalDeclineOn422AreRejections() {
        json(post(urlEqualTo("/v2/payments/tr_9/refunds")), 409, "{\"status\":409,\"title\":\"Conflict\"}");
        Object[] refund = {
            "paymentId",
            "tr_9",
            "reference",
            "r",
            "amount",
            "1.00",
            "currency",
            "EUR",
            "bpmnErrorOn",
            "PAYMENT_REJECTED"
        };
        assertThatThrownBy(() -> run(PaymentsAction.REFUND, "mollie", refund)).isInstanceOf(PaymentsApiException.class);

        json(post(urlEqualTo("/v2/payments/tr_9/refunds")), 400, "{\"status\":400,\"title\":\"Bad Request\"}");
        assertThatThrownBy(() -> run(PaymentsAction.REFUND, "mollie", refund)).isInstanceOf(PaymentsApiException.class);

        json(post(urlEqualTo("/v2/payments/tr_9/refunds")), 404, "{\"status\":404,\"title\":\"Not Found\"}");
        assertThatThrownBy(() -> run(PaymentsAction.REFUND, "mollie", refund))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REJECTED"));

        paypalToken();
        json(
                post(urlEqualTo("/v2/checkout/orders")),
                422,
                "{\"name\":\"UNPROCESSABLE_ENTITY\",\"details\":[{\"issue\":\"INSTRUMENT_DECLINED\"}]}");
        assertThatThrownBy(() -> run(PaymentsAction.CREATE, "paypal", create("bpmnErrorOn", "PAYMENT_REJECTED")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REJECTED"));
    }

    @Test
    void aFullyRefundedMolliePaymentIsRefundedAndAPartlyRefundedOneIsPaid() {
        json(get(urlEqualTo("/v2/payments/tr_f")), 200, """
                {"id":"tr_f","status":"paid","amount":{"value":"10.00","currency":"EUR"},
                 "amountRefunded":{"value":"10.00","currency":"EUR"}}""");
        json(get(urlEqualTo("/v2/payments/tr_p")), 200, """
                {"id":"tr_p","status":"paid","amount":{"value":"10.00","currency":"EUR"},
                 "amountRefunded":{"value":"4.00","currency":"EUR"}}""");
        json(get(urlEqualTo("/v2/payments/tr_n")), 200, """
                {"id":"tr_n","status":"paid","amount":{"value":"10.00","currency":"EUR"},
                 "amountRefunded":{"value":"0.00","currency":"EUR"}}""");

        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_f")).containsEntry("status", "REFUNDED");
        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_p")).containsEntry("status", "PAID");
        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_n")).containsEntry("status", "PAID");
    }

    @Test
    void theDerivedAdyenKeyDependsOnTheMerchantAccountOfTheConnection() {
        PaymentsConfig other = PaymentsTestSupport.adyen();
        other.setMerchantAccount("OtherShop");
        PaymentsRegistry second = new PaymentsRegistry(Map.of("adyen", other), null);
        json(
                post(urlEqualTo("/v71/paymentLinks")),
                201,
                "{\"id\":\"PL1\",\"url\":\"https://test.adyen.link/PL1\",\"status\":\"active\"}");
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("connection", "adyen");
        for (Object[] pair : new Object[][] {
            {"reference", "order-4711"},
            {"amount", "10.00"},
            {"currency", "EUR"},
            {"returnUrl", PaymentsTestSupport.RETURN_URL}
        }) {
            parameters.put((String) pair[0], pair[1]);
        }

        PaymentsAction.CREATE.execute(registry, parameters, Set.of());
        PaymentsAction.CREATE.execute(second, parameters, Set.of());

        List<String> keys = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v71/paymentLinks"))).stream()
                .map(r -> r.getHeader("Idempotency-Key"))
                .toList();
        assertThat(keys).hasSize(2).doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @ValueSource(strings = {"mollie", "paypal"})
    void anInvalidCaptureModeNamesTheOperationTheConnectionAndTheValue(String connection) {
        assertThatThrownBy(() -> run(PaymentsAction.CREATE, connection, create("captureMode", "bogus")))
                .hasMessageContaining("payments-create on connection '" + connection + "'")
                .hasMessageContaining("'captureMode' must be automatic or manual, was 'bogus'");
    }

    @Test
    void anUnknownMolliePaymentStatusNamesTheOperationTheConnectionAndTheValue() {
        json(get(urlEqualTo("/v2/payments/tr_u")), 200, "{\"id\":\"tr_u\",\"status\":\"weird\"}");

        assertThatThrownBy(() -> run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_u"))
                .hasMessageContaining("payments-status on connection 'mollie'")
                .hasMessageContaining("('weird')");
    }

    @Test
    void anAdyenReferenceWithAColonIsRefusedAtCreateCaptureCancelAndRefundBeforeAnyCall() {
        assertThatThrownBy(() -> run(PaymentsAction.CREATE, "adyen", create("reference", "ord:1")))
                .hasMessageContaining("payments-create on connection 'adyen'")
                .hasMessageContaining("parameter 'reference' must not contain ':'");
        assertThatThrownBy(() -> run(
                        PaymentsAction.CAPTURE,
                        "adyen",
                        "paymentId",
                        "853584712345678A",
                        "amount",
                        "1.00",
                        "currency",
                        "EUR",
                        "reference",
                        "c:1"))
                .hasMessageContaining("parameter 'reference' must not contain ':'");
        assertThatThrownBy(
                        () -> run(PaymentsAction.CANCEL, "adyen", "paymentId", "853584712345678A", "reference", "c:1"))
                .hasMessageContaining("parameter 'reference' must not contain ':'");
        assertThatThrownBy(() -> run(
                        PaymentsAction.REFUND,
                        "adyen",
                        "paymentId",
                        "853584712345678A",
                        "reference",
                        "r:1",
                        "amount",
                        "1.00",
                        "currency",
                        "EUR"))
                .hasMessageContaining("parameter 'reference' must not contain ':'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
        // Mollie and PayPal have no such rule
        json(
                post(urlEqualTo("/v2/payments")),
                201,
                "{\"id\":\"tr_1\",\"status\":\"open\",\"_links\":{\"checkout\":{\"href\":\"https://m/c\"}}}");
        assertThat(run(PaymentsAction.CREATE, "mollie", create("reference", "ord:1")))
                .containsEntry("reference", "ord:1");
    }

    @Test
    void aMollieRefundOfEverythingCapturedIsRefundedEvenWhenLessThanThePaymentWasCaptured() {
        json(get(urlEqualTo("/v2/payments/tr_c")), 200, """
                {"id":"tr_c","status":"paid","amount":{"value":"10.00","currency":"EUR"},
                 "amountCaptured":{"value":"6.00","currency":"EUR"},"amountRefunded":{"value":"6.00","currency":"EUR"}}""");
        json(get(urlEqualTo("/v2/payments/tr_d")), 200, """
                {"id":"tr_d","status":"paid","amount":{"value":"10.00","currency":"EUR"},
                 "amountCaptured":{"value":"6.00","currency":"EUR"},"amountRefunded":{"value":"5.00","currency":"EUR"}}""");

        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_c")).containsEntry("status", "REFUNDED");
        assertThat(run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_d")).containsEntry("status", "PAID");
    }

    @Test
    void aPayPalRefundFallsBackToThePurchaseUnitsCustomIdWhenTheCaptureHasNone() {
        paypalToken();
        json(get(urlEqualTo("/v2/checkout/orders/O10")), 200, """
                {"id":"O10","status":"COMPLETED","intent":"CAPTURE","purchase_units":[{"custom_id":"unit-ref",
                 "payments":{"captures":[{"id":"CAP-10","status":"COMPLETED"}]}}]}""");
        json(
                post(urlEqualTo("/v2/payments/captures/CAP-10/refund")),
                201,
                "{\"id\":\"REF-10\",\"status\":\"COMPLETED\"}");

        run(
                PaymentsAction.REFUND,
                "paypal",
                "paymentId",
                "O10",
                "reference",
                "refund-9",
                "amount",
                "1.00",
                "currency",
                "EUR");

        WIREMOCK.verify(
                postRequestedFor(urlEqualTo("/v2/payments/captures/CAP-10/refund"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"amount\":{\"currency_code\":\"EUR\",\"value\":\"1.00\"},\"custom_id\":\"unit-ref\",\"invoice_id\":\"refund-9\"}")));
    }

    @Test
    void aMollie422IsAPaymentRejectedForAnExistingPaymentAndAnIncidentOnCreate() {
        String[] refund = {
            "paymentId",
            "tr_9",
            "reference",
            "r",
            "amount",
            "1.00",
            "currency",
            "EUR",
            "bpmnErrorOn",
            "PAYMENT_REJECTED"
        };
        json(post(urlEqualTo("/v2/payments/tr_9/refunds")), 422, "{\"status\":422,\"title\":\"Unprocessable Entity\"}");
        assertThatThrownBy(() -> run(PaymentsAction.REFUND, "mollie", (Object[]) refund))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REJECTED"));

        json(delete(urlEqualTo("/v2/payments/tr_9")), 422, "{\"status\":422,\"title\":\"Unprocessable Entity\"}");
        assertThatThrownBy(() ->
                        run(PaymentsAction.CANCEL, "mollie", "paymentId", "tr_9", "bpmnErrorOn", "PAYMENT_REJECTED"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REJECTED"));

        json(
                post(urlEqualTo("/v2/payments")),
                422,
                "{\"status\":422,\"title\":\"Unprocessable Entity\",\"field\":\"amount\"}");
        assertThatThrownBy(() -> run(PaymentsAction.CREATE, "mollie", create("bpmnErrorOn", "PAYMENT_REJECTED")))
                .isInstanceOf(PaymentsApiException.class);
    }

    private static String paypalIssue(String issue) {
        return "{\"name\":\"UNPROCESSABLE_ENTITY\",\"details\":[{\"issue\":\"" + issue + "\"}]}";
    }

    static Stream<Arguments> rejectionTable() {
        String adyenErr = "{\"status\":422,\"errorCode\":\"167\"}";
        String mollieErr = "{\"status\":422,\"title\":\"Unprocessable Entity\"}";
        String decline = "{\"name\":\"UNPROCESSABLE_ENTITY\",\"details\":[{\"issue\":\"INSTRUMENT_DECLINED\"}]}";
        String notApproved = "{\"name\":\"UNPROCESSABLE_ENTITY\",\"details\":[{\"issue\":\"ORDER_NOT_APPROVED\"}]}";
        String duplicate = "{\"name\":\"UNPROCESSABLE_ENTITY\",\"details\":[{\"issue\":\"DUPLICATE_INVOICE_ID\"}]}";
        String invalid = "{\"name\":\"INVALID_REQUEST\",\"details\":[{\"issue\":\"INSTRUMENT_DECLINED\"}]}";
        Stream.Builder<Arguments> all = Stream.builder();
        // provider, action, status, body, rejection
        for (PaymentsAction action : PaymentsAction.values()) {
            boolean existing = action != PaymentsAction.CREATE;
            all.add(Arguments.of("adyen", action, 400, "{}", false));
            all.add(Arguments.of("adyen", action, 402, "{}", true));
            all.add(Arguments.of("adyen", action, 404, "{}", existing));
            all.add(Arguments.of("adyen", action, 409, "{}", false));
            all.add(Arguments.of("adyen", action, 422, adyenErr, false));
            all.add(Arguments.of("mollie", action, 400, "{}", false));
            all.add(Arguments.of("mollie", action, 402, "{}", true));
            all.add(Arguments.of("mollie", action, 404, "{}", existing));
            all.add(Arguments.of("mollie", action, 409, "{}", false));
            all.add(Arguments.of("mollie", action, 422, mollieErr, existing));
            all.add(Arguments.of("paypal", action, 400, invalid, false));
            all.add(Arguments.of("paypal", action, 402, "{}", true));
            all.add(Arguments.of("paypal", action, 404, "{}", existing));
            all.add(Arguments.of("paypal", action, 409, "{}", false));
            all.add(Arguments.of("paypal", action, 422, decline, true));
            all.add(Arguments.of("paypal", action, 422, notApproved, false));
            all.add(Arguments.of("paypal", action, 422, duplicate, false));
            for (String issue : new String[] {
                "REFUND_AMOUNT_EXCEEDED",
                "MAX_CAPTURE_AMOUNT_EXCEEDED",
                "PREVIOUSLY_CAPTURED",
                "AUTHORIZATION_EXPIRED",
                "TRANSACTION_DISPUTED"
            }) {
                all.add(Arguments.of("paypal", action, 422, paypalIssue(issue), existing));
            }
            for (String issue : new String[] {"CAPTURE_FULLY_REFUNDED", "REFUND_TIME_LIMIT_EXCEEDED"}) {
                all.add(Arguments.of("paypal", action, 422, paypalIssue(issue), false));
            }
        }
        return all.build();
    }

    @ParameterizedTest(name = "{0} {1} HTTP {2} {3}: rejection={4}")
    @MethodSource("rejectionTable")
    void theRejectionRuleOfEveryProviderActionAndStatus(
            String provider, PaymentsAction action, int status, String body, boolean rejection) {
        // every request of the provider answers with the failure; the more specific stubs below win
        WIREMOCK.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(status).withBody(body)));
        paypalToken();
        if (provider.equals("paypal") && action == PaymentsAction.REFUND) {
            json(get(urlEqualTo("/v2/checkout/orders/O1")), 200, """
                    {"id":"O1","status":"COMPLETED","intent":"CAPTURE","purchase_units":[{"payments":{"captures":[{"id":"CAP-1","status":"COMPLETED"}]}}]}""");
        } else if (provider.equals("paypal") && action == PaymentsAction.CAPTURE) {
            json(get(urlEqualTo("/v2/checkout/orders/O1")), 200, """
                    {"id":"O1","status":"APPROVED","intent":"CAPTURE","purchase_units":[{}]}""");
        }
        Object[] pairs = pairs(provider, action);

        if (rejection) {
            assertThatThrownBy(() -> run(action, provider, pairs))
                    .as("rejection")
                    .isInstanceOfSatisfying(
                            BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("PAYMENT_REJECTED"));
        } else {
            assertThatThrownBy(() -> run(action, provider, pairs))
                    .as("incident")
                    .isInstanceOf(PaymentsApiException.class);
        }
    }

    private static Object[] pairs(String provider, PaymentsAction action) {
        String id = switch (provider) {
            case "adyen" -> "853584712345678A";
            case "mollie" -> "tr_9";
            default -> "O1";
        };
        return switch (action) {
            case CREATE -> create("bpmnErrorOn", "PAYMENT_REJECTED");
            case STATUS -> new Object[] {"paymentId", id, "bpmnErrorOn", "PAYMENT_REJECTED"};
            case CAPTURE ->
                provider.equals("paypal")
                        ? new Object[] {"paymentId", id, "bpmnErrorOn", "PAYMENT_REJECTED"}
                        : new Object[] {
                            "paymentId", id, "amount", "1.00", "currency", "EUR", "bpmnErrorOn", "PAYMENT_REJECTED"
                        };
            case CANCEL -> new Object[] {"paymentId", id, "bpmnErrorOn", "PAYMENT_REJECTED"};
            case REFUND ->
                new Object[] {
                    "paymentId",
                    id,
                    "reference",
                    "r-1",
                    "amount",
                    "1.00",
                    "currency",
                    "EUR",
                    "bpmnErrorOn",
                    "PAYMENT_REJECTED"
                };
        };
    }
}
