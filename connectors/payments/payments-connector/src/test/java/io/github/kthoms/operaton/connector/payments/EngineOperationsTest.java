/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.payments.PaymentsTestSupport.WIREMOCK;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * Every operation (create, status, capture, cancel, refund) of every provider (Adyen, Mollie, PayPal) as a connector
 * and as a delegate on a real embedded engine, with the result variables asserted (TEST-5): the connector through its
 * output mapping, the delegate through {@code payment<Name>}.
 */
class EngineOperationsTest {

    private static final String DELEGATE = "io.github.kthoms.operaton.connector.payments.delegate.";

    /** One row of the table: what the process is given, what the provider answers, which results are expected. */
    private record Row(
            String provider,
            String operation,
            Map<String, String> inputs,
            Runnable stub,
            Map<String, String> expected) {}

    private ProcessEngine engine;

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
    }

    @AfterEach
    void close() {
        if (engine != null) {
            engine.close();
        }
    }

    private static Map<String, String> map(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static void json(com.github.tomakehurst.wiremock.client.MappingBuilder mapping, int status, String body) {
        WIREMOCK.stubFor(mapping.willReturn(aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body)));
    }

    private static void paypalToken() {
        json(
                post(urlEqualTo("/v1/oauth2/token")),
                200,
                "{\"access_token\":\"A21AAL-throwaway-token\",\"token_type\":\"Bearer\",\"expires_in\":32400}");
    }

    private static List<Row> table() {
        String order = "order-4711";
        Map<String, String> create = map(
                "reference", order, "amount", "10.00", "currency", "EUR", "returnUrl", PaymentsTestSupport.RETURN_URL);
        return List.of(
                // ---- Adyen
                new Row(
                        "adyen",
                        "create",
                        create,
                        () -> json(post(urlEqualTo("/v71/paymentLinks")), 201, """
                                {"id":"PL61C5A4FC22F8B0A4","url":"https://test.adyen.link/PL61C5A4FC22F8B0A4","status":"active",
                                 "reference":"order-4711","expiresAt":"2026-12-31T10:00:00Z"}"""),
                        map(
                                "provider", "adyen",
                                "reference", order,
                                "paymentId", "PL61C5A4FC22F8B0A4",
                                "checkoutUrl", "https://test.adyen.link/PL61C5A4FC22F8B0A4",
                                "status", "CREATED",
                                "expiresAt", "2026-12-31T10:00:00Z")),
                new Row(
                        "adyen",
                        "status",
                        map("paymentId", "PL1"),
                        () -> json(get(urlEqualTo("/v71/paymentLinks/PL1")), 200, """
                                {"id":"PL1","status":"paymentPending","reference":"order-4711",
                                 "amount":{"currency":"EUR","value":1050}}"""),
                        map(
                                "provider", "adyen",
                                "paymentId", "PL1",
                                "reference", order,
                                "status", "PENDING",
                                "providerStatus", "paymentPending",
                                "amount", "10.50",
                                "currency", "EUR")),
                new Row(
                        "adyen",
                        "capture",
                        map("paymentId", "853584712345678A", "amount", "10.00", "currency", "EUR"),
                        () -> json(
                                post(urlEqualTo("/v71/payments/853584712345678A/captures")),
                                201,
                                "{\"status\":\"received\",\"pspReference\":\"CAP0000000000001\"}"),
                        map(
                                "provider", "adyen",
                                "paymentId", "853584712345678A",
                                "captureId", "CAP0000000000001",
                                "status", "PENDING")),
                new Row(
                        "adyen",
                        "cancel",
                        map("paymentId", "853584712345678A"),
                        () -> json(
                                post(urlEqualTo("/v71/payments/853584712345678A/cancels")),
                                201,
                                "{\"status\":\"received\",\"pspReference\":\"CAN0000000000001\"}"),
                        map("provider", "adyen", "paymentId", "853584712345678A", "status", "PENDING")),
                new Row(
                        "adyen",
                        "refund",
                        map(
                                "paymentId",
                                "853584712345678A",
                                "reference",
                                "refund-1",
                                "amount",
                                "2.50",
                                "currency",
                                "EUR"),
                        () -> json(
                                post(urlEqualTo("/v71/payments/853584712345678A/refunds")),
                                201,
                                "{\"status\":\"received\",\"pspReference\":\"REF0000000000001\"}"),
                        map(
                                "provider", "adyen",
                                "paymentId", "853584712345678A",
                                "refundId", "REF0000000000001",
                                "status", "PENDING")),
                // ---- Mollie
                new Row(
                        "mollie",
                        "create",
                        create,
                        () -> json(post(urlEqualTo("/v2/payments")), 201, """
                                {"resource":"payment","id":"tr_7UhSN1zuXS","status":"open",
                                 "amount":{"value":"10.00","currency":"EUR"},"expiresAt":"2026-12-24T12:00:00+00:00",
                                 "_links":{"checkout":{"href":"https://www.mollie.com/checkout/select-method/7UhSN1zuXS","type":"text/html"}}}"""),
                        map(
                                "provider", "mollie",
                                "reference", order,
                                "paymentId", "tr_7UhSN1zuXS",
                                "checkoutUrl", "https://www.mollie.com/checkout/select-method/7UhSN1zuXS",
                                "status", "CREATED",
                                "expiresAt", "2026-12-24T12:00:00+00:00")),
                new Row(
                        "mollie",
                        "status",
                        map("paymentId", "tr_1"),
                        () -> json(get(urlEqualTo("/v2/payments/tr_1")), 200, """
                                {"id":"tr_1","status":"authorized","amount":{"value":"10.00","currency":"EUR"},
                                 "metadata":{"reference":"order-4711"}}"""),
                        map(
                                "provider", "mollie",
                                "paymentId", "tr_1",
                                "reference", order,
                                "status", "AUTHORIZED",
                                "providerStatus", "authorized",
                                "amount", "10.00",
                                "currency", "EUR")),
                new Row(
                        "mollie",
                        "capture",
                        map("paymentId", "tr_1"),
                        () -> json(
                                post(urlEqualTo("/v2/payments/tr_1/captures")),
                                201,
                                "{\"id\":\"cpt_1\",\"status\":\"succeeded\"}"),
                        map("provider", "mollie", "paymentId", "tr_1", "captureId", "cpt_1", "status", "PAID")),
                new Row(
                        "mollie",
                        "cancel",
                        map("paymentId", "tr_2"),
                        () -> json(
                                delete(urlEqualTo("/v2/payments/tr_2")),
                                200,
                                "{\"id\":\"tr_2\",\"status\":\"canceled\"}"),
                        map("provider", "mollie", "paymentId", "tr_2", "status", "CANCELED")),
                new Row(
                        "mollie",
                        "refund",
                        map("paymentId", "tr_1", "reference", "refund-1", "amount", "4.00", "currency", "EUR"),
                        () -> json(
                                post(urlEqualTo("/v2/payments/tr_1/refunds")),
                                201,
                                "{\"id\":\"re_1\",\"status\":\"queued\"}"),
                        map("provider", "mollie", "paymentId", "tr_1", "refundId", "re_1", "status", "PENDING")),
                // ---- PayPal
                new Row(
                        "paypal",
                        "create",
                        create,
                        () -> {
                            paypalToken();
                            json(post(urlEqualTo("/v2/checkout/orders")), 201, """
                                    {"id":"5O190127TN364715T","status":"PAYER_ACTION_REQUIRED","links":[
                                     {"href":"https://api.sandbox.paypal.com/v2/checkout/orders/5O190127TN364715T","rel":"self","method":"GET"},
                                     {"href":"https://www.sandbox.paypal.com/checkoutnow?token=5O190127TN364715T","rel":"payer-action","method":"GET"}]}""");
                        },
                        map(
                                "provider", "paypal",
                                "reference", order,
                                "paymentId", "5O190127TN364715T",
                                "checkoutUrl", "https://www.sandbox.paypal.com/checkoutnow?token=5O190127TN364715T",
                                "status", "CREATED")),
                new Row(
                        "paypal",
                        "status",
                        map("paymentId", "O1"),
                        () -> {
                            paypalToken();
                            json(get(urlEqualTo("/v2/checkout/orders/O1")), 200, """
                                    {"id":"O1","status":"CREATED","intent":"CAPTURE","purchase_units":[{"reference_id":"order-4711",
                                     "amount":{"currency_code":"EUR","value":"1.00"}}]}""");
                        },
                        map(
                                "provider", "paypal",
                                "paymentId", "O1",
                                "reference", order,
                                "status", "CREATED",
                                "amount", "1.00",
                                "currency", "EUR")),
                new Row(
                        "paypal",
                        "capture",
                        map("paymentId", "O2"),
                        () -> {
                            paypalToken();
                            json(
                                    get(urlEqualTo("/v2/checkout/orders/O2")),
                                    200,
                                    "{\"id\":\"O2\",\"status\":\"APPROVED\",\"intent\":\"CAPTURE\"}");
                            json(post(urlEqualTo("/v2/checkout/orders/O2/capture")), 201, """
                                    {"id":"O2","status":"COMPLETED","purchase_units":[{"payments":{"captures":[{"id":"CAP-9","status":"COMPLETED"}]}}]}""");
                        },
                        map("provider", "paypal", "paymentId", "O2", "captureId", "CAP-9", "status", "PAID")),
                new Row(
                        "paypal",
                        "cancel",
                        map("paymentId", "O4"),
                        () -> {
                            paypalToken();
                            json(get(urlEqualTo("/v2/checkout/orders/O4")), 200, """
                                    {"id":"O4","status":"COMPLETED","intent":"AUTHORIZE","purchase_units":[{"payments":{"authorizations":[{"id":"AUTH-2","status":"CREATED"}]}}]}""");
                            json(post(urlEqualTo("/v2/payments/authorizations/AUTH-2/void")), 204, "");
                        },
                        map("provider", "paypal", "paymentId", "O4", "status", "CANCELED")),
                new Row(
                        "paypal",
                        "refund",
                        map("paymentId", "O5", "reference", "refund-1", "amount", "3.00", "currency", "EUR"),
                        () -> {
                            paypalToken();
                            json(get(urlEqualTo("/v2/checkout/orders/O5")), 200, """
                                    {"id":"O5","status":"COMPLETED","intent":"CAPTURE","purchase_units":[{"payments":{"captures":[{"id":"CAP-5","status":"COMPLETED"}]}}]}""");
                            json(
                                    post(urlEqualTo("/v2/payments/captures/CAP-5/refund")),
                                    201,
                                    "{\"id\":\"REF-5\",\"status\":\"COMPLETED\"}");
                        },
                        map("provider", "paypal", "paymentId", "O5", "refundId", "REF-5", "status", "REFUNDED")));
    }

    static Stream<Arguments> cases() {
        Stream.Builder<Arguments> all = Stream.builder();
        for (Row row : table()) {
            all.add(Arguments.of(row.provider() + " " + row.operation() + " as connector", "connector", row));
            all.add(Arguments.of(row.provider() + " " + row.operation() + " as delegate", "delegate", row));
        }
        return all.build();
    }

    private static String capitalised(String operation) {
        return operation.substring(0, 1).toUpperCase(Locale.ROOT) + operation.substring(1);
    }

    private static String task(String flavor, Row row) {
        StringBuilder xml = new StringBuilder();
        boolean connector = flavor.equals("connector");
        if (connector) {
            xml.append("<serviceTask id=\"task\"><extensionElements><operaton:connector><operaton:inputOutput>");
        } else {
            xml.append("<serviceTask id=\"task\" operaton:class=\"")
                    .append(DELEGATE)
                    .append(capitalised(row.operation()))
                    .append("Delegate\"><extensionElements><operaton:inputOutput>");
        }
        xml.append("<operaton:inputParameter name=\"connection\">")
                .append(row.provider())
                .append("</operaton:inputParameter>");
        row.inputs()
                .forEach((name, value) -> xml.append("<operaton:inputParameter name=\"")
                        .append(name)
                        .append("\">")
                        .append(value)
                        .append("</operaton:inputParameter>"));
        if (connector) {
            // every result goes to the process variable <result>
            row.expected()
                    .keySet()
                    .forEach(name -> xml.append("<operaton:outputParameter name=\"")
                            .append(name)
                            .append("\">${")
                            .append(name)
                            .append("}</operaton:outputParameter>"));
            xml.append("</operaton:inputOutput><operaton:connectorId>payments-")
                    .append(row.operation())
                    .append("</operaton:connectorId></operaton:connector></extensionElements></serviceTask>");
        } else {
            xml.append("</operaton:inputOutput></extensionElements></serviceTask>");
        }
        return xml.toString();
    }

    /** The delegate stores {@code <prefix><Name>}, and the result {@code paymentId} as {@code <prefix>Id}. */
    private static String delegateVariable(String result) {
        String suffix = result.startsWith("payment") && result.length() > 7 ? result.substring(7) : result;
        return "payment" + suffix.substring(0, 1).toUpperCase(Locale.ROOT) + suffix.substring(1);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void everyOperationOfEveryProviderWritesItsResultsAsConnectorAndAsDelegate(String label, String flavor, Row row) {
        engine = PaymentsTestSupport.engine(PaymentsTestSupport.plugin());
        row.stub().run();
        engine.getRepositoryService()
                .createDeployment()
                .addString("op.bpmn", PaymentsTestSupport.process("op", task(flavor, row)))
                .deploy();

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("op");

        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .as(label + ": the process completes")
                .isEqualTo(1);
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (HistoricVariableInstance variable : engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list()) {
            variables.put(variable.getName(), variable.getValue());
        }
        Map<String, Object> actual = new LinkedHashMap<>();
        row.expected().forEach((result, value) -> {
            // a result that is also an input of the task (paymentId) is read from the same name
            actual.put(result, variables.get(flavor.equals("connector") ? result : delegateVariable(result)));
        });
        assertThat(actual).isEqualTo(new LinkedHashMap<String, Object>(row.expected()));
    }
}
