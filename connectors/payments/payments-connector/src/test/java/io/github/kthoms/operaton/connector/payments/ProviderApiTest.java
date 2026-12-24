/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
        assertThat(keys.get(3)).isEqualTo("my-key-1");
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
                {"id":"O5","status":"COMPLETED","intent":"CAPTURE","purchase_units":[{"payments":{"captures":[{"id":"CAP-5","status":"COMPLETED"}]}}]}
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
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/payments/captures/CAP-5/refund"))
                .withHeader("PayPal-Request-Id", matching("[0-9a-f]{64}"))
                .withRequestBody(equalToJson(
                        "{\"amount\":{\"currency_code\":\"EUR\",\"value\":\"3.00\"},\"note_to_payer\":\"refund-1\"}")));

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
                422,
                "{\"status\":422,\"title\":\"Unprocessable Entity\",\"detail\":\"The amount is higher than the maximum refundable amount\"}");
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
                .hasMessageContaining("does not know (teleported)");
    }

    @Test
    void aResultVerifyIsUsedOnlyForReads() {
        // the status read sends no idempotency key and no body
        json(get(urlEqualTo("/v2/payments/tr_1")), 200, "{\"id\":\"tr_1\",\"status\":\"open\"}");
        run(PaymentsAction.STATUS, "mollie", "paymentId", "tr_1");
        RequestPatternBuilder read = getRequestedFor(urlEqualTo("/v2/payments/tr_1"));
        assertThat(WIREMOCK.findAll(read).get(0).getHeader("Idempotency-Key")).isNull();
    }
}
