/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.example;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.WireMock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the release notes process end to end against PostgreSQL and a WireMock container that stands in for the
 * Confluence Cloud REST APIs (there is no Confluence emulator image; the example is about calling the APIs, so the
 * API is the thing that is faked). The container loads the same {@code wiremock/mappings} as {@code compose.yaml};
 * the version of the release selects the stub: {@code 1.0.0-existing} finds a page that is updated,
 * {@code 1.0.0-conflict} one whose update is answered with 409, {@code 1.0.0-rejected} a create answered with 400,
 * {@code 1.0.0-outage} one answered with 503, every other version finds no page. The requests are checked through
 * WireMock's admin API ({@code /__admin/requests}).
 */
@SpringBootTest
@Testcontainers
@DirtiesContext
class ReleaseNotesIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> confluence = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withExposedPorts(8080)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("wiremock", "mappings").toAbsolutePath()),
                    "/home/wiremock/mappings")
            .waitingFor(Wait.forHttp("/__admin/health").forStatusCode(200));

    @DynamicPropertySource
    static void confluenceProperties(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.confluence.instances.ops.base-url", () -> baseUrl());
        registry.add("operaton.extensions.connector.confluence.instances.ops.email", () -> "bot@example.test");
        registry.add("operaton.extensions.connector.confluence.instances.ops.api-token", () -> "test-api-token");
    }

    private static String baseUrl() {
        return "http://" + confluence.getHost() + ":" + confluence.getMappedPort(8080);
    }

    @Autowired
    ReleaseNotesService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    WireMock wiremock;

    @BeforeEach
    void resetJournal() {
        wiremock = new WireMock(confluence.getHost(), confluence.getMappedPort(8080));
        wiremock.resetRequests();
    }

    private static final String V2 = "/wiki/api/v2";
    private static final String V1 = "/wiki/rest/api";
    private static final byte[] REPORT = "build ok, 1432 tests".getBytes(StandardCharsets.UTF_8);

    @Test
    void aNewReleaseGetsAPageWithTheReportAndTheApprovalComment() {
        String id = service.publish("4.2.0", "Highlights\nFaster checkout\n\nFixes\nNo more <crashes>", REPORT);

        wiremock.verifyThat(getRequestedFor(urlPathEqualTo(V1 + "/content/search"))
                .withHeader("Authorization", containing("Basic "))
                .withQueryParam("cql", equalTo("space = \"DOC\" AND type = page AND title = \"Release 4.2.0\"")));
        wiremock.verifyThat(postRequestedFor(urlEqualTo(V2 + "/pages")).withRequestBody(equalToJson("""
                {"spaceId":"98","status":"current","title":"Release 4.2.0",
                 "body":{"representation":"storage",
                  "value":"<p>Highlights<br/>Faster checkout</p><p>Fixes<br/>No more &lt;crashes&gt;</p>"}}
                """)));
        wiremock.verifyThat(postRequestedFor(urlEqualTo(V1 + "/content/4711/child/attachment"))
                .withHeader("X-Atlassian-Token", equalTo("no-check"))
                .withRequestBody(containing("filename=\"build-report-4.2.0-" + id + ".txt\""))
                .withRequestBody(containing("build ok, 1432 tests")));
        assertThat(runtimeService.getVariable(id, "notesPageId")).isEqualTo("4711");
        assertThat(runtimeService.getVariable(id, "notesUrl"))
                .isEqualTo(baseUrl() + "/wiki/spaces/DOC/pages/4711/Release+1.0.0");
        assertThat(runtimeService.getVariable(id, "reportAttachmentId")).isEqualTo("att4711");

        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("approve");
        taskService.complete(task.getId(), Map.of("approvalNote", "QA signed off"));

        wiremock.verifyThat(
                postRequestedFor(urlEqualTo(V2 + "/footer-comments")).withRequestBody(equalToJson("""
                        {"pageId":"4711","body":{"representation":"storage",
                         "value":"<p>Release 4.2.0 approved: QA signed off</p>"}}
                        """)));
        assertThat(historyVariable(id, "approvalCommentId")).isEqualTo("70001");
        assertThat(endedActivities(id)).contains("released").doesNotContain("pageNotWritten", "pageConflict");
    }

    @Test
    void aReleaseThatHasAPageUpdatesItWithTheVersionItReadAndOnlyOnce() {
        String id = service.publish("1.0.0-existing", "Second take", REPORT);

        wiremock.verifyThat(putRequestedFor(urlEqualTo(V2 + "/pages/4711")).withRequestBody(equalToJson("""
                {"id":"4711","status":"current","title":"Release 1.0.0-existing",
                 "body":{"representation":"storage","value":"<p>Second take</p>"},
                 "version":{"number":4,"message":"Updated by the release process"}}
                """)));
        wiremock.verifyThat(1, putRequestedFor(urlEqualTo(V2 + "/pages/4711")));
        wiremock.verifyThat(0, postRequestedFor(urlEqualTo(V2 + "/pages")));
        // the file name is unique per run, so a repeated release does not meet Confluence's refusal of a name that
        // the page already holds
        wiremock.verifyThat(
                1,
                postRequestedFor(urlEqualTo(V1 + "/content/4711/child/attachment"))
                        .withRequestBody(containing("filename=\"build-report-1.0.0-existing-" + id + ".txt\"")));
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
        String id = service.publish("1.0.0-conflict", "Second take", REPORT);

        wiremock.verifyThat(1, putRequestedFor(urlEqualTo(V2 + "/pages/4712")));
        assertThat(historyVariable(id, "pageErrorCode")).isEqualTo("CONFLUENCE_CONFLICT");
        assertThat((String) historyVariable(id, "pageErrorMessage"))
                .startsWith(
                        "confluence-update-page on Confluence instance 'ops' (page 4712): version conflict (HTTP 409)");
        wiremock.verifyThat(0, postRequestedFor(urlEqualTo(V1 + "/content/4712/child/attachment")));
        wiremock.verifyThat(0, postRequestedFor(urlEqualTo(V1 + "/content/4711/child/attachment")));
        assertThat(endedActivities(id)).contains("pageConflict").doesNotContain("released", "pageNotWritten");
    }

    @Test
    void aPageConfluenceRejectsEndsTheProcessAtTheErrorEventWithTheErrorCode() {
        String id = service.publish("1.0.0-rejected", "Notes", REPORT);

        wiremock.verifyThat(1, postRequestedFor(urlEqualTo(V2 + "/pages")));
        assertThat(historyVariable(id, "pageErrorCode")).isEqualTo("CONFLUENCE_BAD_REQUEST");
        assertThat((String) historyVariable(id, "pageErrorMessage"))
                .isEqualTo("Confluence instance 'ops': POST page failed with HTTP 400"
                        + " (error codes: INVALID_REQUEST_PARAMETER)");
        wiremock.verifyThat(0, postRequestedFor(urlEqualTo(V1 + "/content/4711/child/attachment")));
        assertThat(endedActivities(id)).contains("pageNotWritten").doesNotContain("attachReport", "released");
    }

    @Test
    void aConfluenceOutageIsNotModelledSoStartingTheProcessFailsAndLeavesNoInstance() {
        assertThatThrownBy(() -> service.publish("1.0.0-outage", "Notes", REPORT))
                .hasStackTraceContaining("Confluence instance 'ops': POST page failed with HTTP 503");

        wiremock.verifyThat(1, postRequestedFor(urlEqualTo(V2 + "/pages")));
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("1.0.0-outage")
                        .count())
                .isZero();
    }

    @Test
    void aVersionThatTriesToChangeTheQueryStaysALiteral() {
        service.publish("4.2\" OR space = \"SECRET", "Notes", REPORT);

        wiremock.verifyThat(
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
