/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.Incident;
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
 * Runs the release pipeline process end to end against PostgreSQL, with WireMock standing in for the GitLab REST API
 * v4 (a hosted vendor API; the shapes are those of https://docs.gitlab.com/ee/api/issues.html,
 * https://docs.gitlab.com/ee/api/notes.html and https://docs.gitlab.com/ee/api/pipelines.html). The stub of {@code
 * compose.yaml} is loaded from {@code wiremock/mappings} for the walkthrough test, so the files the README tells the
 * reader to run are the ones that are tested.
 */
@SpringBootTest
@Testcontainers
class ReleasePipelineIT {

    static final String PROJECT = "/api/v4/projects/acme%2Fplatform";
    static final WireMockServer GITLAB = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        GITLAB.start();
        Runtime.getRuntime().addShutdownHook(new Thread(GITLAB::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @DynamicPropertySource
    static void gitlabProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.gitlab.accounts.releases.";
        registry.add(prefix + "base-url", () -> "http://localhost:" + GITLAB.port());
        registry.add(prefix + "token", () -> "test-token-not-real");
        registry.add(prefix + "default-project", () -> "acme/platform");
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
        registry.add("release.pipeline-wait", () -> "PT0S");
        registry.add("release.pipeline-poll-interval", () -> "PT1S");
        registry.add("release.max-pipeline-checks", () -> "2");
    }

    @Autowired
    ReleaseService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetStubs() {
        // no stubs at all: every test stubs what it needs, the walkthrough test loads the mappings of compose.yaml
        GITLAB.resetMappings();
        GITLAB.resetRequests();
        GITLAB.resetScenarios();
    }

    /**
     * Adds the mappings of {@code wiremock/mappings} to the server. The server is not pointed at the directory:
     * WireMock deletes the files of a mapping it removes, and the tests reset the mappings.
     */
    private static void loadComposeStub() {
        try (Stream<Path> files = Files.list(Path.of("wiremock", "mappings"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".json")).toList()) {
                GITLAB.addStubMapping(StubMapping.buildFrom(Files.readString(file)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the stub mappings of compose.yaml", e);
        }
    }

    private static void stubIssueAndComments() {
        GITLAB.stubFor(post(urlEqualTo(PROJECT + "/issues"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":1001,\"iid\":57,\"state\":\"opened\","
                                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/issues/57\"}")));
        GITLAB.stubFor(post(urlEqualTo(PROJECT + "/issues/57/notes"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":2002,\"body\":\"noted\"}")));
    }

    private static String pipeline(long id, String ref, String status) {
        return "{\"id\":" + id + ",\"status\":\"" + status + "\",\"ref\":\"" + ref + "\",\"sha\":\"abc1234\","
                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/pipelines/" + id + "\"}";
    }

    private static void stubPipeline(long id, String ref, String... statusesAfterCreation) {
        GITLAB.stubFor(post(urlEqualTo(PROJECT + "/pipeline"))
                .withRequestBody(equalToJson("{\"ref\":\"" + ref + "\"}", true, true))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(pipeline(id, ref, "pending"))));
        String state = Scenario.STARTED;
        for (int i = 0; i < statusesAfterCreation.length; i++) {
            String next = "reading-" + (i + 1);
            GITLAB.stubFor(get(urlEqualTo(PROJECT + "/pipelines/" + id))
                    .inScenario("pipeline-" + id)
                    .whenScenarioStateIs(state)
                    .willReturn(aResponse()
                            .withHeader("Content-Type", "application/json")
                            .withBody(pipeline(id, ref, statusesAfterCreation[i])))
                    .willSetStateTo(i == statusesAfterCreation.length - 1 ? state : next));
            state = next;
        }
    }

    private Task task(String processInstanceId, String key) {
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(processInstanceId)
                                .taskDefinitionKey(key)
                                .count())
                        .isEqualTo(1));
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey(key)
                .singleResult();
    }

    private List<String> activities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    private void awaitEnded(String processInstanceId) {
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(processInstanceId)
                                .finished()
                                .count())
                        .isEqualTo(1));
    }

    private Object variable(String processInstanceId, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    @Test
    void anApprovedReleaseRunsThePipelineWaitsForItAndAnnouncesTheResult() {
        stubIssueAndComments();
        stubPipeline(9, "main", "running", "success");
        String id = service.request("1.4.0", "main", "Login fails for new users");

        taskService.complete(task(id, "approve").getId(), Map.of("approved", true));
        awaitEnded(id);

        assertThat(activities(id))
                .contains(
                        "createIssue",
                        "runPipeline",
                        "waitPipeline",
                        "readPipeline",
                        "verifyPipeline",
                        "announce",
                        "released")
                .doesNotContain("declineNote", "reviewPipeline", "openByHand");
        assertThat(variable(id, "issueIid")).isEqualTo(57L);
        assertThat(variable(id, "pipelineId")).isEqualTo(9L);
        assertThat(variable(id, "pipelineFinished")).isEqualTo(true);
        assertThat(variable(id, "pipelineStatus")).isEqualTo("success");
        assertThat(variable(id, "pipelineChecks")).isEqualTo(2L);
        GITLAB.verify(
                1,
                postRequestedFor(urlEqualTo(PROJECT + "/issues"))
                        .withHeader("PRIVATE-TOKEN", equalTo("test-token-not-real"))
                        .withRequestBody(equalToJson("{\"title\":\"Login fails for new users\","
                                + "\"description\":\"Blocks release 1.4.0.\",\"labels\":\"release-blocker\"}")));
        GITLAB.verify(
                1,
                postRequestedFor(urlEqualTo(PROJECT + "/pipeline"))
                        .withRequestBody(equalToJson("{\"ref\":\"main\",\"variables\":["
                                + "{\"key\":\"VERSION\",\"value\":\"1.4.0\",\"variable_type\":\"env_var\"}]}")));
        GITLAB.verify(
                1,
                postRequestedFor(urlEqualTo(PROJECT + "/issues/57/notes"))
                        .withRequestBody(equalToJson("{\"body\":\"The release pipeline of 1.4.0 passed: "
                                + "https://gitlab.example.com/acme/platform/-/pipelines/9\"}")));
    }

    @Test
    void aVersionWithQuotesStaysOneValueOfOnePipelineVariable() {
        stubIssueAndComments();
        stubPipeline(9, "main", "success");
        String hostile = "1.0\",\"DEPLOY_TARGET\":\"prod";
        String id = service.request(hostile, "main", "Login fails for new users");

        taskService.complete(task(id, "approve").getId(), Map.of("approved", true));
        awaitEnded(id);

        // exactly one variable, VERSION, whose value is the whole text: nothing was injected
        GITLAB.verify(
                1,
                postRequestedFor(urlEqualTo(PROJECT + "/pipeline"))
                        .withRequestBody(equalToJson("{\"ref\":\"main\",\"variables\":["
                                + "{\"key\":\"VERSION\",\"value\":\"1.0\\\",\\\"DEPLOY_TARGET\\\":\\\"prod\","
                                + "\"variable_type\":\"env_var\"}]}")));
    }

    @Test
    void aDeclinedReleaseCommentsOnTheIssueAndRunsNoPipeline() {
        stubIssueAndComments();
        String id = service.request("1.4.0", "main", "Login fails for new users");

        taskService.complete(task(id, "approve").getId(), Map.of("approved", false));
        awaitEnded(id);

        assertThat(activities(id)).contains("declineNote", "declined").doesNotContain("runPipeline");
        assertThat(variable(id, "declineNoteId")).isEqualTo(2002L);
        GITLAB.verify(0, postRequestedFor(urlEqualTo(PROJECT + "/pipeline")));
        GITLAB.verify(
                1,
                postRequestedFor(urlEqualTo(PROJECT + "/issues/57/notes"))
                        .withRequestBody(equalToJson("{\"body\":\"Release 1.4.0 was declined.\"}")));
    }

    @Test
    void aFailedPipelineEndsInAnIncidentThatNamesTheFailingJob() {
        stubIssueAndComments();
        stubPipeline(10, "broken", "failed");
        GITLAB.stubFor(get(urlPathEqualTo(PROJECT + "/pipelines/10/jobs"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("[{\"id\":501,\"name\":\"integration-tests\",\"status\":\"failed\"}]")));
        String id = service.request("1.4.0", "broken", "Login fails for new users");

        taskService.complete(task(id, "approve").getId(), Map.of("approved", true));

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            List<Incident> incidents =
                    runtimeService.createIncidentQuery().processInstanceId(id).list();
            assertThat(incidents).hasSize(1);
            assertThat(incidents.get(0).getActivityId()).isEqualTo("verifyPipeline");
            assertThat(incidents.get(0).getIncidentMessage())
                    .contains("pipeline 10 ended with status failed; failed jobs: integration-tests");
        });
        assertThat(activities(id)).doesNotContain("announce", "released");
        // the issue was commented on only for a passed pipeline
        GITLAB.verify(0, postRequestedFor(urlEqualTo(PROJECT + "/issues/57/notes")));
    }

    @Test
    void aPipelineThatKeepsRunningGoesToAReleaseManagerAfterTheMaximumNumberOfChecks() {
        stubIssueAndComments();
        stubPipeline(11, "slow", "running");
        String id = service.request("1.4.0", "slow", "Login fails for new users");

        taskService.complete(task(id, "approve").getId(), Map.of("approved", true));
        Task review = task(id, "reviewPipeline");

        assertThat(review.getName()).isEqualTo("Review unfinished pipeline");
        assertThat(variable(id, "pipelineChecks")).isEqualTo(2L);
        assertThat(activities(id)).doesNotContain("verifyPipeline", "announce");
    }

    @Test
    void anIssueGitlabRefusesToCreateEndsInTheErrorBoundaryEvent() {
        GITLAB.stubFor(post(urlEqualTo(PROJECT + "/issues"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message\":\"403 Forbidden\"}")));
        String id = service.request("1.4.0", "main", "Login fails for new users");

        Task byHand = task(id, "openByHand");

        assertThat(byHand.getName()).isEqualTo("Open defect issue by hand");
        assertThat((String) variable(id, "issueProblem")).contains("HTTP 403").contains("403 Forbidden");
        GITLAB.verify(1, postRequestedFor(urlEqualTo(PROJECT + "/issues")));
    }

    @Test
    void theStubOfComposeYamlServesTheWholeWalkthrough() {
        loadComposeStub();
        String id = service.request("1.4.0", "main", "Login fails for new users");

        taskService.complete(task(id, "approve").getId(), Map.of("approved", true));
        awaitEnded(id);

        assertThat(activities(id)).contains("runPipeline", "verifyPipeline", "announce", "released");
        assertThat(variable(id, "pipelineStatus")).isEqualTo("success");

        String broken = service.request("1.4.1", "broken", "Login fails for new users");
        taskService.complete(task(broken, "approve").getId(), Map.of("approved", true));
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(broken)
                                .list())
                        .extracting(Incident::getIncidentMessage)
                        .singleElement()
                        .asString()
                        .contains("failed jobs: integration-tests"));
    }
}
