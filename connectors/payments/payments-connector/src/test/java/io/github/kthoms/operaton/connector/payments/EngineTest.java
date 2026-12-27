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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.payments.internal.Params;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The connectors and the delegates inside a real embedded engine: input mapping, result variables, BPMN errors,
 * incidents, the confirmed-but-unreadable case (ERR-9) and the string-variable-limit.
 */
class EngineTest {

    private static final String DELEGATE = "io.github.kthoms.operaton.connector.payments.delegate.";
    private static final List<String> CREATE_IN =
            List.of("connection", "reference", "amount", "currency", "returnUrl", "description");
    private static final Map<String, Object> ORDER = Map.of(
            "connection",
            "adyen",
            "reference",
            "order-4711",
            "amount",
            "10.00",
            "currency",
            "EUR",
            "returnUrl",
            PaymentsTestSupport.RETURN_URL,
            "description",
            "Order 4711");

    private ProcessEngine engine;

    private static String trace(Throwable e) {
        java.io.StringWriter out = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }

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

    private void start(boolean spin, int limit) {
        PaymentsPlugin plugin = PaymentsTestSupport.plugin();
        plugin.setStringVariableLimit(limit);
        engine = spin ? PaymentsTestSupport.engineWithSpin(plugin) : PaymentsTestSupport.engine(plugin);
    }

    private void deploy(String key, String task) {
        engine.getRepositoryService()
                .createDeployment()
                .addString(key + ".bpmn", PaymentsTestSupport.process(key, task))
                .deploy();
    }

    private ProcessInstance run(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private static void adyenLink() {
        WIREMOCK.stubFor(post(urlEqualTo("/v71/paymentLinks"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":\"PL1\",\"url\":\"https://test.adyen.link/PL1\",\"status\":\"active\"}")));
    }

    @Test
    void theConnectorMapsInputsToTheCallAndResultsToOutputParameters() {
        start(false, 2000);
        adyenLink();
        String task = PaymentsTestSupport.connectorTask(
                "payments-create", CREATE_IN, List.of("paymentId", "checkoutUrl", "status"));
        deploy("connector-create", task);

        ProcessInstance instance = run("connector-create", ORDER);

        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        var history = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(history)
                .filteredOn(v -> v.getName().equals("paymentId"))
                .extracting(v -> v.getValue())
                .containsExactly("PL1");
        assertThat(history)
                .filteredOn(v -> v.getName().equals("status"))
                .extracting(v -> v.getValue())
                .containsExactly("CREATED");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v71/paymentLinks")));
    }

    @Test
    void theDelegateWritesPrefixedResultVariablesAndTheDefaultPrefixIsPayment() {
        start(false, 2000);
        adyenLink();
        deploy(
                "delegate-create",
                PaymentsTestSupport.delegateTask(
                        DELEGATE + "CreateDelegate", CREATE_IN, "operaton:asyncAfter=\"true\""));

        ProcessInstance instance = run("delegate-create", ORDER);

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentId"))
                .isEqualTo("PL1");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentCheckoutUrl"))
                .isEqualTo("https://test.adyen.link/PL1");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentStatus"))
                .isEqualTo("CREATED");
    }

    @Test
    void theResultPrefixRenamesEveryResultVariable() {
        start(false, 2000);
        adyenLink();
        List<String> inputs = new java.util.ArrayList<>(CREATE_IN);
        inputs.add("resultPrefix");
        deploy(
                "delegate-prefix",
                PaymentsTestSupport.delegateTask(DELEGATE + "CreateDelegate", inputs, "operaton:asyncAfter=\"true\""));
        Map<String, Object> variables = new java.util.LinkedHashMap<>(ORDER);
        variables.put("resultPrefix", "link");

        ProcessInstance instance = run("delegate-prefix", variables);

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "linkId"))
                .isEqualTo("PL1");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentId"))
                .isNull();
    }

    private static final List<String> DELEGATES =
            List.of("CreateDelegate", "StatusDelegate", "CaptureDelegate", "CancelDelegate", "RefundDelegate");

    /** A delegate task whose only input is the literal {@code TOPSECRET-VALUE} under {@code name}. */
    private static String literalInputTask(String delegate, String name) {
        return "<serviceTask id=\"task\" operaton:class=\"" + DELEGATE + delegate
                + "\"><extensionElements><operaton:inputOutput><operaton:inputParameter name=\"" + name
                + "\">TOPSECRET-VALUE</operaton:inputParameter></operaton:inputOutput></extensionElements></serviceTask>";
    }

    @Test
    void everyCredentialOrEndpointNameOfTheForbiddenSetFailsEveryDelegateNamingTheVariableAndNeverItsValue() {
        start(false, 2000);
        adyenLink();
        // the set itself drives the test, in the form it is stored (lower case) and in upper case
        Set<String> forbidden = Params.forbiddenNames();
        assertThat(forbidden).hasSizeGreaterThanOrEqualTo(15).contains("token", "apikey", "authorization");
        java.util.List<String> failures = new java.util.ArrayList<>();
        int run = 0;
        for (String delegate : DELEGATES) {
            for (String name : forbidden) {
                for (String spelling : List.of(
                        name,
                        name.toUpperCase(java.util.Locale.ROOT),
                        name.substring(0, 2) + "_" + name.substring(2),
                        name.substring(0, 2) + "-" + name.substring(2),
                        name.substring(0, 2) + "." + name.substring(2))) {
                    String key = "forbidden-" + run++;
                    deploy(key, literalInputTask(delegate, spelling));
                    try {
                        run(key, Map.of());
                        failures.add(delegate + " accepted '" + spelling + "'");
                    } catch (RuntimeException e) {
                        String trace = trace(e);
                        if (!trace.contains("'" + spelling + "'") || trace.contains("TOPSECRET-VALUE")) {
                            failures.add(delegate + ": the message for '" + spelling
                                    + "' does not name the variable or shows its value");
                        }
                    }
                }
            }
        }
        assertThat(failures).isEmpty();
        assertThat(run).isEqualTo(DELEGATES.size() * forbidden.size() * 5);
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aConnectorWithATokenInputFailsNamingTheVariableAndNeverItsValue() {
        start(false, 2000);
        adyenLink();
        String task = "<serviceTask id=\"task\"><extensionElements><operaton:connector><operaton:inputOutput>"
                + "<operaton:inputParameter name=\"token\">TOPSECRET-VALUE</operaton:inputParameter>"
                + "</operaton:inputOutput><operaton:connectorId>payments-create</operaton:connectorId>"
                + "</operaton:connector></extensionElements></serviceTask>";
        deploy("connector-token", task);

        assertThatThrownBy(() -> run("connector-token", Map.of()))
                .hasStackTraceContaining("unknown parameter(s) [token]")
                .satisfies(e -> assertThat(trace(e)).doesNotContain("TOPSECRET-VALUE"));
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"token", "apiKey", "Password", "clientSecret", "url", "baseUrl", "authorization"})
    void aCredentialOrEndpointNamedLocalVariableFailsTheTaskNamingTheVariableAndNeverItsValue(String name) {
        start(false, 2000);
        adyenLink();
        List<String> inputs = new java.util.ArrayList<>(CREATE_IN);
        inputs.add(name);
        deploy("delegate-forbidden", PaymentsTestSupport.delegateTask(DELEGATE + "CreateDelegate", inputs, ""));
        Map<String, Object> variables = new java.util.LinkedHashMap<>(ORDER);
        variables.put(name, "TOPSECRET-VALUE");

        assertThatThrownBy(() -> run("delegate-forbidden", variables))
                .hasStackTraceContaining("'" + name + "'")
                .satisfies(e -> assertThat(trace(e)).doesNotContain("TOPSECRET-VALUE"));
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aLocalVariableOutsideTheOperationsParametersIsLeftAlone() {
        start(false, 2000);
        adyenLink();
        List<String> inputs = new java.util.ArrayList<>(CREATE_IN);
        inputs.add("loopCounter");
        deploy(
                "delegate-extra",
                PaymentsTestSupport.delegateTask(DELEGATE + "CreateDelegate", inputs, "operaton:asyncAfter=\"true\""));
        Map<String, Object> variables = new java.util.LinkedHashMap<>(ORDER);
        variables.put("loopCounter", 3);

        ProcessInstance instance = run("delegate-extra", variables);

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentId"))
                .isEqualTo("PL1");
    }

    @Test
    void aRejectionFailsTheTaskWithoutAnyProviderText() {
        start(false, 2000);
        WIREMOCK.stubFor(post(urlEqualTo("/v71/paymentLinks"))
                .willReturn(aResponse()
                        .withStatus(422)
                        .withBody("{\"errorCode\":\"130\",\"message\":\"customer jane.doe@example.com\"}")));
        deploy("delegate-rejected", PaymentsTestSupport.delegateTask(DELEGATE + "CreateDelegate", CREATE_IN, ""));

        assertThatThrownBy(() -> run("delegate-rejected", ORDER))
                .hasStackTraceContaining("HTTP 422")
                .satisfies(e -> assertThat(trace(e)).doesNotContain("jane.doe"));
    }

    private static String statusProcess(String errorOn) {
        return """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="payments-test">
                  <process id="await-status" isExecutable="true" operaton:historyTimeToLive="1">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="task"/>
                    <serviceTask id="task" operaton:class="%sStatusDelegate">
                      <extensionElements><operaton:inputOutput>
                        <operaton:inputParameter name="connection">mollie</operaton:inputParameter>
                        <operaton:inputParameter name="paymentId">${paymentId}</operaton:inputParameter>
                        <operaton:inputParameter name="bpmnErrorOn">%s</operaton:inputParameter>
                      </operaton:inputOutput></extensionElements>
                    </serviceTask>
                    <boundaryEvent id="failed" attachedToRef="task"><errorEventDefinition errorRef="e1"/></boundaryEvent>
                    <sequenceFlow id="f2" sourceRef="task" targetRef="paid"/>
                    <sequenceFlow id="f3" sourceRef="failed" targetRef="lost"/>
                    <endEvent id="paid"/>
                    <endEvent id="lost"/>
                  </process>
                  <error id="e1" errorCode="PAYMENT_FAILED"/>
                </definitions>
                """.formatted(DELEGATE, errorOn);
    }

    @Test
    void aFailedPaymentSelectedByBpmnErrorOnIsCaughtByTheBoundaryErrorEventWithItsCode() {
        start(false, 2000);
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_8"))
                .willReturn(aResponse().withStatus(200).withBody("{\"id\":\"tr_8\",\"status\":\"failed\"}")));
        WIREMOCK.stubFor(get(urlEqualTo("/v2/payments/tr_1"))
                .willReturn(aResponse().withStatus(200).withBody("{\"id\":\"tr_1\",\"status\":\"paid\"}")));
        engine.getRepositoryService()
                .createDeployment()
                .addString("s.bpmn", statusProcess("PAYMENT_FAILED,PAYMENT_EXPIRED"))
                .deploy();

        ProcessInstance failed = run("await-status", Map.of("paymentId", "tr_8"));
        ProcessInstance paid = run("await-status", Map.of("paymentId", "tr_1"));

        assertThat(endedAt(failed)).isEqualTo("lost");
        assertThat(endedAt(paid)).isEqualTo("paid");
    }

    private String endedAt(ProcessInstance instance) {
        return engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(a -> a.getActivityId())
                .filter(id -> id.equals("paid") || id.equals("lost"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aMissingPluginFailsTheCallWithAnExplanation() {
        engine = PaymentsTestSupport.engine();
        deploy("no-plugin", PaymentsTestSupport.delegateTask(DELEGATE + "CreateDelegate", CREATE_IN, ""));

        assertThatThrownBy(() -> run("no-plugin", ORDER)).hasStackTraceContaining("PaymentsPlugin");
    }

    // ---- ERR-9

    @Test
    void aConfirmedCreationWithAnUnreadableAnswerCompletesTheJobAndLeavesTheResultVariablesUnset() {
        start(false, 2000);
        WIREMOCK.stubFor(post(urlEqualTo("/v71/paymentLinks"))
                .willReturn(aResponse().withStatus(201).withBody("<html>created</html>")));
        deploy(
                "delegate-unreadable",
                PaymentsTestSupport.delegateTask(
                        DELEGATE + "CreateDelegate", CREATE_IN, "operaton:asyncAfter=\"true\""));

        ProcessInstance instance = run("delegate-unreadable", ORDER);

        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentId"))
                .isNull();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentStatus"))
                .isNull();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentReference"))
                .isEqualTo("order-4711");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v71/paymentLinks")));
    }

    @Test
    void aConnectorWhoseOutputMappingReadsResultsOfAnUnreadableConfirmationCompletesWithBothNull() {
        start(false, 2000);
        WIREMOCK.stubFor(post(urlEqualTo("/v71/paymentLinks"))
                .willReturn(aResponse().withStatus(201).withBody("<html>created</html>")));
        // a synchronous connector: the process ends in the start call, the output mapping has run
        deploy(
                "connector-unreadable",
                PaymentsTestSupport.connectorTask("payments-create", CREATE_IN, List.of("paymentId", "checkoutUrl")));

        ProcessInstance instance = run("connector-unreadable", ORDER);

        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
        var history = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(history)
                .filteredOn(v -> v.getName().equals("paymentId") || v.getName().equals("checkoutUrl"))
                .as("the output mapping ran and stored null for both")
                .hasSize(2)
                .allSatisfy(v -> assertThat(v.getValue()).isNull());
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v71/paymentLinks")));
    }

    // ---- string-variable-limit (boundary at and one over, real Spin)

    @ParameterizedTest
    @ValueSource(ints = {27, 26})
    void aResultAtTheLimitIsAStringAndOneCharacterOverIsAJsonObjectValueThatReadsBackAsTheSameString(int limit) {
        start(true, limit);
        adyenLink();
        deploy(
                "delegate-limit",
                PaymentsTestSupport.delegateTask(
                        DELEGATE + "CreateDelegate", CREATE_IN, "operaton:asyncAfter=\"true\""));
        String url = "https://test.adyen.link/PL1";
        assertThat(url).hasSize(27);

        ProcessInstance instance = run("delegate-limit", ORDER);

        TypedValue typed = engine.getRuntimeService().getVariableTyped(instance.getId(), "paymentCheckoutUrl", false);
        if (limit == 27) {
            assertThat(typed.getType().getName()).isEqualTo("string");
        } else {
            assertThat(typed).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) typed).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentCheckoutUrl"))
                .isEqualTo(url);
    }

    @Test
    void anEngineWithoutSpinRefusesAnOperationWhoseResultMayNeedTheSerializerBeforeTheProviderIsCalled() {
        start(false, 300);
        adyenLink();
        deploy("delegate-nospin", PaymentsTestSupport.delegateTask(DELEGATE + "CreateDelegate", CREATE_IN, ""));

        assertThatThrownBy(() -> run("delegate-nospin", ORDER))
                .hasStackTraceContaining("string-variable-limit is only 300");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    private static String asyncConnector(String connectorId, List<String> inputs, List<String> outputs) {
        return PaymentsTestSupport.connectorTask(connectorId, inputs, outputs)
                .replace("<serviceTask id=\"task\">", "<serviceTask id=\"task\" operaton:asyncAfter=\"true\">");
    }

    @Test
    void aConnectorResultAtTheLimitIsStored() {
        start(true, 27);
        adyenLink();
        deploy(
                "connector-limit",
                asyncConnector("payments-create", CREATE_IN, List.of("paymentId", "checkoutUrl", "status")));
        String url = "https://test.adyen.link/PL1";
        assertThat(url).hasSize(27);

        ProcessInstance instance = run("connector-limit", ORDER);

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "checkoutUrl"))
                .isEqualTo(url);
    }

    @Test
    void aConnectorResultOneCharacterOverTheLimitIsNotStoredAndTheConfirmedCreationIsNotRepeated() {
        start(true, 26);
        adyenLink();
        // the other results are stored; the output mapping of the one that is over the limit finds nothing to read
        deploy("connector-over", asyncConnector("payments-create", CREATE_IN, List.of("paymentId", "status")));
        deploy("connector-over-mapped", asyncConnector("payments-create", CREATE_IN, List.of("checkoutUrl")));

        ProcessInstance instance = run("connector-over", ORDER);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "paymentId"))
                .isEqualTo("PL1");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "status"))
                .isEqualTo("CREATED");
        // the result over the limit is null for the output mapping: the job completes, nothing is repeated
        ProcessInstance mapped = run("connector-over-mapped", ORDER);
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
        assertThat(engine.getRuntimeService().getVariable(mapped.getId(), "checkoutUrl"))
                .isNull();

        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/v71/paymentLinks")));
    }

    @Test
    void aConnectorReadWhoseResultIsOverTheLimitFailsLoudlyAndNamesTheResultNotItsValue() {
        start(true, 30);
        String reference = "order-reference-of-more-than-30-characters";
        WIREMOCK.stubFor(get(urlEqualTo("/v71/paymentLinks/PL1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":\"PL1\",\"status\":\"active\",\"reference\":\"" + reference + "\"}")));
        deploy(
                "connector-status-limit",
                asyncConnector("payments-status", List.of("connection", "paymentId"), List.of("reference")));

        assertThatThrownBy(() -> run("connector-status-limit", Map.of("connection", "adyen", "paymentId", "PL1")))
                .hasStackTraceContaining("the result 'reference' has " + reference.length() + " characters")
                .satisfies(e -> assertThat(trace(e)).doesNotContain(reference));
    }
}
