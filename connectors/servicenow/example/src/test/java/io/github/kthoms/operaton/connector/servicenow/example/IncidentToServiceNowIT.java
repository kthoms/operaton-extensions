/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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
 * Runs the incident process end to end against PostgreSQL, with WireMock standing in for the
 * ServiceNow token endpoint and Table API (there is no ServiceNow image: the example is about calling
 * that REST API, so the API is the thing that is faked).
 */
@SpringBootTest
@Testcontainers
class IncidentToServiceNowIT {

    static final String TABLE = "/api/now/table/incident";
    static final String NEW = "46d44a23a9fe19810012d100cca80666";
    static final String EXISTING = "9de5069c5afe602b2ea0a04b66beb2c0";

    static final WireMockServer SERVICENOW = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVICENOW.start();
        Runtime.getRuntime().addShutdownHook(new Thread(SERVICENOW::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void servicenowProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.servicenow.instances.itsm.instance-url",
                () -> "http://localhost:" + SERVICENOW.port());
    }

    @Autowired
    IncidentService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetServiceNow() {
        SERVICENOW.resetAll();
        SERVICENOW.stubFor(post("/oauth_token.do")
                .willReturn(okJson("{\"access_token\":\"token-1\",\"token_type\":\"Bearer\",\"expires_in\":1799}")));
    }

    private static void stubNoOpenIncident() {
        SERVICENOW.stubFor(get(urlPathEqualTo(TABLE)).willReturn(okJson("{\"result\":[]}")));
    }

    @Test
    void aNewIncidentIsCreatedAssignedAndResolvedWithTheResolution() {
        stubNoOpenIncident();
        SERVICENOW.stubFor(post(urlPathEqualTo(TABLE))
                .willReturn(okJson("{\"result\":{\"sys_id\":\"" + NEW + "\",\"number\":\"INC0010043\"}}")
                        .withStatus(201)));
        SERVICENOW.stubFor(patch(urlPathEqualTo(TABLE + "/" + NEW))
                .willReturn(
                        okJson("{\"result\":{\"sys_id\":\"" + NEW + "\",\"number\":\"INC0010043\",\"state\":\"6\"}}")));

        String id = service.report(
                "INC-1", "Checkout is down", "SEV2", "2", "62826bf03710200044e0bfc8bcbe5df1", "Customers cannot pay");

        LoggedRequest search =
                SERVICENOW.findAll(getRequestedFor(urlPathEqualTo(TABLE))).get(0);
        assertThat(decoded(search.getUrl(), "sysparm_query"))
                .isEqualTo("active=true^correlation_id=INC-1^ORDERBYsys_id");
        assertThat(decoded(search.getUrl(), "sysparm_fields")).isEqualTo("sys_id,number");
        SERVICENOW.verify(postRequestedFor(urlPathEqualTo(TABLE))
                .withHeader("Authorization", equalTo("Bearer token-1"))
                .withRequestBody(equalToJson("""
                        {"short_description":"[SEV2] Checkout is down","description":"Customers cannot pay",
                         "urgency":"2","correlation_id":"INC-1"}
                        """)));
        SERVICENOW.verify(patchRequestedFor(urlPathEqualTo(TABLE + "/" + NEW))
                .withRequestBody(equalToJson("{\"assigned_to\":\"62826bf03710200044e0bfc8bcbe5df1\"}")));
        assertThat(runtimeService.getVariable(id, "incidentSysId")).isEqualTo(NEW);
        assertThat(runtimeService.getVariable(id, "incidentNumber")).isEqualTo("INC0010043");

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("resolve");
        taskService.complete(task.getId(), Map.of("resolution", "Rolled back release 4.2"));

        SERVICENOW.verify(patchRequestedFor(urlPathEqualTo(TABLE + "/" + NEW)).withRequestBody(equalToJson("""
                        {"state":"6","close_code":"Solved (Permanently)","close_notes":"Rolled back release 4.2"}
                        """)));
        assertThat(historyVariable(id, "incidentState")).isEqualTo("6");
        assertThat(endedActivities(id))
                .contains("incidentClosed")
                .doesNotContain("linkedToExisting", "incidentNotCreated");
    }

    @Test
    void anIncidentThatAlreadyHasAnOpenRecordOnlyGetsAWorkNote() {
        SERVICENOW.stubFor(get(urlPathEqualTo(TABLE))
                .willReturn(okJson("{\"result\":[{\"sys_id\":\"" + EXISTING + "\",\"number\":\"INC0010042\"}]}")));
        SERVICENOW.stubFor(patch(urlPathEqualTo(TABLE + "/" + EXISTING))
                .willReturn(okJson("{\"result\":{\"sys_id\":\"" + EXISTING + "\",\"number\":\"INC0010042\"}}")));

        String id =
                service.report("INC-2", "Checkout is down", "SEV2", "2", "62826bf03710200044e0bfc8bcbe5df1", "Again");

        SERVICENOW.verify(patchRequestedFor(urlPathEqualTo(TABLE + "/" + EXISTING))
                .withRequestBody(equalToJson("{\"work_notes\":\"Reported again: Checkout is down\"}")));
        SERVICENOW.verify(0, postRequestedFor(urlPathEqualTo(TABLE)));
        assertThat(taskService.createTaskQuery().processInstanceId(id).count()).isZero();
        assertThat(historyVariable(id, "existingNumber")).isEqualTo("INC0010042");
        assertThat(historyVariable(id, "noteStatus")).isEqualTo(200);
        assertThat(endedActivities(id)).contains("linkedToExisting").doesNotContain("incidentClosed");
    }

    @Test
    void anIncidentServiceNowRejectsEndsTheProcessAtTheErrorEvent() {
        stubNoOpenIncident();
        SERVICENOW.stubFor(
                post(urlPathEqualTo(TABLE))
                        .willReturn(
                                aResponse()
                                        .withStatus(403)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"error\":{\"message\":\"Operation Failed\",\"detail\":\"Operation against file"
                                                        + " 'incident' was aborted by Business Rule 'Freeze window'\"},\"status\":\"failure\"}")));

        String id =
                service.report("INC-3", "Checkout is down", "SEV2", "2", "62826bf03710200044e0bfc8bcbe5df1", "Down");

        assertThat(historyVariable(id, "createErrorCode")).isEqualTo("FORBIDDEN");
        assertThat((String) historyVariable(id, "createErrorMessage"))
                .isEqualTo("ServiceNow create incident (instance 'itsm') failed with HTTP 403");
        SERVICENOW.verify(0, patchRequestedFor(urlPathEqualTo(TABLE + "/" + NEW)));
        assertThat(endedActivities(id)).contains("incidentNotCreated").doesNotContain("assignOnCall", "incidentClosed");
    }

    @Test
    void anOutageIsNotModelledSoStartingTheIncidentFailsAndLeavesNoInstance() {
        stubNoOpenIncident();
        SERVICENOW.stubFor(post(urlPathEqualTo(TABLE)).willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> service.report("INC-4", "Checkout is down", "SEV2", "2", "62826bf0", "Down"))
                .hasStackTraceContaining("ServiceNow create incident (instance 'itsm') failed with HTTP 500");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("INC-4")
                        .count())
                .isZero();
    }

    @Test
    void anIncidentIdThatCouldChangeTheQueryIsRefusedBeforeAnyCall() {
        assertThatThrownBy(() -> service.report("INC-5^ORactive=true", "t", "SEV2", "2", "u", "d"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.report("INC-5", "t", "SEV2", "9", "u", "d"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(SERVICENOW.getAllServeEvents()).isEmpty();
    }

    private static String decoded(String url, String parameter) {
        for (String pair : url.substring(url.indexOf('?') + 1).split("&")) {
            if (pair.startsWith(parameter + "=")) {
                return URLDecoder.decode(pair.substring(parameter.length() + 1), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("no parameter " + parameter + " in " + url);
    }

    private Object historyVariable(String processInstanceId, String name) {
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
