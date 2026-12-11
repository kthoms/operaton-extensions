/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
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
import com.github.tomakehurst.wiremock.stubbing.Scenario;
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
 * Runs the escalation process end to end against PostgreSQL, with WireMock standing in for the Notion API
 * (there is no Notion image: the example is about calling that REST API, so the API is the thing that is
 * faked, with the request and answer shapes of the Notion reference).
 */
@SpringBootTest
@Testcontainers
class EscalationToNotionIT {

    static final String DATABASE = "d9824bdc-8445-4327-be8b-5b47500af6ce";
    static final String QUERY = "/v1/databases/" + DATABASE + "/query";
    static final String PAGE = "59833787-2cf9-4fdf-8782-e53db20768a5";
    static final String EXISTING = "0e3a9b1c-1f0f-4c0e-8f33-0c7e0b3b7a11";
    static final String BLOCK = "b55c9c91-384d-452b-81db-d1ef79372b75";

    static final WireMockServer NOTION = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        NOTION.start();
        Runtime.getRuntime().addShutdownHook(new Thread(NOTION::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void notionProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.notion.workspaces.support.base-url",
                () -> "http://localhost:" + NOTION.port());
    }

    @Autowired
    EscalationService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetNotion() {
        NOTION.resetAll();
    }

    private static String page(String id, String title) {
        return "{\"object\":\"page\",\"id\":\"" + id + "\",\"archived\":false,\"url\":\"https://www.notion.so/"
                + id.replace("-", "") + "\",\"properties\":{\"Name\":{\"id\":\"title\",\"type\":\"title\","
                + "\"title\":[{\"type\":\"text\",\"text\":{\"content\":\"" + title + "\"},\"plain_text\":\"" + title
                + "\"}]}}}";
    }

    private static String list(String... pages) {
        return "{\"object\":\"list\",\"results\":[" + String.join(",", pages)
                + "],\"next_cursor\":null,\"has_more\":false}";
    }

    private static void stubNoExistingPage() {
        NOTION.stubFor(post(urlPathEqualTo(QUERY)).willReturn(okJson(list())));
    }

    @Test
    void aNewEscalationGetsAPageThatIsMarkedDoneAndGetsTheResolution() {
        stubNoExistingPage();
        NOTION.stubFor(post(urlPathEqualTo("/v1/pages")).willReturn(okJson(page(PAGE, "Checkout is down"))));
        NOTION.stubFor(patch(urlPathEqualTo("/v1/pages/" + PAGE)).willReturn(okJson(page(PAGE, "Checkout is down"))));
        NOTION.stubFor(patch(urlPathEqualTo("/v1/blocks/" + PAGE + "/children"))
                .willReturn(okJson("{\"object\":\"list\",\"results\":[{\"object\":\"block\",\"id\":\"" + BLOCK
                        + "\",\"type\":\"paragraph\"}],\"next_cursor\":null,\"has_more\":false}")));

        String id = service.escalate("INC-1", "Checkout is down", "High", "Customers cannot pay");

        NOTION.verify(
                postRequestedFor(urlPathEqualTo(QUERY))
                        .withRequestBody(
                                equalToJson(
                                        "{\"filter\":{\"property\":\"Ticket\",\"rich_text\":{\"equals\":\"INC-1\"}},\"page_size\":1}")));
        NOTION.verify(postRequestedFor(urlPathEqualTo("/v1/pages"))
                .withHeader("Authorization", equalTo("Bearer secret_demo_token"))
                .withHeader("Notion-Version", equalTo("2022-06-28"))
                .withRequestBody(equalToJson("{\"parent\":{\"database_id\":\"" + DATABASE + "\"},\"properties\":{"
                        + "\"Name\":{\"title\":[{\"type\":\"text\",\"text\":{\"content\":\"Checkout is down\"}}]},"
                        + "\"Ticket\":{\"rich_text\":[{\"type\":\"text\",\"text\":{\"content\":\"INC-1\"}}]},"
                        + "\"Severity\":{\"select\":{\"name\":\"High\"}}},\"children\":[{\"object\":\"block\","
                        + "\"type\":\"paragraph\",\"paragraph\":{\"rich_text\":[{\"type\":\"text\","
                        + "\"text\":{\"content\":\"Customers cannot pay\"}}]}}]}")));
        assertThat(runtimeService.getVariable(id, "pageId")).isEqualTo(PAGE);
        assertThat(runtimeService.getVariable(id, "pageUrl"))
                .isEqualTo("https://www.notion.so/" + PAGE.replace("-", ""));
        assertThat(runtimeService.getVariable(id, "pageCreated")).isEqualTo(true);

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("resolve");
        taskService.complete(task.getId(), Map.of("resolution", "Rolled back release 4.2"));

        NOTION.verify(patchRequestedFor(urlPathEqualTo("/v1/pages/" + PAGE))
                .withRequestBody(equalToJson("{\"properties\":{\"Status\":{\"status\":{\"name\":\"Done\"}}}}")));
        NOTION.verify(patchRequestedFor(urlPathEqualTo("/v1/blocks/" + PAGE + "/children"))
                .withRequestBody(equalToJson("{\"children\":[{\"object\":\"block\",\"type\":\"paragraph\","
                        + "\"paragraph\":{\"rich_text\":[{\"type\":\"text\","
                        + "\"text\":{\"content\":\"Resolution: Rolled back release 4.2\"}}]}}]}")));
        assertThat(historyVariable(id, "doneOk")).isEqualTo(true);
        assertThat(historyVariable(id, "resolutionBlockId")).isEqualTo(BLOCK);
        assertThat(endedActivities(id)).contains("escalationClosed").doesNotContain("pageNotCreated");
    }

    @Test
    void anEscalationThatHasAPageAlreadyReusesItInsteadOfCreatingASecondOne() {
        NOTION.stubFor(post(urlPathEqualTo(QUERY)).willReturn(okJson(list(page(EXISTING, "Checkout is down")))));

        String id = service.escalate("INC-2", "Checkout is down", "High", "Again");

        NOTION.verify(0, postRequestedFor(urlPathEqualTo("/v1/pages")));
        assertThat(runtimeService.getVariable(id, "pageId")).isEqualTo(EXISTING);
        assertThat(runtimeService.getVariable(id, "pageCreated")).isEqualTo(false);
        assertThat(taskService.createTaskQuery().processInstanceId(id).count()).isEqualTo(1);
    }

    @Test
    void aPageNotionRejectsEndsTheProcessAtTheErrorEvent() {
        stubNoExistingPage();
        NOTION.stubFor(post(urlPathEqualTo("/v1/pages"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"object\":\"error\",\"status\":400,\"code\":\"validation_error\","
                                + "\"message\":\"Severity is expected to be select. Customer Jane Doe\","
                                + "\"request_id\":\"2c8fb5d1-6f6c-4a53-a0c5-2b1a4a1d3a57\"}")));

        String id = service.escalate("INC-3", "Checkout is down", "High", "Down");

        assertThat(historyVariable(id, "createErrorCode")).isEqualTo("VALIDATION_ERROR");
        assertThat((String) historyVariable(id, "createErrorMessage"))
                .isEqualTo("Notion createPage in database " + DATABASE
                        + " (workspace 'support') failed with HTTP 400 (validation_error)");
        assertThat(endedActivities(id)).contains("pageNotCreated").doesNotContain("markDone", "escalationClosed");
    }

    @Test
    void aRateLimitedCreateWaitsForRetryAfterAndThenSucceeds() {
        stubNoExistingPage();
        NOTION.stubFor(post(urlPathEqualTo("/v1/pages"))
                .inScenario("rate")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"object\":\"error\",\"status\":429,\"code\":\"rate_limited\","
                                + "\"message\":\"You have been rate limited.\"}"))
                .willSetStateTo("open"));
        NOTION.stubFor(post(urlPathEqualTo("/v1/pages"))
                .inScenario("rate")
                .whenScenarioStateIs("open")
                .willReturn(okJson(page(PAGE, "Checkout is down"))));

        String id = service.escalate("INC-4", "Checkout is down", "High", "Down");

        assertThat(runtimeService.getVariable(id, "pageId")).isEqualTo(PAGE);
        NOTION.verify(2, postRequestedFor(urlPathEqualTo("/v1/pages")));
    }

    @Test
    void anOutageIsNotModelledSoStartingTheEscalationFailsAndLeavesNoInstanceAndNoSecondCreateCall() {
        stubNoExistingPage();
        NOTION.stubFor(post(urlPathEqualTo("/v1/pages")).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> service.escalate("INC-5", "Checkout is down", "High", "Down"))
                .hasStackTraceContaining(
                        "Notion createPage in database " + DATABASE + " (workspace 'support') failed with HTTP 503");

        // a create that failed with a server error is not repeated by the connector: the page may exist
        NOTION.verify(1, postRequestedFor(urlPathEqualTo("/v1/pages")));
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("INC-5")
                        .count())
                .isZero();
    }

    @Test
    void aBlankTicketIdIsRefusedBeforeAnyCall() {
        assertThatThrownBy(() -> service.escalate(" ", "t", "High", "d")).isInstanceOf(IllegalArgumentException.class);

        assertThat(NOTION.getAllServeEvents()).isEmpty();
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
