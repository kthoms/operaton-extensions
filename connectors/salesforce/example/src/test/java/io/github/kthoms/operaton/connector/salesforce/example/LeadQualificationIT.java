/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import io.github.kthoms.operaton.connector.salesforce.example.LeadService.WebForm;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the lead qualification end to end against PostgreSQL, with WireMock (random port) standing
 * in for Salesforce: the OAuth token endpoint and the REST API. There is no Salesforce emulator
 * image, so the stubs follow the REST API Developer Guide (sObject upsert, create, update, query and
 * the error array: https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/).
 */
@SpringBootTest
@Testcontainers
class LeadQualificationIT {

    static final String DATA = "/services/data/v62.0";
    static final String LEAD = "00Q5g00000LdAdaAAB";
    static final String OPPORTUNITY = "0065g00000OpAdaAAB";
    static final String OPPORTUNITY_BY_FORM = DATA + "/sobjects/Opportunity/Web_Form_Id__c/WF-2026-0042";
    static final WireMockServer SALESFORCE = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SALESFORCE.start();
        Runtime.getRuntime().addShutdownHook(new Thread(SALESFORCE::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void salesforce(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.salesforce.orgs.crm.";
        registry.add(prefix + "login-url", () -> "http://localhost:" + SALESFORCE.port());
        registry.add(prefix + "client-id", () -> "it-consumer-key");
        registry.add(prefix + "client-secret", () -> "it-consumer-secret");
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
    }

    @Autowired
    LeadService leads;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    static final WebForm ADA = new WebForm(
            "WF-2026-0042",
            "Ada",
            "Lovelace",
            "ada@example.com",
            "Analytical Engines Ltd",
            120,
            "Difference Engine",
            250_000);

    @BeforeEach
    void stubSalesforce() {
        SALESFORCE.resetAll();
        SALESFORCE.stubFor(
                post("/services/oauth2/token")
                        .willReturn(
                                json(
                                        200,
                                        "{\"access_token\":\"00D5g000004AbCd!AQ0AQit-token\",\"instance_url\":\"http://localhost:"
                                                + SALESFORCE.port()
                                                + "\",\"id\":\"https://login.salesforce.com/id/00D5g000004AbCdEAK/0055g00000ItUsrAAB\","
                                                + "\"token_type\":\"Bearer\",\"issued_at\":\"1767268800000\",\"signature\":\"c2ln\",\"scope\":\"api\"}")));
        SALESFORCE.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/WF-2026-0042"))
                .willReturn(json(201, "{\"id\":\"" + LEAD + "\",\"success\":true,\"errors\":[],\"created\":true}")));
        SALESFORCE.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/" + LEAD))
                .willReturn(aResponse().withStatus(204)));
        SALESFORCE.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(200, "{\"totalSize\":0,\"done\":true,\"records\":[]}")));
        SALESFORCE.stubFor(patch(urlEqualTo(OPPORTUNITY_BY_FORM))
                .willReturn(
                        json(201, "{\"id\":\"" + OPPORTUNITY + "\",\"success\":true,\"errors\":[],\"created\":true}")));
    }

    @Test
    void aQualifiedLeadBecomesAnOpportunity() {
        String id = leads.submit(ADA);

        qualify(id, true);

        assertThat(endedActivities(id))
                .contains(
                        "upsertLead",
                        "qualifyLead",
                        "findOpenOpportunities",
                        "createOpportunity",
                        "markLeadQualified",
                        "leadQualified");
        SALESFORCE.verify(patchRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/WF-2026-0042"))
                .withHeader("Authorization", equalTo("Bearer 00D5g000004AbCd!AQ0AQit-token"))
                .withRequestBody(
                        equalToJson("{\"FirstName\":\"Ada\",\"LastName\":\"Lovelace\",\"Email\":\"ada@example.com\","
                                + "\"Company\":\"Analytical Engines Ltd\",\"NumberOfEmployees\":120,\"LeadSource\":\"Web\","
                                + "\"Status\":\"Open - Not Contacted\"}")));
        assertThat(sentQuery())
                .isEqualTo(
                        "SELECT Id, Name FROM Opportunity WHERE Web_Form_Id__c = 'WF-2026-0042' AND IsClosed = false");
        SALESFORCE.verify(
                patchRequestedFor(urlEqualTo(OPPORTUNITY_BY_FORM))
                        .withRequestBody(
                                equalToJson(
                                        "{\"Name\":\"Analytical Engines Ltd - Difference Engine\",\"StageName\":\"Qualification\","
                                                + "\"CloseDate\":\"${json-unit.any-string}\",\"Amount\":250000,\"LeadSource\":\"Web\"}")));
        SALESFORCE.verify(0, postRequestedFor(urlPathEqualTo(DATA + "/sobjects/Opportunity/")));
        SALESFORCE.verify(patchRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/" + LEAD))
                .withRequestBody(equalToJson("{\"Status\":\"Qualified\"}")));
        assertThat(variable(id, "leadId")).isEqualTo(LEAD);
        assertThat(variable(id, "leadCreated")).isEqualTo(true);
        assertThat(variable(id, "opportunityId")).isEqualTo(OPPORTUNITY);
    }

    @Test
    void anAlreadyOpenOpportunityIsNotCreatedTwice() {
        SALESFORCE.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .atPriority(1)
                .willReturn(json(
                        200,
                        "{\"totalSize\":1,\"done\":true,\"records\":[{\"attributes\":{\"type\":\"Opportunity\",\"url\":\""
                                + DATA + "/sobjects/Opportunity/" + OPPORTUNITY + "\"},\"Id\":\"" + OPPORTUNITY
                                + "\",\"Name\":\"Analytical Engines Ltd - Difference Engine\"}]}")));

        String id = leads.submit(ADA);
        qualify(id, true);

        assertThat(endedActivities(id))
                .contains("markLeadQualified", "leadQualified")
                .doesNotContain("createOpportunity");
        // a Spin JSON variable (${S(recordsJson)}): no string-variable-limit
        assertThat(variable(id, "openOpportunitiesJson"))
                .hasToString(
                        "[{\"Id\":\"" + OPPORTUNITY + "\",\"Name\":\"Analytical Engines Ltd - Difference Engine\"}]");
        SALESFORCE.verify(0, patchRequestedFor(urlEqualTo(OPPORTUNITY_BY_FORM)));
    }

    @Test
    void aFormResubmittedAfterItsOpportunityClosedUpdatesThatOpportunity() {
        // the open-opportunity query excludes the closed one; the upsert by the form id finds it (HTTP 200,
        // created false) instead of a create failing with DUPLICATE_VALUE on the unique Web_Form_Id__c
        SALESFORCE.stubFor(patch(urlEqualTo(OPPORTUNITY_BY_FORM))
                .atPriority(1)
                .willReturn(json(
                        200, "{\"id\":\"" + OPPORTUNITY + "\",\"success\":true,\"errors\":[],\"created\":false}")));

        String id = leads.submit(ADA);
        qualify(id, true);

        assertThat(endedActivities(id)).contains("createOpportunity", "markLeadQualified", "leadQualified");
        assertThat(variable(id, "opportunityId")).isEqualTo(OPPORTUNITY);
        SALESFORCE.verify(1, patchRequestedFor(urlEqualTo(OPPORTUNITY_BY_FORM)));
    }

    @Test
    void anUnqualifiedLeadIsClosedWithoutAnOpportunity() {
        String id = leads.submit(ADA);
        qualify(id, false);

        assertThat(endedActivities(id))
                .contains("disqualifyLead", "leadDisqualified")
                .doesNotContain("findOpenOpportunities");
        SALESFORCE.verify(patchRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/" + LEAD))
                .withRequestBody(equalToJson("{\"Status\":\"Closed - Not Converted\"}")));
        SALESFORCE.verify(0, getRequestedFor(urlPathEqualTo(DATA + "/query")));
    }

    @Test
    void aDuplicateRuleEndsTheProcessThroughTheBpmnError() {
        SALESFORCE.stubFor(
                patch(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/WF-2026-0042"))
                        .atPriority(1)
                        .willReturn(
                                json(
                                        400,
                                        "[{\"message\":\"Use one of these records?\",\"errorCode\":\"DUPLICATES_DETECTED\",\"fields\":[],"
                                                + "\"duplicateResult\":{\"allowSave\":false,\"duplicateRule\":\"Standard_Lead_Duplicate_Rule\"}}]")));

        String id = leads.submit(ADA);

        assertThat(endedActivities(id))
                .contains("duplicateLead", "duplicateRejected")
                .doesNotContain("qualifyLead");
        assertThat(taskService.createTaskQuery().processInstanceId(id).count()).isZero();
    }

    @Test
    void aValidationErrorFailsLoudlyWithoutLeakingTheMessage() {
        SALESFORCE.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/WF-2026-0042"))
                .atPriority(1)
                .willReturn(json(
                        400,
                        "[{\"message\":\"Email: invalid email address: ada@example.com\",\"errorCode\":\"INVALID_EMAIL_ADDRESS\","
                                + "\"fields\":[\"Email\"]}]")));

        long before = runtimeService.createProcessInstanceQuery().count();

        assertThatThrownBy(() -> leads.submit(ADA))
                .hasStackTraceContaining("HTTP 400 (INVALID_EMAIL_ADDRESS on [Email])")
                .satisfies(e -> assertThat(String.valueOf(e.getMessage())).doesNotContain("ada@example.com"));
        assertThat(runtimeService.createProcessInstanceQuery().count())
                .as("the failed start is rolled back")
                .isEqualTo(before);
    }

    @Test
    void anExpiredSessionIsRenewedOnce() {
        SALESFORCE.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/WF-2026-0042"))
                .inScenario("session")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .atPriority(1)
                .willReturn(json(
                        401, "[{\"message\":\"Session expired or invalid\",\"errorCode\":\"INVALID_SESSION_ID\"}]"))
                .willSetStateTo("renewed"));

        String id = leads.submit(ADA);

        assertThat(variable(id, "leadId")).isEqualTo(LEAD);
        SALESFORCE.verify(2, patchRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/WF-2026-0042")));
    }

    private void qualify(String processInstanceId, boolean qualified) {
        Task task = taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey("qualifyLead")
                .taskCandidateUser("alice")
                .singleResult();
        assertThat(task).as("the qualification task for alice").isNotNull();
        taskService.claim(task.getId(), "alice");
        taskService.complete(task.getId(), Map.of("qualified", qualified));
    }

    private String sentQuery() {
        String url = SALESFORCE
                .findAll(getRequestedFor(urlPathEqualTo(DATA + "/query")))
                .get(0)
                .getUrl();
        return URLDecoder.decode(url.substring(url.indexOf("q=") + 2), StandardCharsets.UTF_8);
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json;charset=UTF-8")
                .withBody(body);
    }

    private Object variable(String processInstanceId, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private List<String> endedActivities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
