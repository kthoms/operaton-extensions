/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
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
 * Runs the complaint process end to end against PostgreSQL, with WireMock standing in for the Zendesk
 * Support API (the example is about calling that API, so the API is the thing that is faked). WireMock loads
 * the same mappings from {@code wiremock/mappings} that {@code compose.yaml} serves.
 */
@SpringBootTest
@Testcontainers
class ComplaintTicketIT {

    @RegisterExtension
    static final WireMockExtension ZENDESK = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().usingFilesUnderDirectory("wiremock"))
            .build();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @DynamicPropertySource
    static void zendeskProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.zendesk.instances.support.base-url",
                () -> "http://localhost:" + ZENDESK.getPort());
    }

    @Autowired
    ComplaintService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetZendesk() {
        ZENDESK.resetAll();
    }

    @Test
    void aNewComplaintGetsATicketThatIsAnsweredToTheCustomerAndSolvedWhenTheSolutionIsApproved() {
        String id = service.report(
                "C-1", "customer@example.test", "Casey Customer", "Parcel arrived damaged", "The box was crushed");

        ZENDESK.verify(getRequestedFor(urlPathEqualTo("/api/v2/search.json"))
                .withQueryParam("query", equalTo("type:ticket status<solved tags:\"complaint-c-1\""))
                .withQueryParam("per_page", equalTo("1"))
                .withHeader("Authorization", containing("Basic ")));
        ZENDESK.verify(postRequestedFor(urlEqualTo("/api/v2/tickets.json")).withRequestBody(equalToJson("""
                        {"ticket":{"subject":"Complaint C-1: Parcel arrived damaged",
                          "comment":{"body":"The box was crushed","public":true},
                          "requester":{"email":"customer@example.test","name":"Casey Customer"},
                          "priority":"normal","type":"incident","tags":["complaint","complaint-c-1"]}}
                        """)));
        assertThat(runtimeService.getVariable(id, "ticketId")).isEqualTo(35436L);
        assertThat(runtimeService.getVariable(id, "ticketUrl"))
                .isEqualTo("http://localhost:" + ZENDESK.getPort() + "/agent/tickets/35436");

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("approveSolution");
        taskService.complete(task.getId(), Map.of("approved", true, "solution", "We send a replacement today"));

        ZENDESK.verify(putRequestedFor(urlEqualTo("/api/v2/tickets/35436.json"))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"comment\":{\"body\":\"We send a replacement today\",\"public\":true}}}")));
        ZENDESK.verify(putRequestedFor(urlEqualTo("/api/v2/tickets/35436.json"))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"status\":\"solved\",\"additional_tags\":[\"solved-by-process\"]}}")));
        assertThat(historyVariable(id, "solutionCommentId")).isEqualTo(900L);
        assertThat(historyVariable(id, "zendeskStatus")).isEqualTo("solved");
        assertThat(endedActivities(id))
                .contains("complaintSolved")
                .doesNotContain("linkedToExisting", "ticketRejected", "ticketNotFound", "solutionRejected");
    }

    @Test
    void aSolutionThatIsNotApprovedAddsAnInternalNoteAndLeavesTheTicketOpen() {
        String id = service.report("C-2", "customer@example.test", "Casey Customer", "Late delivery", "Two weeks late");
        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();

        taskService.complete(task.getId(), Map.of("approved", false, "solution", "Coupon"));

        ZENDESK.verify(1, putRequestedFor(urlEqualTo("/api/v2/tickets/35436.json")));
        ZENDESK.verify(putRequestedFor(urlEqualTo("/api/v2/tickets/35436.json")).withRequestBody(equalToJson("""
                        {"ticket":{"comment":{"body":"The proposed solution was not approved; the ticket stays open.",
                          "public":false}}}
                        """)));
        assertThat(endedActivities(id)).contains("solutionRejected").doesNotContain("solveTicket", "complaintSolved");
    }

    @Test
    void aComplaintThatAlreadyHasAnOpenTicketOnlyGetsAnInternalNote() {
        String id = service.report("DUP-1", "customer@example.test", "Casey Customer", "Again damaged", "Second box");

        ZENDESK.verify(putRequestedFor(urlEqualTo("/api/v2/tickets/4321.json")).withRequestBody(equalToJson("""
                        {"ticket":{"comment":{"body":"The customer wrote again: Again damaged","public":false}}}
                        """)));
        ZENDESK.verify(0, postRequestedFor(urlEqualTo("/api/v2/tickets.json")));
        assertThat(taskService.createTaskQuery().processInstanceId(id).count()).isZero();
        assertThat(historyVariable(id, "existingTicketId")).isEqualTo(4321L);
        assertThat(historyVariable(id, "commentId")).isEqualTo(900L);
        assertThat(endedActivities(id)).contains("linkedToExisting").doesNotContain("complaintSolved");
    }

    @Test
    void aTicketThatNoLongerExistsEndsAtTheErrorEventWithTheErrorCode() {
        String id = service.report("GONE-1", "customer@example.test", "Casey Customer", "Gone", "Where is it");

        assertThat(historyVariable(id, "errorCode")).isEqualTo("ZENDESK_NOT_FOUND");
        assertThat((String) historyVariable(id, "errorMessage"))
                .isEqualTo("Zendesk instance 'support': PUT ticket comment 404 failed with HTTP 404"
                        + " (error: RecordNotFound)");
        assertThat(endedActivities(id)).contains("ticketNotFound").doesNotContain("linkedToExisting");
    }

    @Test
    void aTicketThatZendeskRejectsEndsAtTheErrorEventWithTheRejectedFields() {
        String id = service.report("C-3", "blocked@example.test", "Blocked Customer", "Hello", "Please help");

        assertThat(historyVariable(id, "errorCode")).isEqualTo("ZENDESK_UNPROCESSABLE");
        assertThat((String) historyVariable(id, "errorMessage"))
                .isEqualTo("Zendesk instance 'support': POST ticket failed with HTTP 422 (error: RecordInvalid)"
                        + " (rejected fields: requester)");
        assertThat(endedActivities(id)).contains("ticketRejected").doesNotContain("approveSolution");
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceBusinessKey("C-3")
                        .count())
                .isZero();
    }

    @Test
    void aZendeskOutageIsNotModelledSoStartingTheComplaintFailsAndLeavesNoInstance() {
        ZENDESK.stubFor(post("/api/v2/tickets.json")
                .atPriority(0)
                .willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> service.report("C-4", "customer@example.test", "Casey Customer", "Down", "Text"))
                .hasStackTraceContaining("Zendesk instance 'support': POST ticket failed with HTTP 503");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("C-4")
                        .count())
                .isZero();
    }

    @Test
    void aComplaintIdThatCouldChangeTheQueryIsRefusedBeforeAnyCall() {
        assertThatThrownBy(() -> service.report("C-5 OR tags:secret", "a@example.test", "A", "s", "t"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(ZENDESK.getAllServeEvents()).isEmpty();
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
