/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Every operation runs on the engine twice, from BPMN: as its connector (the connector id resolves through the
 * Connect SPI and the output mapping reads the result) and as its delegate class (the {@code openBanking<Name>}
 * variable is written). Parameterized over {@link OpenBankingAction#values()}, so a new operation without a row, a
 * provider registration or a delegate class fails here.
 */
class EveryOperationEngineTest {

    // referencing the stubs here starts WireMock before the engine below is built
    private static final WireMockServer WM = WIREMOCK;

    private static final String NEW_REQ = "99999999-9999-4999-8999-999999999999";

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    /** Input parameters, the result read back, and its expected value, per operation (GoCardless connection). */
    private record Row(Map<String, String> inputs, String result, Object expected) {}

    private static final Map<OpenBankingAction, Row> ROWS = new EnumMap<>(OpenBankingAction.class);

    static {
        ROWS.put(OpenBankingAction.INSTITUTIONS_LIST, new Row(Map.of("country", "DE"), "institutionCount", 1));
        ROWS.put(
                OpenBankingAction.CONSENT_CREATE,
                new Row(
                        inputs("institution", INST, "redirect", "https://app.example.com/consent/done"),
                        "consentId",
                        NEW_REQ));
        ROWS.put(OpenBankingAction.CONSENT_STATUS, new Row(Map.of("consentId", REQ), "status", "LINKED"));
        ROWS.put(OpenBankingAction.ACCOUNTS_LIST, new Row(Map.of("consentId", REQ), "accountIds", ACC));
        ROWS.put(
                OpenBankingAction.BALANCES_READ,
                new Row(inputs("consentId", REQ, "accountId", ACC), "bookedBalance", "1305.50"));
        ROWS.put(
                OpenBankingAction.TRANSACTIONS_READ,
                new Row(inputs("consentId", REQ, "accountId", ACC), "transactionCount", 3));
        ROWS.put(OpenBankingAction.CONSENT_EXPIRY, new Row(Map.of("consentId", REQ), "expired", false));
        ROWS.put(OpenBankingAction.CONSENT_RENEW, new Row(Map.of("consentId", REQ), "previousConsentId", REQ));
    }

    private static Map<String, String> inputs(String... namesAndValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            map.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        return map;
    }

    @BeforeEach
    void stubTheProvider() {
        WM.resetAll();
        Stubs.gcToken();
        WM.stubFor(get(urlPathEqualTo("/api/v2/institutions/"))
                .withQueryParam("country", equalTo("DE"))
                .willReturn(
                        json(200, "[{\"id\":\"" + INST + "\",\"name\":\"Sandbox Finance\",\"bic\":\"SFIN0000\"}]")));
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        Stubs.gcAgreement(Instant.now().minus(10, ChronoUnit.DAYS).toString(), 90);
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        WM.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(201, Stubs.requisition(NEW_REQ, "CR", "derived", List.of()))));
        WM.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/"))
                .willReturn(json(
                        200,
                        "{\"id\":\"" + ACC + "\",\"iban\":\"DE89370400440532013000\",\"institution_id\":\"" + INST
                                + "\",\"status\":\"READY\",\"owner_name\":\"Jane Doe\"}")));
        WM.stubFor(
                get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/balances/")).willReturn(json(200, Stubs.GC_BALANCES)));
        WM.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/transactions/"))
                .willReturn(json(200, Stubs.GC_TRANSACTIONS)));
    }

    @Test
    void everyOperationHasARow() {
        assertThat(ROWS.keySet()).containsExactlyInAnyOrder(OpenBankingAction.values());
    }

    @ParameterizedTest
    @EnumSource(OpenBankingAction.class)
    void theConnectorRunsFromBpmnAndItsResultIsMapped(OpenBankingAction action) {
        Row row = ROWS.get(action);
        String body = "<operaton:connector><operaton:inputOutput>" + inputParameters(row)
                + "<operaton:outputParameter name=\"out\">${" + row.result() + "}</operaton:outputParameter>"
                + "</operaton:inputOutput><operaton:connectorId>" + action.id() + "</operaton:connectorId>"
                + "</operaton:connector>";
        ProcessInstance instance = run("connector", "", body);

        assertThat(historic(instance, "out")).isEqualTo(row.expected());
    }

    @ParameterizedTest
    @EnumSource(OpenBankingAction.class)
    void theDelegateRunsFromBpmnAndWritesItsPrefixedResult(OpenBankingAction action) {
        Row row = ROWS.get(action);
        String body = "<operaton:inputOutput>" + inputParameters(row) + "</operaton:inputOutput>";
        ProcessInstance instance = run("delegate", " operaton:class=\"" + delegateClass(action) + "\"", body);

        String variable = "openBanking" + Character.toUpperCase(row.result().charAt(0))
                + row.result().substring(1);
        assertThat(historic(instance, variable)).isEqualTo(row.expected());
        assertThat(historic(instance, "openBankingProvider")).isEqualTo("gocardless");
    }

    /** {@code CONSENT_CREATE} is {@code delegate.ConsentCreateDelegate}. */
    private static String delegateClass(OpenBankingAction action) {
        String camel = java.util.Arrays.stream(action.name().split("_"))
                .map(part -> part.charAt(0) + part.substring(1).toLowerCase(Locale.ROOT))
                .collect(Collectors.joining());
        return "io.github.kthoms.operaton.connector.openbanking.delegate." + camel + "Delegate";
    }

    private static String inputParameters(Row row) {
        StringBuilder xml = new StringBuilder();
        row.inputs()
                .forEach((name, value) -> xml.append("<operaton:inputParameter name=\"")
                        .append(name)
                        .append("\">")
                        .append(value)
                        .append("</operaton:inputParameter>"));
        return xml.toString();
    }

    private static ProcessInstance run(String kind, String taskAttributes, String extensionElements) {
        String key = "every-operation-" + kind;
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                + " xmlns:operaton=\"http://operaton.org/schema/1.0/bpmn\" id=\"d\""
                + " targetNamespace=\"http://operaton.org/extensions/open-banking/test\">"
                + "<bpmn:process id=\"" + key + "\" isExecutable=\"true\" operaton:historyTimeToLive=\"P1D\">"
                + "<bpmn:startEvent id=\"start\"/>"
                + "<bpmn:serviceTask id=\"call\" operaton:asyncBefore=\"true\"" + taskAttributes + ">"
                + "<bpmn:extensionElements>" + extensionElements + "</bpmn:extensionElements></bpmn:serviceTask>"
                + "<bpmn:endEvent id=\"end\"/>"
                + "<bpmn:sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"call\"/>"
                + "<bpmn:sequenceFlow id=\"f2\" sourceRef=\"call\" targetRef=\"end\"/>"
                + "</bpmn:process></bpmn:definitions>";
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .addString(key + ".bpmn", xml)
                .deploy();
        engine.manageDeployment(deployment);
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey(key);
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().executeJob(job.getId());
        assertThat(engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("end")
                        .finished()
                        .count())
                .as("the process ran through")
                .isEqualTo(1);
        return instance;
    }

    private static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        assertThat(value).as("variable " + variable).isNotNull();
        return value.getValue();
    }
}
