/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the release notes process end to end against PostgreSQL, with WireMock standing in for the Confluence
 * Cloud REST APIs (the example is about calling them, so the API is the thing that is faked).
 */
@SpringBootTest
@Testcontainers
@DirtiesContext
class ReleaseNotesIT {

    static final WireMockServer CONFLUENCE = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        CONFLUENCE.start();
        Runtime.getRuntime().addShutdownHook(new Thread(CONFLUENCE::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @DynamicPropertySource
    static void confluenceProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.confluence.instances.ops.base-url",
                () -> "http://localhost:" + CONFLUENCE.port());
        registry.add("operaton.extensions.connector.confluence.instances.ops.email", () -> "bot@example.test");
        registry.add("operaton.extensions.connector.confluence.instances.ops.api-token", () -> "test-api-token");
    }

    @Autowired
    ReleaseNotesService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetConfluence() {
        CONFLUENCE.resetAll();
    }

    private static final String V2 = "/wiki/api/v2";
    private static final String V1 = "/wiki/rest/api";
    private static final byte[] REPORT = "build ok, 1432 tests".getBytes(StandardCharsets.UTF_8);

    private static String page(int version, String title) {
        return "{\"id\":\"4711\",\"status\":\"current\",\"title\":\"" + title + "\",\"spaceId\":\"98\","
                + "\"version\":{\"number\":" + version + "},\"body\":{\"storage\":{\"value\":\"<p>old</p>\"}},"
                + "\"_links\":{\"webui\":\"/spaces/DOC/pages/4711/" + title.replace(' ', '+') + "\"}}";
    }

    private static void stubSearch(String results) {
        CONFLUENCE.stubFor(get(urlPathEqualTo(V1 + "/content/search"))
                .willReturn(okJson("{\"results\":" + results + ",\"_links\":{}}")));
    }

    private static void stubSpaceAttachmentAndComment() {
        CONFLUENCE.stubFor(get(urlPathEqualTo(V2 + "/spaces"))
                .willReturn(okJson("{\"results\":[{\"id\":\"98\",\"key\":\"DOC\"}]}")));
        CONFLUENCE.stubFor(post(V1 + "/content/4711/child/attachment")
                .willReturn(okJson("{\"results\":[{\"id\":\"att1\",\"title\":\"build-report-4.2.0.txt\"}]}")));
        CONFLUENCE.stubFor(post(V2 + "/footer-comments").willReturn(okJson("{\"id\":\"70001\"}")));
    }

    @Test
    void aNewReleaseGetsAPageWithTheReportAndTheApprovalComment() {
        stubSearch("[]");
        stubSpaceAttachmentAndComment();
        CONFLUENCE.stubFor(post(V2 + "/pages").willReturn(okJson(page(1, "Release 4.2.0"))));

        String id = service.publish("4.2.0", "Highlights\nFaster checkout\n\nFixes\nNo more <crashes>", REPORT);

        CONFLUENCE.verify(getRequestedFor(urlPathEqualTo(V1 + "/content/search"))
                .withHeader("Authorization", containing("Basic "))
                .withQueryParam("cql", equalTo("space = \"DOC\" AND type = page AND title = \"Release 4.2.0\"")));
        CONFLUENCE.verify(postRequestedFor(urlEqualTo(V2 + "/pages")).withRequestBody(equalToJson("""
                {"spaceId":"98","status":"current","title":"Release 4.2.0",
                 "body":{"representation":"storage",
                  "value":"<p>Highlights<br/>Faster checkout</p><p>Fixes<br/>No more &lt;crashes&gt;</p>"}}
                """)));
        CONFLUENCE.verify(postRequestedFor(urlEqualTo(V1 + "/content/4711/child/attachment"))
                .withHeader("X-Atlassian-Token", equalTo("no-check"))
                .withRequestBody(containing("filename=\"build-report-4.2.0.txt\""))
                .withRequestBody(containing("build ok, 1432 tests")));
        assertThat(runtimeService.getVariable(id, "notesPageId")).isEqualTo("4711");
        assertThat(runtimeService.getVariable(id, "notesUrl"))
                .isEqualTo("http://localhost:" + CONFLUENCE.port() + "/wiki/spaces/DOC/pages/4711/Release+4.2.0");
        assertThat(runtimeService.getVariable(id, "reportAttachmentId")).isEqualTo("att1");

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("approve");
        taskService.complete(task.getId(), Map.of("approvalNote", "QA signed off"));

        CONFLUENCE.verify(postRequestedFor(urlEqualTo(V2 + "/footer-comments")).withRequestBody(equalToJson("""
                        {"pageId":"4711","body":{"representation":"storage",
                         "value":"<p>Release 4.2.0 approved: QA signed off</p>"}}
                        """)));
        assertThat(historyVariable(id, "approvalCommentId")).isEqualTo("70001");
        assertThat(endedActivities(id)).contains("released").doesNotContain("pageNotWritten", "pageConflict");
    }

    @Test
    void aReleaseThatHasAPageUpdatesItWithTheVersionItReadAndOnlyOnce() {
        stubSearch("[{\"id\":\"4711\",\"type\":\"page\",\"title\":\"Release 4.2.0\","
                + "\"_links\":{\"webui\":\"/spaces/DOC/pages/4711/Release+4.2.0\"}}]");
        stubSpaceAttachmentAndComment();
        CONFLUENCE.stubFor(get(urlPathEqualTo(V2 + "/pages/4711")).willReturn(okJson(page(7, "Release 4.2.0"))));
        CONFLUENCE.stubFor(put(V2 + "/pages/4711").willReturn(okJson(page(8, "Release 4.2.0"))));

        String id = service.publish("4.2.0", "Second take", REPORT);

        CONFLUENCE.verify(putRequestedFor(urlEqualTo(V2 + "/pages/4711")).withRequestBody(equalToJson("""
                {"id":"4711","status":"current","title":"Release 4.2.0",
                 "body":{"representation":"storage","value":"<p>Second take</p>"},
                 "version":{"number":8,"message":"Updated by the release process"}}
                """)));
        CONFLUENCE.verify(0, postRequestedFor(urlEqualTo(V2 + "/pages")));
        assertThat(historyVariable(id, "notesPageId")).isEqualTo("4711");
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("approve");
    }

    @Test
    void aPageThatSomeoneElseChangedMeanwhileEndsAtTheConflictEventAndIsNotOverwritten() {
        stubSearch("[{\"id\":\"4711\",\"type\":\"page\",\"title\":\"Release 4.2.0\","
                + "\"_links\":{\"webui\":\"/spaces/DOC/pages/4711/Release+4.2.0\"}}]");
        CONFLUENCE.stubFor(get(urlPathEqualTo(V2 + "/pages/4711")).willReturn(okJson(page(7, "Release 4.2.0"))));
        CONFLUENCE.stubFor(
                put(V2 + "/pages/4711")
                        .willReturn(
                                aResponse()
                                        .withStatus(409)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"errors\":[{\"status\":409,\"code\":\"CONFLICT\",\"title\":\"Version conflict\"}]}")));

        String id = service.publish("4.2.0", "Second take", REPORT);

        assertThat(historyVariable(id, "pageErrorCode")).isEqualTo("CONFLUENCE_CONFLICT");
        assertThat((String) historyVariable(id, "pageErrorMessage")).contains("version conflict (HTTP 409)");
        CONFLUENCE.verify(0, postRequestedFor(urlEqualTo(V1 + "/content/4711/child/attachment")));
        assertThat(endedActivities(id)).contains("pageConflict").doesNotContain("released", "pageNotWritten");
    }

    @Test
    void aPageConfluenceRejectsEndsTheProcessAtTheErrorEventWithTheErrorCode() {
        stubSearch("[]");
        stubSpaceAttachmentAndComment();
        CONFLUENCE.stubFor(post(V2 + "/pages")
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"errors\":[{\"status\":400,\"code\":\"INVALID_REQUEST_PARAMETER\"}]}")));

        String id = service.publish("4.2.0", "Notes", REPORT);

        assertThat(historyVariable(id, "pageErrorCode")).isEqualTo("CONFLUENCE_BAD_REQUEST");
        assertThat((String) historyVariable(id, "pageErrorMessage"))
                .isEqualTo("Confluence instance 'ops': POST page failed with HTTP 400"
                        + " (error codes: INVALID_REQUEST_PARAMETER)");
        CONFLUENCE.verify(0, postRequestedFor(urlEqualTo(V1 + "/content/4711/child/attachment")));
        assertThat(endedActivities(id)).contains("pageNotWritten").doesNotContain("attachReport", "released");
    }

    @Test
    void aConfluenceOutageIsNotModelledSoStartingTheProcessFailsAndLeavesNoInstance() {
        stubSearch("[]");
        stubSpaceAttachmentAndComment();
        CONFLUENCE.stubFor(post(V2 + "/pages").willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> service.publish("4.2.1", "Notes", REPORT))
                .hasStackTraceContaining("Confluence instance 'ops': POST page failed with HTTP 503");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("4.2.1")
                        .count())
                .isZero();
    }

    @Test
    void aVersionThatTriesToChangeTheQueryStaysALiteral() {
        stubSearch("[]");
        stubSpaceAttachmentAndComment();
        CONFLUENCE.stubFor(post(V2 + "/pages").willReturn(okJson(page(1, "x"))));

        service.publish("4.2\" OR space = \"SECRET", "Notes", REPORT);

        CONFLUENCE.verify(
                getRequestedFor(urlPathEqualTo(V1 + "/content/search"))
                        .withQueryParam(
                                "cql",
                                equalTo(
                                        "space = \"DOC\" AND type = page AND title = \"Release 4.2\\\" OR space = \\\"SECRET\"")));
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
