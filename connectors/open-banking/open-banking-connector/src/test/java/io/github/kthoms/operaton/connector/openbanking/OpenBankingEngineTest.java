/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Round 1 on a real engine (H2): connectors and delegates run from BPMN against WireMock in the provider's response
 * shapes; the connections {@code gc} and {@code tink} are wired in operaton.cfg.xml.
 */
class OpenBankingEngineTest {

    // referencing the stubs here starts WireMock before the engine below is built
    private static final WireMockServer WM = WIREMOCK;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deployProcesses() {
        WM.resetAll();
        Stubs.gcToken();
        Stubs.tinkTokens();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("open-banking-test")
                .addClasspathResource("bpmn/consent-create-connector.bpmn")
                .addClasspathResource("bpmn/consent-create-tink-connector.bpmn")
                .addClasspathResource("bpmn/accounts-expired-connector.bpmn")
                .addClasspathResource("bpmn/balances-delegate.bpmn")
                .addClasspathResource("bpmn/transactions-delegate.bpmn")
                .addClasspathResource("bpmn/delegate-typo.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    private static ProcessInstance start(String key, Object... namesAndValues) {
        Map<String, Object> variables = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            variables.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private static Job job(ProcessInstance instance) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private static void runJob(ProcessInstance instance) {
        engine.getManagementService().executeJob(job(instance).getId());
    }

    private static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private static long reached(ProcessInstance instance, String activityId) {
        return engine.getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId(activityId)
                .finished()
                .count();
    }

    @Test
    void theConnectorCreatesTheConsentWithAReferenceDerivedFromTheJob() {
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        WM.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(201, Stubs.requisition(REQ, "CR", "ignored", List.of()))));

        ProcessInstance instance = start("consent-create-connector", "connection", "gc", "institution", INST);
        String reference = "operaton-" + instance.getId() + "-" + job(instance).getId() + "-askConsent-1";
        runJob(instance);

        assertThat(historic(instance, "consentId")).isEqualTo(REQ);
        assertThat(historic(instance, "consentLink"))
                .isEqualTo("https://ob.gocardless.com/psd2/start/" + REQ + "/" + INST);
        assertThat(historic(instance, "replayed")).isEqualTo(false);
        assertThat(WM.findAll(postRequestedFor(urlPathEqualTo("/api/v2/requisitions/"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getBodyAsString()).contains("\"reference\":\"" + reference + "\""));
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    @Test
    void theSameConnectorRunsAgainstTink() {
        WM.stubFor(post(urlPathEqualTo("/api/v1/user/create")).willReturn(json(200, "{\"user_id\":\"u\"}")));

        ProcessInstance instance = start(
                "consent-create-tink-connector",
                "connection",
                "tink",
                "institution",
                "de-demobank",
                "reference",
                "applicant-4711");
        runJob(instance);

        assertThat(historic(instance, "consentId")).isEqualTo("applicant-4711");
        assertThat((String) historic(instance, "consentLink"))
                .startsWith("https://link.tink.com/1.0/transactions/connect-accounts?");
    }

    @Test
    void anExpiredConsentIsABpmnErrorTheModelCatchesAndNoIncident() {
        Stubs.gcRequisition(REQ, "EX", "r", List.of(ACC));

        ProcessInstance instance = start("accounts-expired-connector", "consentId", REQ);
        runJob(instance);

        assertThat(reached(instance, "renewalNeeded")).isEqualTo(1);
        assertThat(reached(instance, "listed")).isZero();
        assertThat((String) historic(instance, "expiredMessage")).contains("has expired");
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
    }

    @Test
    void theDelegateWritesPrefixedVariablesAndNothingElse() {
        Stubs.gcRequisition(REQ, "LN", "r", List.of(ACC));
        WM.stubFor(
                get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/balances/")).willReturn(json(200, Stubs.GC_BALANCES)));

        ProcessInstance instance = start("balances-delegate", "connection", "gc", "consentId", REQ, "accountId", ACC);
        runJob(instance);

        assertThat(historic(instance, "balBookedBalance")).isEqualTo("1305.50");
        assertThat(historic(instance, "balAvailableBalance")).isEqualTo("1200.00");
        assertThat(historic(instance, "balCurrency")).isEqualTo("EUR");
        assertThat(historic(instance, "openBankingBookedBalance")).isNull();
    }

    @Test
    void aTextOverTheStringVariableLimitIsStoredAsAJsonObjectValueThatReadsBackTheSame() {
        Stubs.gcRequisition(REQ, "LN", "r", List.of(ACC));
        StringBuilder booked = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            booked.append(i == 0 ? "" : ",")
                    .append("{\"transactionId\":\"t")
                    .append(i)
                    .append("\",\"bookingDate\":\"2026-05-15\",\"transactionAmount\":{\"currency\":\"EUR\","
                            + "\"amount\":\"-1.00\"},\"creditorName\":\"Shop number ")
                    .append(i)
                    .append("\",\"remittanceInformationUnstructured\":\"Card payment ")
                    .append(i)
                    .append("\"}");
        }
        WM.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/transactions/"))
                .willReturn(json(200, "{\"transactions\":{\"booked\":[" + booked + "],\"pending\":[]}}")));

        ProcessInstance instance =
                start("transactions-delegate", "connection", "gc", "consentId", REQ, "accountId", ACC);
        runJob(instance);

        HistoricVariableInstance stored = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("openBankingTransactions")
                .singleResult();
        assertThat(stored.getTypeName()).isEqualTo("object");
        assertThat((String) stored.getValue()).contains("\"id\":\"t39\"").contains("Shop number 0");
        assertThat(historic(instance, "openBankingTransactionCount")).isEqualTo(40);
    }

    @Test
    void aMisspelledInputParameterFailsTheJobWithAnIncidentInsteadOfBeingIgnored() {
        ProcessInstance instance = start("delegate-typo", "consentId", REQ);
        Job job = job(instance);
        for (int i = 0; i < 3; i++) {
            try {
                engine.getManagementService().executeJob(job.getId());
            } catch (RuntimeException expected) {
                assertThat(expected.getMessage()).contains("unknown parameter(s) [consentID]");
            }
        }

        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isEqualTo(1);
        assertThat(WM.getAllServeEvents()).isEmpty();
    }

    @Test
    void theIdOfTheInstanceIsUsedInTheReferenceSoTwoInstancesNeverShareAConsent() {
        ProcessInstance one = start("consent-create-connector", "connection", "gc", "institution", INST);
        ProcessInstance two = start("consent-create-connector", "connection", "gc", "institution", INST);
        assertThat(job(one).getId()).isNotEqualTo(job(two).getId());
        assertThat(one.getId()).isNotEqualTo(two.getId());
    }
}
