/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.history.HistoricVariableUpdate;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.VariableInstance;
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
                .addClasspathResource("bpmn/consent-create-delegate.bpmn")
                .addClasspathResource("bpmn/consent-renewal.bpmn")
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

    /**
     * The link (a credential for a short time) is in no runtime variable, no historic variable and no historic detail
     * of the instance, under any name.
     */
    private static void assertNotStored(ProcessInstance instance, String link) {
        assertThat(engine.getRuntimeService()
                        .createVariableInstanceQuery()
                        .processInstanceIdIn(instance.getId())
                        .list())
                .extracting(VariableInstance::getValue)
                .doesNotContain(link);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .list())
                .isNotEmpty()
                .allSatisfy(v -> assertThat(v.getName()).doesNotEndWith("Link"))
                .extracting(HistoricVariableInstance::getValue)
                .doesNotContain(link);
        assertThat(engine.getHistoryService()
                        .createHistoricDetailQuery()
                        .processInstanceId(instance.getId())
                        .variableUpdates()
                        .list())
                .isNotEmpty()
                .allSatisfy(
                        d -> assertThat(((HistoricVariableUpdate) d).getValue()).isNotEqualTo(link));
    }

    @Test
    void theDelegateSetsTheLinkTransientSoTheNextStepCanSendItButNothingStoresIt() {
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        Stubs.gcCreateRequisition("ignored");

        ProcessInstance instance = start("consent-create-delegate", "institution", INST);
        runJob(instance);

        String link = "https://ob.gocardless.com/psd2/start/" + REQ + "/" + INST;
        assertThat(LinkCapture.last()).isEqualTo(link);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "openBankingConsentId"))
                .isEqualTo(REQ);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "openBankingLink"))
                .isNull();
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .as("waits at the user task")
                .isEqualTo(1);
        assertNotStored(instance, link);
    }

    /**
     * The lost answer on a real engine: the provider creates the requisition and the connection dies before the
     * answer arrives, so the job fails and the engine rolls it back; the job's retry finds the requisition by the
     * reference derived from the same job and creates neither a second requisition nor a second agreement (the
     * agreement of the first attempt is the one of that requisition).
     */
    @Test
    void aJobWhoseAnswerWasLostIsRetriedByTheEngineAndCreatesExactlyOneRequisition() {
        Stubs.gcCreateAgreement();
        ProcessInstance instance = start("consent-create-connector", "connection", "gc", "institution", INST);
        Job job = job(instance);
        String reference = "operaton-" + instance.getId() + "-" + job.getId() + "-askConsent-1";
        WM.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("lost")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, "{\"count\":0,\"next\":null,\"previous\":null,\"results\":[]}")));
        WM.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("lost")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
                .willSetStateTo("created"));
        WM.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("lost")
                .whenScenarioStateIs("created")
                .willReturn(json(
                        200,
                        "{\"count\":1,\"next\":null,\"previous\":null,\"results\":["
                                + Stubs.requisition(REQ, "CR", reference, List.of()) + "]}")));

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("outcome is unknown");
        Job retried = job(instance);
        assertThat(retried.getId()).isEqualTo(job.getId());
        assertThat(retried.getRetries()).as("the engine counted the failure").isEqualTo(2);
        assertThat(historic(instance, "consentId")).as("rolled back").isNull();

        engine.getManagementService().executeJob(retried.getId());

        assertThat(historic(instance, "consentId")).isEqualTo(REQ);
        assertThat(historic(instance, "replayed")).isEqualTo(true);
        assertThat(reached(instance, "end")).isEqualTo(1);
        WM.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
        WM.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/")));
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
    }

    /**
     * The documented orphan: the requisition POST fails before the provider created it, so the job's retry finds no
     * requisition and creates a new agreement and a requisition; the first agreement stays unused (one consent, two
     * agreements).
     */
    @Test
    void aJobWhoseRequisitionWasNotCreatedIsRetriedAndLeavesOneUnusedAgreement() {
        Stubs.gcCreateAgreement();
        Stubs.gcEmptyRequisitionList();
        WM.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("refused")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(400, "{\"summary\":\"Invalid\",\"detail\":\"x\",\"status_code\":400}"))
                .willSetStateTo("accepted"));
        WM.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("refused")
                .whenScenarioStateIs("accepted")
                .willReturn(json(201, Stubs.requisition(REQ, "CR", "derived", List.of()))));
        ProcessInstance instance = start("consent-create-connector", "connection", "gc", "institution", INST);
        Job job = job(instance);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("HTTP 400");
        engine.getManagementService().executeJob(job(instance).getId());

        assertThat(historic(instance, "consentId")).isEqualTo(REQ);
        assertThat(historic(instance, "replayed")).isEqualTo(false);
        WM.verify(2, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
        WM.verify(2, postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/")));
    }

    /**
     * The issue's renewal before expiry: the expiry result drives a timer ({@code <timeDate>${renewalDueAt}}), whose
     * job is due at exactly that instant; when it fires, the renewal creates a new consent linked to the old one and
     * passes the new link on without storing it.
     */
    @Test
    void theExpiryDrivesATimerAndTheTimerTheRenewal() {
        // accepted 80 days ago for 90 days: the consent expires in 10 days, the renewal is due in 3
        Instant accepted = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(80, ChronoUnit.DAYS);
        Instant expiresAt = accepted.plus(90, ChronoUnit.DAYS);
        Instant renewalDueAt = expiresAt.minus(7, ChronoUnit.DAYS);
        Stubs.gcRequisition(REQ, "LN", "r", List.of(ACC));
        Stubs.gcAgreement(accepted.toString(), 90);
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        String renewed = "99999999-9999-4999-8999-999999999999";
        WM.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(201, Stubs.requisition(renewed, "CR", "renewal", List.of()))));

        ProcessInstance instance = start("consent-renewal", "consentId", REQ);
        runJob(instance);

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "renewalDueAt"))
                .isEqualTo(renewalDueAt.toString());
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "expiresAt"))
                .isEqualTo(expiresAt.toString());
        Job timer = job(instance);
        assertThat(timer.getDuedate()).isEqualTo(Date.from(renewalDueAt));
        WM.verify(0, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));

        engine.getManagementService().executeJob(timer.getId());
        runJob(instance);

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "consentId"))
                .isEqualTo(renewed);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "previousConsentId"))
                .isEqualTo(REQ);
        String link = "https://ob.gocardless.com/psd2/start/" + renewed + "/" + INST;
        assertThat(LinkCapture.last()).isEqualTo(link);
        assertNotStored(instance, link);
        WM.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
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
        String link = "https://ob.gocardless.com/psd2/start/" + REQ + "/" + INST;
        assertThat(LinkCapture.last()).as("passed on in the transaction").isEqualTo(link);
        assertNotStored(instance, link);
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
        assertThat(LinkCapture.last())
                .startsWith("https://link.tink.com/1.0/transactions/connect-accounts?")
                .contains("authorization_code=link-code-1");
        assertNotStored(instance, LinkCapture.last());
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
