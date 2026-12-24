/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.payments.PaymentsTestSupport.WIREMOCK;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.payments.inbound.PaymentsNotificationHandler;
import io.github.kthoms.operaton.connector.payments.inbound.PaymentsNotificationHandler.Response;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The signed notifications of the three providers end to end on a real embedded engine: authenticity (Adyen HMAC,
 * Mollie fetch, PayPal verify-webhook-signature), size and format limits, de-duplication and the correlation to the
 * waiting process instance.
 */
class NotificationHandlerTest {

    private static final String WAIT = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="payments-test">
              <message id="m" name="payments-notification"/>
              <process id="await-payment" isExecutable="true" operaton:historyTimeToLive="1">
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="first"/>
                <intermediateCatchEvent id="first"><messageEventDefinition messageRef="m"/></intermediateCatchEvent>
                <sequenceFlow id="f2" sourceRef="first" targetRef="second"/>
                <intermediateCatchEvent id="second"><messageEventDefinition messageRef="m"/></intermediateCatchEvent>
                <sequenceFlow id="f3" sourceRef="second" targetRef="end"/>
                <endEvent id="end"/>
              </process>
            </definitions>
            """;

    private ProcessEngine engine;
    private PaymentsNotificationHandler handler;

    @BeforeEach
    void start() {
        WIREMOCK.resetAll();
        PaymentsPlugin plugin = PaymentsTestSupport.plugin();
        engine = PaymentsTestSupport.engine(plugin);
        handler = plugin.notificationHandler().orElseThrow();
        engine.getRepositoryService()
                .createDeployment()
                .addString("await.bpmn", WAIT)
                .deploy();
    }

    @AfterEach
    void stop() {
        engine.close();
    }

    private ProcessInstance waiting(String reference) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey("await-payment", Map.of("paymentReference", reference));
    }

    private List<String> activities(ProcessInstance instance) {
        return engine.getRuntimeService().getActiveActivityIds(instance.getId());
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private boolean running(ProcessInstance instance) {
        return engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count()
                == 1;
    }

    // ---- Adyen

    /**
     * An Adyen standard webhook delivery signed as Adyen's HMACValidator.getDataToSign does: the raw values joined with
     * ':', no escaping, a missing originalReference as the empty string.
     */
    private static String adyen(
            String psp, String original, String reference, String value, String code, boolean success, String hmacKey)
            throws Exception {
        return adyen(psp, original, "ShopECOM", reference, value, code, success, hmacKey);
    }

    private static String adyen(
            String psp,
            String original,
            String merchant,
            String reference,
            String value,
            String code,
            boolean success,
            String hmacKey)
            throws Exception {
        String data = String.join(
                ":",
                psp,
                original == null ? "" : original,
                merchant,
                reference,
                value,
                "EUR",
                code,
                String.valueOf(success));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HexFormat.of().parseHex(hmacKey), "HmacSHA256"));
        String signature = Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        return "{\"live\":\"false\",\"notificationItems\":[{\"NotificationRequestItem\":{\"additionalData\":{\"hmacSignature\":\""
                + signature + "\"},\"amount\":{\"currency\":\"EUR\",\"value\":" + value + "},\"eventCode\":\"" + code
                + "\",\"eventDate\":\"2026-12-24T09:00:00+01:00\",\"merchantAccountCode\":\"" + merchant
                + "\",\"merchantReference\":\""
                + reference.replace("\\", "\\\\") + "\",\"pspReference\":\"" + psp + "\""
                + (original == null ? "" : ",\"originalReference\":\"" + original + "\"")
                + ",\"success\":\"" + success + "\"}}]}";
    }

    private Response adyenDelivery(String body) {
        return handler.handle(
                "adyen", Map.of("Content-Type", List.of("application/json")), body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void anAuthenticAdyenNotificationCorrelatesAndIsAcceptedInAdyensForm() throws Exception {
        ProcessInstance instance = waiting("order-4711");

        Response response = adyenDelivery(adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC));

        assertThat(response).isEqualTo(new Response(200, "[accepted]"));
        assertThat(activities(instance)).containsExactly("second");
        assertThat(variable(instance, "paymentId")).isEqualTo("853584712345678A");
        assertThat(variable(instance, "paymentStatus")).isEqualTo("AUTHORIZED");
        assertThat(variable(instance, "paymentEvent")).isEqualTo("AUTHORISATION");
        assertThat(variable(instance, "paymentAmount")).isEqualTo("10.00");
        assertThat(variable(instance, "paymentCurrency")).isEqualTo("EUR");
    }

    @Test
    void aRefundEventCarriesTheRefundsOwnReferenceAndThePaymentsPspReferenceAsPaymentId() throws Exception {
        // Adyen reports the reference of the refund request as the merchantReference of the REFUND event
        ProcessInstance instance = waiting("refund-1");

        adyenDelivery(adyen(
                "REF0000000000001",
                "853584712345678A",
                "refund-1",
                "250",
                "REFUND",
                true,
                PaymentsTestSupport.ADYEN_HMAC));

        assertThat(variable(instance, "paymentId")).isEqualTo("853584712345678A");
        assertThat(variable(instance, "paymentStatus")).isEqualTo("REFUNDED");
    }

    @Test
    void aSignatureOverRawValuesWithBackslashesVerifiesAndAnItemWithAColonInASignedFieldIsAcknowledgedAndIgnored()
            throws Exception {
        ProcessInstance backslash = waiting("ord\\x");
        ProcessInstance colon = waiting("ord:1");

        assertThat(adyenDelivery(adyen(
                                "853584712345678A",
                                null,
                                "ord\\x",
                                "1000",
                                "CAPTURE",
                                true,
                                PaymentsTestSupport.ADYEN_HMAC))
                        .status())
                .isEqualTo(200);
        assertThat(variable(backslash, "paymentStatus")).isEqualTo("PAID");

        // ':' joins the signed fields, so a ':' inside one makes the split ambiguous: acknowledged, never used
        assertThat(adyenDelivery(adyen(
                                "853584712345679A",
                                null,
                                "ord:1",
                                "1000",
                                "CAPTURE",
                                true,
                                PaymentsTestSupport.ADYEN_HMAC))
                        .status())
                .isEqualTo(200);
        assertThat(activities(colon)).containsExactly("first");
        assertThat(variable(colon, "paymentId")).isNull();
    }

    @Test
    void anItemWithAColonDoesNotStopAGenuineItemOfTheSameDelivery() throws Exception {
        ProcessInstance instance = waiting("order-4711");
        String colon =
                adyen("853584712345679A", null, "ord:1", "1000", "CAPTURE", true, PaymentsTestSupport.ADYEN_HMAC);
        String good = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);
        String delivery = "{\"live\":\"false\",\"notificationItems\":["
                + colon.substring(colon.indexOf("{\"NotificationRequestItem\""), colon.lastIndexOf("]")) + ","
                + good.substring(good.indexOf("{\"NotificationRequestItem\""), good.lastIndexOf("]")) + "]}";

        assertThat(adyenDelivery(delivery).status()).isEqualTo(200);
        assertThat(variable(instance, "paymentStatus")).isEqualTo("AUTHORIZED");
    }

    @Test
    void aGenuinelySignedReportAvailableWithoutAMerchantReferenceIsAcknowledged() throws Exception {
        ProcessInstance instance = waiting("order-4711");

        Response response = adyenDelivery(
                adyen("REP0000000000001", null, "", "0", "REPORT_AVAILABLE", true, PaymentsTestSupport.ADYEN_HMAC));

        assertThat(response).isEqualTo(new Response(200, "[accepted]"));
        assertThat(activities(instance)).containsExactly("first");
    }

    @Test
    void aGenuineItemWhoseReferenceIsNotAnIdentifierIsAcknowledgedAndTheOtherItemsAreStillCorrelated()
            throws Exception {
        ProcessInstance instance = waiting("order-4711");
        String umlaut = adyen(
                "853584712345679A",
                null,
                "Bestellung-\u00dc",
                "1000",
                "AUTHORISATION",
                true,
                PaymentsTestSupport.ADYEN_HMAC);
        String good = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);
        String delivery = "{\"live\":\"false\",\"notificationItems\":["
                + umlaut.substring(umlaut.indexOf("{\"NotificationRequestItem\""), umlaut.lastIndexOf("]")) + ","
                + good.substring(good.indexOf("{\"NotificationRequestItem\""), good.lastIndexOf("]")) + "]}";

        assertThat(adyenDelivery(delivery)).isEqualTo(new Response(200, "[accepted]"));
        assertThat(variable(instance, "paymentStatus")).isEqualTo("AUTHORIZED");
        assertThat(variable(instance, "paymentId")).isEqualTo("853584712345678A");
    }

    /** Every event code of Adyen with its success flag and the neutral status it reports ({@code null}: ignored). */
    private static final Object[][] ADYEN_CODES = {
        {"AUTHORISATION", true, "AUTHORIZED"},
        {"AUTHORISATION", false, null},
        {"CAPTURE", true, "PAID"},
        {"CAPTURE", false, "CAPTURE_FAILED"},
        {"CAPTURE_FAILED", true, "CAPTURE_FAILED"},
        {"CANCELLATION", true, "CANCELED"},
        {"CANCELLATION", false, null},
        {"REFUND", true, "REFUNDED"},
        {"REFUND", false, "REFUND_FAILED"},
        {"REFUND_FAILED", true, "REFUND_FAILED"},
        {"REFUNDED_REVERSED", true, "REFUND_FAILED"},
        {"OFFER_CLOSED", true, "EXPIRED"},
        {"REPORT_AVAILABLE", true, null},
        {"PENDING", true, null},
    };

    @Test
    void everyAdyenEventCodeReportsItsNeutralStatusOrIsIgnored() throws Exception {
        int row = 0;
        for (Object[] entry : ADYEN_CODES) {
            String code = (String) entry[0];
            boolean success = (Boolean) entry[1];
            String reference = "table-" + row;
            ProcessInstance instance = waiting(reference);

            Response response = adyenDelivery(
                    adyen("PSP" + row++, null, reference, "1000", code, success, PaymentsTestSupport.ADYEN_HMAC));

            assertThat(response.status()).as(code + " " + success).isEqualTo(200);
            if (entry[2] == null) {
                assertThat(activities(instance)).as(code + " is ignored").containsExactly("first");
            } else {
                assertThat(variable(instance, "paymentStatus"))
                        .as(code + " " + success)
                        .isEqualTo(entry[2]);
            }
        }
    }

    private static String paypalEvent(int n, String type, String reference) {
        boolean order = type.equals("CHECKOUT.ORDER.APPROVED") || type.equals("CHECKOUT.PAYMENT-APPROVAL.REVERSED");
        boolean refund = type.equals("PAYMENT.CAPTURE.REFUNDED");
        // a refund resource as the connector's refund request produces it: custom_id is the order's reference (read
        // from the capture), invoice_id the refund's own reference; it names its capture by a link, not by related ids
        String resource = refund
                ? "{\"id\":\"REF-" + n + "\",\"status\":\"COMPLETED\",\"custom_id\":\"" + reference
                        + "\",\"invoice_id\":\"refund-1\",\"amount\":{\"currency_code\":\"EUR\",\"value\":\"10.00\"},"
                        + "\"links\":[{\"rel\":\"up\",\"href\":\"https://api.sandbox.paypal.com/v2/payments/captures/CAP-9\"}]}"
                : order
                        ? "{\"id\":\"5O190127TN364715T\",\"purchase_units\":[{\"reference_id\":\"" + reference + "\"}]}"
                        : "{\"id\":\"CAP-" + n + "\",\"custom_id\":\"" + reference
                                + "\",\"amount\":{\"currency_code\":\"EUR\","
                                + "\"value\":\"10.00\"},\"supplementary_data\":{\"related_ids\":{\"order_id\":\"5O190127TN364715T\"}}}";
        return "{\"id\":\"WH-" + n + "\",\"event_type\":\"" + type + "\",\"resource\":" + resource + "}";
    }

    @Test
    void everyPayPalEventTypeReportsItsNeutralStatusOrIsIgnored() {
        paypalVerification("SUCCESS");
        Object[][] types = {
            {"CHECKOUT.ORDER.APPROVED", "AUTHORIZED"},
            {"CHECKOUT.PAYMENT-APPROVAL.REVERSED", "CANCELED"},
            {"PAYMENT.CAPTURE.COMPLETED", "PAID"},
            {"PAYMENT.CAPTURE.PENDING", "PENDING"},
            {"PAYMENT.CAPTURE.DENIED", "FAILED"},
            {"PAYMENT.CAPTURE.DECLINED", "FAILED"},
            {"PAYMENT.CAPTURE.REFUNDED", "REFUNDED"},
            {"PAYMENT.CAPTURE.REVERSED", "REFUNDED"},
            {"PAYMENT.AUTHORIZATION.VOIDED", "CANCELED"},
            {"BILLING.PLAN.CREATED", null},
        };
        int n = 0;
        for (Object[] entry : types) {
            String type = (String) entry[0];
            String reference = "pp-" + n;
            ProcessInstance instance = waiting(reference);

            Response response = paypalDelivery(
                    paypalEvent(n++, type, reference),
                    paypalHeaders("https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1"));

            assertThat(response.status()).as(type).isEqualTo(200);
            if (entry[1] == null) {
                assertThat(activities(instance)).as(type + " is ignored").containsExactly("first");
            } else {
                assertThat(variable(instance, "paymentStatus")).as(type).isEqualTo(entry[1]);
            }
        }
    }

    @Test
    void aPayPalReferenceThatIsNotAnIdentifierIsAcknowledgedAndNotCorrelated() {
        ProcessInstance instance = waiting("order-4711");
        paypalVerification("SUCCESS");
        String event = PAYPAL_EVENT.replace("order-4711", "Bestellung-\u00dc");

        Response response =
                paypalDelivery(event, paypalHeaders("https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1"));

        assertThat(response.status()).isEqualTo(200);
        assertThat(activities(instance)).containsExactly("first");
    }

    @Test
    void thePayPalTransmissionTimeIsAcceptedAt300SecondsAndRefusedAt301InBothDirections() {
        java.time.Instant now = java.time.Instant.parse("2026-12-24T10:00:00Z");
        PaymentsNotificationHandler timed = handlerWithClock(java.time.Clock.fixed(now, java.time.ZoneOffset.UTC));
        paypalVerification("SUCCESS");
        String cert = "https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1";
        int n = 100;
        Object[][] rows = {
            {-300L, 200}, {-301L, 401}, {300L, 200}, {301L, 401},
        };
        int verified = 0;
        for (Object[] row : rows) {
            String event = PAYPAL_EVENT.replace("WH-1AB23456CD789012E-3FG45678HI901234J", "WH-" + n++);

            Response response = timed.handle(
                    "paypal",
                    paypalHeaders(cert, now.plusSeconds((Long) row[0])),
                    event.getBytes(StandardCharsets.UTF_8));

            assertThat(response.status()).as("offset " + row[0] + " s").isEqualTo(row[1]);
            if ((Integer) row[1] == 200) {
                verified++;
            }
            WIREMOCK.verify(verified, postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature")));
        }
    }

    private PaymentsNotificationHandler handlerWithClock(java.time.Clock clock) {
        PaymentsPlugin plugin = new PaymentsPlugin(
                new PaymentsRegistry(PaymentsTestSupport.connections(), null, 2000, duration -> {}, clock));
        other = PaymentsTestSupport.engine(plugin);
        return plugin.notificationHandler().orElseThrow();
    }

    // ---- failures while correlating

    /** A delegate that fails as many times as {@link #failures} says, then works. */
    public static final class FailOnce implements org.operaton.bpm.engine.delegate.JavaDelegate {
        static final java.util.concurrent.atomic.AtomicInteger FAILURES =
                new java.util.concurrent.atomic.AtomicInteger();
        static volatile boolean wrapLockConflict;

        @Override
        public void execute(org.operaton.bpm.engine.delegate.DelegateExecution execution) {
            if (FAILURES.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                if (wrapLockConflict) {
                    throw new IllegalStateException(
                            "wrapped", new org.operaton.bpm.engine.OptimisticLockingException("conflict"));
                }
                throw new IllegalStateException("listener failed");
            }
        }
    }

    private static final String FAILING_WAIT = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="payments-test">
              <message id="m" name="payments-notification"/>
              <process id="await-failing" isExecutable="true" operaton:historyTimeToLive="1">
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="first"/>
                <intermediateCatchEvent id="first"><messageEventDefinition messageRef="m"/></intermediateCatchEvent>
                <sequenceFlow id="f2" sourceRef="first" targetRef="work"/>
                <serviceTask id="work" operaton:class="io.github.kthoms.operaton.connector.payments.NotificationHandlerTest$FailOnce"/>
                <sequenceFlow id="f3" sourceRef="work" targetRef="second"/>
                <intermediateCatchEvent id="second"><messageEventDefinition messageRef="m"/></intermediateCatchEvent>
                <sequenceFlow id="f4" sourceRef="second" targetRef="end"/>
                <endEvent id="end"/>
              </process>
            </definitions>
            """;

    private ProcessInstance failingWaiting(String reference) {
        engine.getRepositoryService()
                .createDeployment()
                .addString("failing.bpmn", FAILING_WAIT)
                .deploy();
        return engine.getRuntimeService()
                .startProcessInstanceByKey("await-failing", Map.of("paymentReference", reference));
    }

    @Test
    void aFailureAfterTheCatchEventIsAnswered500AndTheRedeliveryIsHandled() throws Exception {
        ProcessInstance instance = failingWaiting("order-4711");
        FailOnce.FAILURES.set(1);
        FailOnce.wrapLockConflict = false;
        String delivery = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);

        assertThat(adyenDelivery(delivery)).isEqualTo(new Response(500, "failed"));
        assertThat(activities(instance)).as("rolled back: still waiting").containsExactly("first");

        assertThat(adyenDelivery(delivery)).isEqualTo(new Response(200, "[accepted]"));
        assertThat(activities(instance)).containsExactly("second");
    }

    @Test
    void aLockConflictWrappedInAnotherExceptionIsAnswered503AndTheRedeliveryIsHandled() throws Exception {
        ProcessInstance instance = failingWaiting("order-4711");
        FailOnce.FAILURES.set(1);
        FailOnce.wrapLockConflict = true;
        String delivery = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);

        assertThat(adyenDelivery(delivery)).isEqualTo(new Response(503, "busy, retry"));
        assertThat(activities(instance)).containsExactly("first");

        assertThat(adyenDelivery(delivery).status()).isEqualTo(200);
        assertThat(activities(instance)).containsExactly("second");
    }

    @Test
    void aRedeliveryAfterAPartialFailureDoesNotCorrelateTheInstancesThatGotTheEventAlready() throws Exception {
        ProcessInstance plain = waiting("order-4711");
        ProcessInstance failing = failingWaiting("order-4711");
        FailOnce.FAILURES.set(1);
        FailOnce.wrapLockConflict = true;
        String delivery = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);

        assertThat(adyenDelivery(delivery).status()).isEqualTo(503);
        assertThat(adyenDelivery(delivery).status()).isEqualTo(200);

        // each instance got the event exactly once: both wait at their second catch event, neither has ended
        assertThat(activities(plain)).containsExactly("second");
        assertThat(activities(failing)).containsExactly("second");
    }

    @Test
    void aConnectionWithItsOwnMessageNameAndCorrelationVariableCorrelatesOnlyItsOwnCatchEvent() throws Exception {
        PaymentsConfig adyen = PaymentsTestSupport.adyen();
        adyen.setMessageName("pay-done");
        adyen.setCorrelationVariable("orderRef");
        PaymentsPlugin plugin = new PaymentsPlugin();
        plugin.setConnections(Map.of("adyen", adyen));
        other = PaymentsTestSupport.engine(plugin);
        other.getRepositoryService()
                .createDeployment()
                .addString(
                        "own.bpmn",
                        WAIT.replace("await-payment", "await-own").replace("payments-notification", "pay-done"))
                .deploy();
        other.getRepositoryService()
                .createDeployment()
                .addString("default.bpmn", WAIT.replace("await-payment", "await-default"))
                .deploy();
        // the right variable but the default message name, and the right message but the default variable
        ProcessInstance defaultMessage =
                other.getRuntimeService().startProcessInstanceByKey("await-default", Map.of("orderRef", "order-4711"));
        ProcessInstance ownName =
                other.getRuntimeService().startProcessInstanceByKey("await-own", Map.of("orderRef", "order-4711"));
        ProcessInstance wrongVariable = other.getRuntimeService()
                .startProcessInstanceByKey("await-own", Map.of("paymentReference", "order-4711"));

        Response response = plugin.notificationHandler()
                .orElseThrow()
                .handle(
                        "adyen",
                        Map.of(),
                        adyen(
                                        "853584712345678A",
                                        null,
                                        "order-4711",
                                        "1000",
                                        "AUTHORISATION",
                                        true,
                                        PaymentsTestSupport.ADYEN_HMAC)
                                .getBytes(StandardCharsets.UTF_8));

        assertThat(response.status()).isEqualTo(200);
        assertThat(other.getRuntimeService().getActiveActivityIds(ownName.getId()))
                .containsExactly("second");
        assertThat(other.getRuntimeService().getActiveActivityIds(wrongVariable.getId()))
                .containsExactly("first");
        assertThat(other.getRuntimeService().getActiveActivityIds(defaultMessage.getId()))
                .containsExactly("first");
    }

    private static String hmac(String hexKey, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HexFormat.of().parseHex(hexKey), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Adyen's published HMAC example (https://docs.adyen.com/development-resources/webhooks/verify-hmac-signatures/ and
     * the HMACValidator test of adyen-java-api-library): HMAC key 44782DEF...A056, merchant TestMerchant, the signed
     * string {@code 7914073381342284::TestMerchant:TestPayment-1407325143704:1130:EUR:AUTHORISATION:true} and the
     * signature {@code coqCmt/IZ4E3CzPvMY8zTjQVL5hYJUiBRg8UU+iCWo0=}. The signature was also recomputed independently
     * with {@code openssl dgst -sha256 -mac HMAC -macopt hexkey:<key>}, which gives the same value.
     */
    @Test
    void adyensPublishedHmacExampleVerifies() {
        String key = "44782DEF547AAA06C910C43932B1EB0C71FC68D9D0C057550C48EC2ACF6BA056";
        PaymentsConfig adyen = PaymentsTestSupport.adyen();
        adyen.setMerchantAccount("TestMerchant");
        adyen.setHmacKey(key);
        PaymentsPlugin plugin = new PaymentsPlugin();
        plugin.setConnections(Map.of("adyen", adyen));
        other = PaymentsTestSupport.engine(plugin);
        String body = "{\"live\":\"false\",\"notificationItems\":[{\"NotificationRequestItem\":{"
                + "\"additionalData\":{\"hmacSignature\":\"coqCmt/IZ4E3CzPvMY8zTjQVL5hYJUiBRg8UU+iCWo0=\"},"
                + "\"amount\":{\"currency\":\"EUR\",\"value\":1130},\"eventCode\":\"AUTHORISATION\","
                + "\"eventDate\":\"2019-06-28T18:03:50+01:00\",\"merchantAccountCode\":\"TestMerchant\","
                + "\"merchantReference\":\"TestPayment-1407325143704\",\"pspReference\":\"7914073381342284\","
                + "\"success\":\"true\"}}]}";

        Response genuine = plugin.notificationHandler()
                .orElseThrow()
                .handle("adyen", Map.of(), body.getBytes(StandardCharsets.UTF_8));
        Response tampered = plugin.notificationHandler()
                .orElseThrow()
                .handle("adyen", Map.of(), body.replace("1130", "1131").getBytes(StandardCharsets.UTF_8));

        assertThat(genuine).isEqualTo(new Response(200, "[accepted]"));
        assertThat(tampered.status()).isEqualTo(401);
    }

    @Test
    void aDeliveryNestedDeeperThanSixtyFourLevelsIsRefusedAs400WithoutAStackOverflow() {
        String over = "{\"a\":" + "[".repeat(64) + "]".repeat(64) + "}";
        String huge = "{\"a\":" + "[".repeat(200_000);

        // that 64 levels still parse is asserted in JsonTest; here the delivery is refused, never a 500
        assertThat(adyenDelivery(over).status()).isEqualTo(400);
        assertThat(adyenDelivery(huge).status()).isEqualTo(400);
    }

    @Test
    void aTamperedAmountAWrongKeyAndAMissingSignatureAreRefusedAndNothingCorrelates() throws Exception {
        ProcessInstance instance = waiting("order-4711");
        String good = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);

        assertThat(adyenDelivery(good.replace("\"value\":1000", "\"value\":1")).status())
                .isEqualTo(401);
        assertThat(adyenDelivery(adyen(
                                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, "FF".repeat(32)))
                        .status())
                .isEqualTo(401);
        assertThat(adyenDelivery(good.replaceAll("\"additionalData\":\\{[^}]*\\},", ""))
                        .status())
                .isEqualTo(401);

        assertThat(activities(instance)).containsExactly("first");
    }

    @Test
    void oneForgedItemRejectsTheWholeDelivery() throws Exception {
        ProcessInstance instance = waiting("order-4711");
        String good = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);
        String item = good.substring(good.indexOf("{\"NotificationRequestItem\""), good.lastIndexOf("]"));
        String forged = item.replace("1000", "7");
        String delivery = "{\"live\":\"false\",\"notificationItems\":[" + item + "," + forged + "]}";

        assertThat(adyenDelivery(delivery).status()).isEqualTo(401);
        assertThat(activities(instance)).containsExactly("first");
    }

    @Test
    void aRepeatedDeliveryOfTheSameEventIsDroppedAndAnotherEventAdvances() throws Exception {
        ProcessInstance instance = waiting("order-4711");
        String authorised = adyen(
                "853584712345678A", null, "order-4711", "1000", "AUTHORISATION", true, PaymentsTestSupport.ADYEN_HMAC);

        assertThat(adyenDelivery(authorised).status()).isEqualTo(200);
        assertThat(activities(instance)).containsExactly("second");
        assertThat(adyenDelivery(authorised).status()).isEqualTo(200);
        assertThat(activities(instance))
                .as("the duplicate must not advance the process")
                .containsExactly("second");

        adyenDelivery(
                adyen("853584712345678A", null, "order-4711", "1000", "CAPTURE", true, PaymentsTestSupport.ADYEN_HMAC));
        assertThat(running(instance)).isFalse();
    }

    @Test
    void anEventForNoWaitingProcessAndAnUnreportedEventCodeAreAcknowledged() throws Exception {
        ProcessInstance instance = waiting("order-4711");

        assertThat(adyenDelivery(adyen(
                                "1",
                                null,
                                "order-other",
                                "1000",
                                "AUTHORISATION",
                                true,
                                PaymentsTestSupport.ADYEN_HMAC))
                        .status())
                .isEqualTo(200);
        assertThat(adyenDelivery(adyen(
                                "2",
                                null,
                                "order-4711",
                                "1000",
                                "REPORT_AVAILABLE",
                                true,
                                PaymentsTestSupport.ADYEN_HMAC))
                        .status())
                .isEqualTo(200);

        assertThat(activities(instance)).containsExactly("first");
    }

    @Test
    void aRefusedAuthorisationIsNotReportedAndTheWaitingProcessStaysWhereItIs() throws Exception {
        ProcessInstance instance = waiting("order-4711");

        adyenDelivery(adyen(
                "853584712345678A",
                null,
                "order-4711",
                "1000",
                "AUTHORISATION",
                false,
                PaymentsTestSupport.ADYEN_HMAC));

        assertThat(activities(instance)).containsExactly("first");
    }

    @Test
    void sizeFormatAndConnectionLimitsAnswerPreciseStatuses() {
        assertThat(handler.handle("adyen", Map.of(), new byte[PaymentsNotificationHandler.MAX_BODY_BYTES + 1])
                        .status())
                .isEqualTo(413);
        assertThat(handler.handle("adyen", Map.of(), "not json".getBytes(StandardCharsets.UTF_8))
                        .status())
                .isEqualTo(400);
        assertThat(handler.handle("adyen", Map.of(), "{\"notificationItems\":[]}".getBytes(StandardCharsets.UTF_8))
                        .status())
                .isEqualTo(400);
        assertThat(handler.handle("nope", Map.of(), "{}".getBytes(StandardCharsets.UTF_8))
                        .status())
                .isEqualTo(404);
        assertThat(handler.handle("", Map.of(), "{}".getBytes(StandardCharsets.UTF_8))
                        .status())
                .as("a blank connection name must not fall back to a default")
                .isEqualTo(404);
    }

    // ---- Mollie

    private Response mollieDelivery(String body) {
        return handler.handle(
                "mollie",
                Map.of("Content-Type", List.of("application/x-www-form-urlencoded")),
                body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aMollieNotificationIsVerifiedByFetchingThePaymentAndReportsTheFetchedState() {
        ProcessInstance instance = waiting("order-4711");
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_7UhSN1zuXS"))
                .willReturn(aResponse().withStatus(200).withBody("""
                {"id":"tr_7UhSN1zuXS","status":"paid","amount":{"value":"10.00","currency":"EUR"},
                 "amountRefunded":{"value":"0.00","currency":"EUR"},"metadata":{"reference":"order-4711"}}
                """)));

        Response response = mollieDelivery("id=tr_7UhSN1zuXS");

        assertThat(response).isEqualTo(new Response(200, "ok"));
        assertThat(variable(instance, "paymentId")).isEqualTo("tr_7UhSN1zuXS");
        assertThat(variable(instance, "paymentStatus")).isEqualTo("PAID");
        assertThat(variable(instance, "paymentAmountRefunded")).isEqualTo("0.00");
        WIREMOCK.verify(
                1,
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
                                urlEqualTo("/v2/payments/tr_7UhSN1zuXS"))
                        .withHeader(
                                "Authorization",
                                com.github.tomakehurst.wiremock.client.WireMock.equalTo(
                                        "Bearer " + PaymentsTestSupport.MOLLIE_KEY)));
    }

    @Test
    void aMollieNotificationForAnUnknownPaymentOrInTheWrongFormIsRefusedAndAProviderOutageAsksForARetry() {
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_unknown1"))
                .willReturn(aResponse().withStatus(404).withBody("{\"status\":404,\"title\":\"Not Found\"}")));
        WIREMOCK.stubFor(
                get(urlEqualTo("/v2/payments/tr_down1")).willReturn(aResponse().withStatus(503)));

        assertThat(mollieDelivery("id=tr_unknown1").status()).isEqualTo(400);
        assertThat(mollieDelivery("id=tr_a&id=tr_b").status()).isEqualTo(400);
        assertThat(mollieDelivery("{\"id\":\"tr_a\"}").status()).isEqualTo(400);
        assertThat(mollieDelivery("id=..%2F..%2Fx").status()).isEqualTo(400);
        assertThat(mollieDelivery("id=tr_down1").status()).isEqualTo(503);
    }

    // ---- PayPal

    private static final String PAYPAL_EVENT = """
            {"id":"WH-1AB23456CD789012E-3FG45678HI901234J","event_type":"PAYMENT.CAPTURE.COMPLETED",
             "resource":{"id":"CAP-9","status":"COMPLETED","custom_id":"order-4711","amount":{"currency_code":"EUR","value":"10.00"},
                         "supplementary_data":{"related_ids":{"order_id":"5O190127TN364715T"}}}}""";

    private Response paypalDelivery(String body, Map<String, List<String>> headers) {
        return handler.handle("paypal", headers, body.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, List<String>> paypalHeaders(String certUrl) {
        return paypalHeaders(certUrl, java.time.Instant.now());
    }

    private static Map<String, List<String>> paypalHeaders(String certUrl, java.time.Instant sent) {
        return Map.of(
                "PAYPAL-AUTH-ALGO", List.of("SHA256withRSA"),
                "PAYPAL-CERT-URL", List.of(certUrl),
                "PAYPAL-TRANSMISSION-ID", List.of("69cd13f0-d67a-11e5-baa3-778b53f4ae55"),
                "PAYPAL-TRANSMISSION-SIG", List.of("lmI95Jx3Y9nhR5SJWlHVIWpg4AgWTzw="),
                "PAYPAL-TRANSMISSION-TIME",
                        List.of(java.time.format.DateTimeFormatter.ISO_INSTANT.format(
                                sent.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))));
    }

    private static void paypalVerification(String status) {
        WIREMOCK.stubFor(post(urlEqualTo("/v1/oauth2/token"))
                .willReturn(aResponse().withStatus(200).withBody("{\"access_token\":\"tok\",\"expires_in\":32400}")));
        WIREMOCK.stubFor(post(urlEqualTo("/v1/notifications/verify-webhook-signature"))
                .willReturn(aResponse().withStatus(200).withBody("{\"verification_status\":\"" + status + "\"}")));
    }

    @Test
    void aPayPalNotificationIsVerifiedByPayPalWithTheEventExactlyAsReceived() {
        ProcessInstance instance = waiting("order-4711");
        paypalVerification("SUCCESS");

        Response response = paypalDelivery(
                PAYPAL_EVENT, paypalHeaders("https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1"));

        assertThat(response).isEqualTo(new Response(200, "ok"));
        assertThat(variable(instance, "paymentId")).isEqualTo("5O190127TN364715T");
        assertThat(variable(instance, "paymentStatus")).isEqualTo("PAID");
        assertThat(variable(instance, "paymentAmount")).isEqualTo("10.00");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature"))
                .withRequestBody(containing("\"webhook_id\":\"" + PaymentsTestSupport.PAYPAL_WEBHOOK + "\""))
                .withRequestBody(containing("\"transmission_id\":\"69cd13f0-d67a-11e5-baa3-778b53f4ae55\""))
                .withRequestBody(containing("\"webhook_event\":" + PAYPAL_EVENT)));
    }

    @Test
    void aPayPalNotificationThatPayPalDoesNotVerifyOrWithAForeignCertUrlOrMissingHeadersIsRefused() {
        ProcessInstance instance = waiting("order-4711");
        paypalVerification("FAILURE");
        String good = "https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1";

        assertThat(paypalDelivery(PAYPAL_EVENT, paypalHeaders(good)).status()).isEqualTo(401);
        assertThat(paypalDelivery(PAYPAL_EVENT, paypalHeaders("https://evil.example.com/cert"))
                        .status())
                .isEqualTo(401);
        assertThat(paypalDelivery(PAYPAL_EVENT, paypalHeaders("http://api.paypal.com/cert"))
                        .status())
                .isEqualTo(401);
        assertThat(paypalDelivery(PAYPAL_EVENT, Map.of()).status()).isEqualTo(401);

        assertThat(activities(instance)).containsExactly("first");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature")));
    }

    @Test
    void aPayPalDeliveryWhoseTransmissionTimeIsMoreThanFiveMinutesFromNowIsRefusedWithoutAskingPayPal() {
        ProcessInstance instance = waiting("order-4711");
        paypalVerification("SUCCESS");
        String cert = "https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1";
        java.time.Instant now = java.time.Instant.now();

        assertThat(paypalDelivery(PAYPAL_EVENT, paypalHeaders(cert, now.minusSeconds(6 * 60)))
                        .status())
                .as("a recorded delivery replayed later")
                .isEqualTo(401);
        assertThat(paypalDelivery(PAYPAL_EVENT, paypalHeaders(cert, now.plusSeconds(6 * 60)))
                        .status())
                .as("a time ahead of the clock")
                .isEqualTo(401);
        Map<String, List<String>> unparsable = new java.util.LinkedHashMap<>(paypalHeaders(cert));
        unparsable.put("PAYPAL-TRANSMISSION-TIME", List.of("yesterday"));
        assertThat(paypalDelivery(PAYPAL_EVENT, unparsable).status()).isEqualTo(401);

        assertThat(activities(instance)).containsExactly("first");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature")));
        assertThat(paypalDelivery(PAYPAL_EVENT, paypalHeaders(cert, now.minusSeconds(4 * 60)))
                        .status())
                .as("within the window in the past")
                .isEqualTo(200);
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature")));
    }

    @Test
    void anUnknownConnectionAndAConnectionWithoutNotificationsAnswerTheSame404() {
        PaymentsConfig noHmac = PaymentsTestSupport.adyen();
        noHmac.setHmacKey(null);
        PaymentsPlugin plugin = new PaymentsPlugin();
        plugin.setConnections(Map.of("adyen", noHmac));
        other = PaymentsTestSupport.engine(plugin);
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        Response unknown = plugin.notificationHandler().orElseThrow().handle("nope", Map.of(), body);
        Response unconfigured = plugin.notificationHandler().orElseThrow().handle("adyen", Map.of(), body);

        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unconfigured).isEqualTo(unknown);
    }

    @Test
    void anUnreportedPayPalEventTypeIsAcknowledgedWithoutCorrelation() {
        ProcessInstance instance = waiting("order-4711");
        paypalVerification("SUCCESS");

        Response response = paypalDelivery(
                PAYPAL_EVENT.replace("PAYMENT.CAPTURE.COMPLETED", "BILLING.PLAN.CREATED"),
                paypalHeaders("https://api.paypal.com/v1/notifications/certs/CERT-1"));

        assertThat(response.status()).isEqualTo(200);
        assertThat(activities(instance)).containsExactly("first");
    }

    @Test
    void aConnectionWithoutTheNotificationSecretAnswers404() {
        PaymentsConfig adyen = PaymentsTestSupport.adyen();
        adyen.setHmacKey(null);
        PaymentsPlugin plugin = new PaymentsPlugin();
        plugin.setConnections(Map.of("adyen", adyen));
        ProcessEngine other = PaymentsTestSupport.engine(plugin);
        try {
            assertThat(plugin.notificationHandler()
                            .orElseThrow()
                            .handle("adyen", Map.of(), "{}".getBytes(StandardCharsets.UTF_8))
                            .status())
                    .isEqualTo(404);
        } finally {
            other.close();
        }
    }

    // ---- Adyen: the merchant account of a signed item

    @Test
    void aGenuineAdyenItemOfAnotherMerchantAccountIsAcknowledgedAndNeverCorrelated() throws Exception {
        ProcessInstance instance = waiting("order-4711");

        // signed with the right key, but for a merchant account under the same company webhook
        Response response = adyenDelivery(adyen(
                "853584712345678A",
                null,
                "OtherShop",
                "order-4711",
                "1000",
                "AUTHORISATION",
                true,
                PaymentsTestSupport.ADYEN_HMAC));

        assertThat(response).isEqualTo(new Response(200, "[accepted]"));
        assertThat(activities(instance)).containsExactly("first");
        assertThat(variable(instance, "paymentId")).isNull();
    }

    // ---- Mollie and PayPal: the cost of an anonymous delivery is bounded

    private interface Tuning {
        void apply(PaymentsConfig mollie, PaymentsConfig paypal);
    }

    private PaymentsNotificationHandler handlerWith(Tuning tuning) {
        Map<String, PaymentsConfig> connections = PaymentsTestSupport.connections();
        tuning.apply(connections.get("mollie"), connections.get("paypal"));
        PaymentsPlugin plugin = new PaymentsPlugin();
        plugin.setConnections(connections);
        other = PaymentsTestSupport.engine(plugin);
        return plugin.notificationHandler().orElseThrow();
    }

    private ProcessEngine other;

    @AfterEach
    void stopOther() {
        if (other != null) {
            other.close();
        }
    }

    private static void molliePaymentStub(String id) {
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/" + id))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":\"" + id
                                + "\",\"status\":\"paid\",\"amount\":{\"value\":\"10.00\",\"currency\":\"EUR\"},"
                                + "\"metadata\":{\"reference\":\"nobody-waits\"}}")));
    }

    private static Response mollieFrom(PaymentsNotificationHandler handler, String id) {
        return handler.handle(
                "mollie",
                Map.of("Content-Type", List.of("application/x-www-form-urlencoded")),
                ("id=" + id).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void notificationsBeyondThePerMinuteLimitAreAnswered503WithoutCallingTheProvider() {
        PaymentsNotificationHandler limited = handlerWith((mollie, paypal) -> mollie.setNotificationMaxPerMinute(2));
        molliePaymentStub("tr_rate1");

        assertThat(mollieFrom(limited, "tr_rate1").status()).isEqualTo(200);
        assertThat(mollieFrom(limited, "tr_rate1").status()).isEqualTo(200);
        assertThat(mollieFrom(limited, "tr_rate1")).isEqualTo(new Response(503, "busy, retry"));
        assertThat(mollieFrom(limited, "tr_rate1").status()).isEqualTo(503);

        WIREMOCK.verify(
                2,
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(urlEqualTo("/v2/payments/tr_rate1")));
    }

    @Test
    void aNotificationWhileTheConcurrencyLimitIsUsedUpIsAnswered503AtOnce() throws Exception {
        PaymentsNotificationHandler limited = handlerWith((mollie, paypal) -> mollie.setNotificationMaxConcurrent(1));
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_slow1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(1500)
                        .withBody(
                                "{\"id\":\"tr_slow1\",\"status\":\"paid\",\"metadata\":{\"reference\":\"nobody\"}}")));
        java.util.concurrent.atomic.AtomicReference<Response> first =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread running = new Thread(() -> first.set(mollieFrom(limited, "tr_slow1")));
        running.start();
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(WIREMOCK.getAllServeEvents())
                        .as("the first verification is under way")
                        .hasSize(1));

        Response refused = mollieFrom(limited, "tr_slow1");

        assertThat(refused).isEqualTo(new Response(503, "busy, retry"));
        assertThat(first.get())
                .as("refused while the first verification is still running")
                .isNull();
        assertThat(running.isAlive()).isTrue();
        running.join(10_000);
        assertThat(first.get().status()).isEqualTo(200);
        assertThat(mollieFrom(limited, "tr_slow1").status())
                .as("the slot is free again")
                .isEqualTo(200);
    }

    @Test
    void theLimitsAreKeptPerConnectionAndAdyensLocalCheckIsNotLimited() throws Exception {
        PaymentsNotificationHandler limited = handlerWith((mollie, paypal) -> {
            mollie.setNotificationMaxPerMinute(1);
            paypal.setNotificationMaxPerMinute(1);
        });
        molliePaymentStub("tr_conn1");
        paypalVerification("SUCCESS");
        String certUrl = "https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1";

        assertThat(mollieFrom(limited, "tr_conn1").status()).isEqualTo(200);
        assertThat(mollieFrom(limited, "tr_conn1").status()).isEqualTo(503);
        assertThat(limited.handle("paypal", paypalHeaders(certUrl), PAYPAL_EVENT.getBytes(StandardCharsets.UTF_8))
                        .status())
                .as("PayPal has its own allowance")
                .isEqualTo(200);
        for (int i = 0; i < 3; i++) {
            assertThat(limited.handle("adyen", Map.of(), "not json".getBytes(StandardCharsets.UTF_8))
                            .status())
                    .isEqualTo(400);
        }
    }

    @Test
    void theVerificationOfAMollieNotificationIsNeverRetriedInside() {
        // PaymentsTestSupport allows one retry per call; the notification path must make exactly one attempt
        WIREMOCK.stubFor(
                get(urlEqualTo("/v2/payments/tr_down2")).willReturn(aResponse().withStatus(503)));
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_busy2"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));

        assertThat(mollieDelivery("id=tr_down2")).isEqualTo(new Response(503, "cannot verify now, retry"));
        assertThat(mollieDelivery("id=tr_busy2").status()).isEqualTo(503);

        WIREMOCK.verify(
                1,
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(urlEqualTo("/v2/payments/tr_down2")));
        WIREMOCK.verify(
                1,
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(urlEqualTo("/v2/payments/tr_busy2")));
    }

    @Test
    void thePayPalVerificationIsNeverRetriedInside() {
        WIREMOCK.stubFor(post(urlEqualTo("/v1/oauth2/token"))
                .willReturn(aResponse().withStatus(200).withBody("{\"access_token\":\"tok\",\"expires_in\":32400}")));
        WIREMOCK.stubFor(post(urlEqualTo("/v1/notifications/verify-webhook-signature"))
                .willReturn(aResponse().withStatus(503)));

        Response response = paypalDelivery(
                PAYPAL_EVENT, paypalHeaders("https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1"));

        assertThat(response.status()).isEqualTo(503);
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature")));
    }

    @Test
    void aMollieConnectionWithoutANotificationUrlServesNoEndpoint() {
        PaymentsNotificationHandler noWebhook = handlerWith((mollie, paypal) -> mollie.setNotificationUrl(null));
        molliePaymentStub("tr_none1");

        assertThat(mollieFrom(noWebhook, "tr_none1").status()).isEqualTo(404);
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aPayPalTokenWithAnUnusableExpiresInAsksTheProviderForARetryWithoutAnUncaughtException() {
        WIREMOCK.stubFor(post(urlEqualTo("/v1/oauth2/token"))
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"access_token\":\"tok\",\"expires_in\":\"soon\"}")));

        Response response = paypalDelivery(
                PAYPAL_EVENT, paypalHeaders("https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1"));

        assertThat(response).isEqualTo(new Response(503, "cannot verify now, retry"));
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature")));
    }

    @Test
    void twoSpellingsOfASignatureHeaderAreTwoValuesAndRefusedNotSilentlyMerged() {
        ProcessInstance instance = waiting("order-4711");
        paypalVerification("SUCCESS");
        Map<String, List<String>> headers = new java.util.LinkedHashMap<>(
                paypalHeaders("https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1"));
        headers.put("paypal-transmission-sig", List.of("another-signature"));

        Response response = paypalDelivery(PAYPAL_EVENT, headers);

        assertThat(response.status()).isEqualTo(401);
        assertThat(activities(instance)).containsExactly("first");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/v1/notifications/verify-webhook-signature")));
    }

    @Test
    void aMolliePaymentWithoutAMetadataReferenceIsAcknowledgedAndLogsAWarnWithOnlyThePaymentId() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                io.github.kthoms.operaton.connector.payments.internal.MollieApi.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ProcessInstance instance = waiting("order-4711");
            WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_nometa1"))
                    .willReturn(aResponse()
                            .withStatus(200)
                            .withBody("{\"id\":\"tr_nometa1\",\"status\":\"paid\","
                                    + "\"description\":\"customer jane.doe@example.com\"}")));

            Response response = mollieDelivery("id=tr_nometa1");

            assertThat(response).isEqualTo(new Response(200, "ok"));
            assertThat(activities(instance)).containsExactly("first");
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .extracting(e -> e.getFormattedMessage())
                    .singleElement()
                    .satisfies(m -> assertThat(m).contains("tr_nometa1").doesNotContain("jane.doe"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aFailedAdyenCancellationIsNotReportedButLogsAWarnWithOnlyIdentifiers() throws Exception {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(io.github.kthoms.operaton.connector.payments.internal.AdyenApi.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ProcessInstance instance = waiting("order-4711");

            adyenDelivery(adyen(
                    "PSPCANCEL00001",
                    "853584712345678A",
                    "order-4711",
                    "9876",
                    "CANCELLATION",
                    false,
                    PaymentsTestSupport.ADYEN_HMAC));

            assertThat(activities(instance)).containsExactly("first");
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .extracting(e -> e.getFormattedMessage())
                    .singleElement()
                    .satisfies(m -> assertThat(m)
                            .contains("CANCELLATION", "PSPCANCEL00001", "853584712345678A", "order-4711")
                            .doesNotContain("9876"));
        } finally {
            logger.detachAppender(appender);
        }
    }
}
