/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.payments.PaymentsTestSupport.WIREMOCK;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * How a failed call ends inside a real embedded engine (ERR-1, TEST-4): an asynchronous task is run until its retries
 * are used up, and the incident names the operation, the connection and the HTTP status, never the provider's text;
 * the codes of the BPMN errors are caught by a boundary event.
 */
class EngineIncidentTest {

    private static final String DELEGATE = "io.github.kthoms.operaton.connector.payments.delegate.";
    private static final Map<String, String> CREATE = Map.of(
            "connection", "adyen",
            "reference", "order-4711",
            "amount", "10.00",
            "currency", "EUR",
            "returnUrl", PaymentsTestSupport.RETURN_URL);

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

    /** A service task with literal inputs, as a delegate or as a connector. */
    private static String task(
            String flavor, String delegate, String connectorId, Map<String, String> inputs, String attributes) {
        StringBuilder io = new StringBuilder("<extensionElements>");
        boolean connector = flavor.equals("connector");
        if (connector) {
            io.append("<operaton:connector>");
        }
        io.append("<operaton:inputOutput>");
        inputs.forEach((name, value) -> io.append("<operaton:inputParameter name=\"")
                .append(name)
                .append("\">")
                .append(value)
                .append("</operaton:inputParameter>"));
        io.append("</operaton:inputOutput>");
        if (connector) {
            io.append("<operaton:connectorId>")
                    .append(connectorId)
                    .append("</operaton:connectorId></operaton:connector>");
        }
        io.append("</extensionElements>");
        String clazz = connector ? "" : " operaton:class=\"" + DELEGATE + delegate + "\"";
        return "<serviceTask id=\"task\"" + clazz + " " + attributes + ">" + io + "</serviceTask>";
    }

    private static String boundaryProcess(String key, String task, String errorCode) {
        return """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="payments-test">
                  <process id="%s" isExecutable="true" operaton:historyTimeToLive="1">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="task"/>
                    %s
                    <boundaryEvent id="failed" attachedToRef="task"><errorEventDefinition errorRef="e1"/></boundaryEvent>
                    <sequenceFlow id="f2" sourceRef="task" targetRef="paid"/>
                    <sequenceFlow id="f3" sourceRef="failed" targetRef="lost"/>
                    <endEvent id="paid"/>
                    <endEvent id="lost"/>
                  </process>
                  <error id="e1" errorCode="%s"/>
                </definitions>
                """.formatted(key, task, errorCode);
    }

    private void deploy(String key, String xml) {
        engine.getRepositoryService()
                .createDeployment()
                .addString(key + ".bpmn", xml)
                .deploy();
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    // ---- incidents

    static Stream<Arguments> failures() {
        Stream.Builder<Arguments> all = Stream.builder();
        for (String flavor : new String[] {"delegate", "connector"}) {
            // status, provider requests per run of the job (a 5xx is retried once inside the call: max-retries is 1)
            for (int[] failure :
                    new int[][] {{400, 1}, {402, 1}, {404, 1}, {409, 1}, {422, 1}, {401, 1}, {403, 1}, {503, 2}, {0, 1}
                    }) {
                all.add(Arguments.of(flavor, failure[0], failure[1]));
            }
        }
        return all.build();
    }

    @ParameterizedTest(name = "{0}: HTTP {1}")
    @MethodSource("failures")
    void aFailedCallIsRetriedByTheJobAndEndsAsAnIncidentThatNamesOperationConnectionAndStatus(
            String flavor, int status, int requestsPerRun) throws Exception {
        PaymentsPlugin plugin;
        if (status == 0) {
            // connection refused: a loopback port nobody listens on
            PaymentsConfig refused = PaymentsTestSupport.adyen();
            refused.setTestBaseUrl("http://127.0.0.1:" + closedPort());
            plugin = new PaymentsPlugin();
            plugin.setConnections(Map.of("adyen", refused));
        } else {
            plugin = PaymentsTestSupport.plugin();
            WIREMOCK.stubFor(post(urlEqualTo("/v71/paymentLinks"))
                    .willReturn(aResponse()
                            .withStatus(status)
                            .withBody("{\"errorCode\":\"130\",\"message\":\"customer jane.doe@example.com\"}")));
        }
        engine = PaymentsTestSupport.engine(plugin);
        deploy(
                "failing",
                PaymentsTestSupport.process(
                        "failing",
                        task(flavor, "CreateDelegate", "payments-create", CREATE, "operaton:asyncBefore=\"true\"")));
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("failing");

        int runs = 0;
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        while (job.getRetries() > 0 && runs < 10) {
            runs++;
            try {
                engine.getManagementService().executeJob(job.getId());
                throw new AssertionError("the job must fail");
            } catch (AssertionError e) {
                throw e;
            } catch (RuntimeException expected) {
                // the failed job listener lowers the retries
            }
            job = engine.getManagementService()
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
        }

        assertThat(job.getRetries()).isZero();
        assertThat(runs).as("the engine's default of three retries").isEqualTo(3);
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentType()).isEqualTo("failedJob");
        assertThat(incident.getIncidentMessage())
                .contains("payments-create on connection 'adyen'")
                .doesNotContain("jane.doe")
                .doesNotContain(PaymentsTestSupport.ADYEN_KEY);
        if (status == 0) {
            assertThat(incident.getIncidentMessage()).contains("ConnectException");
        } else {
            assertThat(incident.getIncidentMessage()).contains("HTTP " + status);
            WIREMOCK.verify(runs * requestsPerRun, postRequestedFor(urlEqualTo("/v71/paymentLinks")));
        }
    }

    // ---- BPMN errors

    static Stream<Arguments> bpmnErrors() {
        Stream.Builder<Arguments> all = Stream.builder();
        for (String flavor : new String[] {"delegate", "connector"}) {
            all.add(Arguments.of(flavor, "PAYMENT_REJECTED"));
            all.add(Arguments.of(flavor, "PAYMENT_CANCELED"));
            all.add(Arguments.of(flavor, "PAYMENT_EXPIRED"));
        }
        return all.build();
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("bpmnErrors")
    void aSelectedOutcomeLeavesThroughTheBoundaryErrorEventOfItsCode(String flavor, String code) {
        engine = PaymentsTestSupport.engine(PaymentsTestSupport.plugin());
        Map<String, String> inputs = new LinkedHashMap<>();
        String task;
        switch (code) {
            case "PAYMENT_REJECTED" -> {
                WIREMOCK.stubFor(post(urlEqualTo("/v71/paymentLinks"))
                        .willReturn(aResponse().withStatus(402).withBody("{\"errorCode\":\"130\"}")));
                inputs.putAll(CREATE);
                inputs.put("bpmnErrorOn", code);
                task = task(flavor, "CreateDelegate", "payments-create", inputs, "");
            }
            default -> {
                String provider = code.equals("PAYMENT_CANCELED") ? "canceled" : "expired";
                WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_x"))
                        .willReturn(aResponse()
                                .withStatus(200)
                                .withBody("{\"id\":\"tr_x\",\"status\":\"" + provider + "\"}")));
                inputs.put("connection", "mollie");
                inputs.put("paymentId", "tr_x");
                inputs.put("bpmnErrorOn", code);
                task = task(flavor, "StatusDelegate", "payments-status", inputs, "");
            }
        }
        deploy("bpmn-error", boundaryProcess("bpmn-error", task, code));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("bpmn-error");

        assertThat(engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .list())
                .extracting(a -> a.getActivityId())
                .contains("lost")
                .doesNotContain("paid");
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"delegate", "connector"})
    void anOutcomeThatBpmnErrorOnDoesNotSelectIsNotCaughtByTheBoundaryEvent(String flavor) {
        engine = PaymentsTestSupport.engine(PaymentsTestSupport.plugin());
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_x"))
                .willReturn(aResponse().withStatus(200).withBody("{\"id\":\"tr_x\",\"status\":\"expired\"}")));
        Map<String, String> inputs =
                Map.of("connection", "mollie", "paymentId", "tr_x", "bpmnErrorOn", "PAYMENT_CANCELED");
        deploy(
                "unselected",
                boundaryProcess(
                        "unselected",
                        task(flavor, "StatusDelegate", "payments-status", inputs, ""),
                        "PAYMENT_EXPIRED"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("unselected");

        assertThat(engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .list())
                .extracting(a -> a.getActivityId())
                .contains("paid")
                .doesNotContain("lost");
    }
}
