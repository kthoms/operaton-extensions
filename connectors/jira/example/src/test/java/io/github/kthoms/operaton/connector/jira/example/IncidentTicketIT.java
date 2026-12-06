/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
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
 * Runs the incident process end to end against PostgreSQL, with WireMock standing in for the Jira
 * Cloud REST API v3 (the example is about calling that API, so the API is the thing that is faked).
 */
@SpringBootTest
@Testcontainers
class IncidentTicketIT {

    static final WireMockServer JIRA = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        JIRA.start();
        Runtime.getRuntime().addShutdownHook(new Thread(JIRA::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void jiraProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.jira.instances.ops.base-url", () -> "http://localhost:" + JIRA.port());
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
    void resetJira() {
        JIRA.resetAll();
    }

    private static void stubNoOpenTicket() {
        JIRA.stubFor(post("/rest/api/3/search/jql").willReturn(okJson("{\"issues\":[],\"isLast\":true}")));
    }

    @Test
    void aNewIncidentGetsATicketThatIsAssignedAndClosedWithTheResolution() {
        stubNoOpenTicket();
        JIRA.stubFor(post("/rest/api/3/issue")
                .willReturn(okJson("{\"id\":\"10043\",\"key\":\"OPS-43\",\"self\":\"x\"}")
                        .withStatus(201)));
        JIRA.stubFor(
                put("/rest/api/3/issue/OPS-43/assignee").willReturn(aResponse().withStatus(204)));
        JIRA.stubFor(get("/rest/api/3/issue/OPS-43/transitions")
                .willReturn(okJson(
                        "{\"transitions\":[{\"id\":\"21\",\"name\":\"In Progress\",\"to\":{\"name\":\"In Progress\"}},"
                                + "{\"id\":\"31\",\"name\":\"Done\",\"to\":{\"name\":\"Done\"}}]}")));
        JIRA.stubFor(post("/rest/api/3/issue/OPS-43/transitions")
                .willReturn(aResponse().withStatus(204)));

        String id = service.report(
                "INC-1", "Checkout is down", "SEV2", "High", "acc-oncall", "Customers cannot pay\nStarted at 10:02");

        JIRA.verify(postRequestedFor(urlEqualTo("/rest/api/3/search/jql"))
                .withHeader("Authorization", containing("Basic "))
                .withRequestBody(equalToJson("""
                        {"jql":"project = OPS AND labels = \\"incident-INC-1\\" AND statusCategory != Done",
                         "maxResults":1,"fields":["summary","status","issuetype","priority","assignee","updated"]}
                        """)));
        JIRA.verify(postRequestedFor(urlEqualTo("/rest/api/3/issue")).withRequestBody(equalToJson("""
                        {"fields":{"project":{"key":"OPS"},"issuetype":{"name":"Bug"},
                          "summary":"[SEV2] Checkout is down",
                          "description":{"type":"doc","version":1,"content":[{"type":"paragraph","content":[
                            {"type":"text","text":"Customers cannot pay"},{"type":"hardBreak"},
                            {"type":"text","text":"Started at 10:02"}]}]},
                          "priority":{"name":"High"},"labels":["incident-INC-1"]}}
                        """)));
        JIRA.verify(putRequestedFor(urlEqualTo("/rest/api/3/issue/OPS-43/assignee"))
                .withRequestBody(equalToJson("{\"accountId\":\"acc-oncall\"}")));
        assertThat(runtimeService.getVariable(id, "ticketKey")).isEqualTo("OPS-43");
        assertThat(runtimeService.getVariable(id, "ticketUrl"))
                .isEqualTo("http://localhost:" + JIRA.port() + "/browse/OPS-43");
        assertThat(runtimeService.getVariable(id, "jiraAssigned")).isEqualTo(true);

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("resolve");
        taskService.complete(task.getId(), Map.of("resolution", "Rolled back release 4.2"));

        JIRA.verify(postRequestedFor(urlEqualTo("/rest/api/3/issue/OPS-43/transitions"))
                .withRequestBody(equalToJson("""
                        {"transition":{"id":"31"},
                         "update":{"comment":[{"add":{"body":{"type":"doc","version":1,"content":[{"type":"paragraph","content":[
                           {"type":"text","text":"Resolved in the incident process: Rolled back release 4.2"}]}]}}}]}}
                        """)));
        assertThat(historyVariable(id, "ticketStatus")).isEqualTo("Done");
        assertThat(endedActivities(id))
                .contains("incidentClosed")
                .doesNotContain("linkedToExisting", "ticketNotCreated");
    }

    @Test
    void anIncidentThatAlreadyHasAnOpenTicketOnlyCommentsOnIt() {
        JIRA.stubFor(
                post("/rest/api/3/search/jql")
                        .willReturn(
                                okJson(
                                        "{\"issues\":[{\"id\":\"10042\",\"key\":\"OPS-42\",\"fields\":{\"summary\":\"[SEV2] Checkout is down\","
                                                + "\"status\":{\"name\":\"In Progress\"},\"issuetype\":{\"name\":\"Bug\"}}}],\"isLast\":true}")));
        JIRA.stubFor(post("/rest/api/3/issue/OPS-42/comment")
                .willReturn(okJson("{\"id\":\"70001\",\"created\":\"2026-12-05T08:00:00.000+0000\"}")
                        .withStatus(201)));

        String id = service.report("INC-2", "Checkout is down", "SEV2", "High", "acc-oncall", "Again");

        JIRA.verify(
                postRequestedFor(urlEqualTo("/rest/api/3/issue/OPS-42/comment")).withRequestBody(equalToJson("""
                        {"body":{"type":"doc","version":1,"content":[{"type":"paragraph","content":[
                          {"type":"text","text":"Reported again: Checkout is down"}]}]}}
                        """)));
        JIRA.verify(0, postRequestedFor(urlEqualTo("/rest/api/3/issue")));
        assertThat(taskService.createTaskQuery().processInstanceId(id).count()).isZero();
        assertThat(historyVariable(id, "existingKey")).isEqualTo("OPS-42");
        assertThat(historyVariable(id, "commentId")).isEqualTo("70001");
        assertThat(endedActivities(id)).contains("linkedToExisting").doesNotContain("incidentClosed");
    }

    @Test
    void aTicketJiraRejectsEndsTheProcessAtTheErrorEventWithTheRejectedFields() {
        stubNoOpenTicket();
        JIRA.stubFor(
                post("/rest/api/3/issue")
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"errorMessages\":[],\"errors\":{\"priority\":\"Priority name 'Urgent' is not valid\"}}")));

        String id = service.report("INC-3", "Checkout is down", "SEV2", "Urgent", "acc-oncall", "Down");

        assertThat(historyVariable(id, "ticketErrorCode")).isEqualTo("JIRA_BAD_REQUEST");
        assertThat((String) historyVariable(id, "ticketErrorMessage"))
                .isEqualTo("Jira instance 'ops': POST issue failed with HTTP 400 (rejected fields: priority)");
        JIRA.verify(0, putRequestedFor(urlEqualTo("/rest/api/3/issue/OPS-43/assignee")));
        assertThat(endedActivities(id)).contains("ticketNotCreated").doesNotContain("assignOnCall", "incidentClosed");
    }

    @Test
    void aJiraOutageIsNotModelledSoStartingTheIncidentFailsAndLeavesNoInstance() {
        stubNoOpenTicket();
        JIRA.stubFor(post("/rest/api/3/issue").willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> service.report("INC-4", "Checkout is down", "SEV2", "High", "acc-oncall", "Down"))
                .hasStackTraceContaining("Jira instance 'ops': POST issue failed with HTTP 503");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("INC-4")
                        .count())
                .isZero();
    }

    @Test
    void anIncidentIdThatCouldChangeTheQueryIsRefusedBeforeAnyCall() {
        assertThatThrownBy(() -> service.report("INC\" OR project = SECRET", "t", "SEV2", "High", "acc", "d"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(JIRA.getAllServeEvents()).isEmpty();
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
