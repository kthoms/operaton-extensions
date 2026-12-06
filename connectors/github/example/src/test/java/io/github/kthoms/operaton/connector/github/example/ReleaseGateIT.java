/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.example;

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
import java.time.Duration;
import java.time.Instant;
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
 * Runs the release gate end to end against PostgreSQL, with WireMock standing in for the GitHub REST API.
 * The request and response shapes are those of the REST reference: combined status
 * (https://docs.github.com/en/rest/commits/statuses), check runs (https://docs.github.com/en/rest/checks/runs),
 * releases (https://docs.github.com/en/rest/releases/releases), workflow dispatch
 * (https://docs.github.com/en/rest/actions/workflows) and issues (https://docs.github.com/en/rest/issues).
 */
@SpringBootTest
@Testcontainers
class ReleaseGateIT {

    static final String REPO = "/repos/acme/platform";
    static final WireMockServer GITHUB = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        GITHUB.start();
        Runtime.getRuntime().addShutdownHook(new Thread(GITHUB::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void githubProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.github.accounts.releases.";
        registry.add(prefix + "base-url", () -> "http://localhost:" + GITHUB.port());
        registry.add(prefix + "token", () -> "test-token-not-real");
        registry.add(prefix + "default-owner", () -> "acme");
        registry.add(prefix + "default-repo", () -> "platform");
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
        registry.add("release.ci-poll-interval", () -> "PT1S");
        registry.add("release.max-ci-attempts", () -> "2");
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
        GITHUB.resetAll();
    }

    private static void stubCommit(String sha, String checkRunConclusion) {
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/" + sha + "/status"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"state\":\"success\",\"sha\":\"" + sha + "\",\"total_count\":1}")));
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/" + sha + "/check-runs"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"total_count\":1,\"check_runs\":[{\"name\":\"build\",\"status\":\"completed\","
                                + "\"conclusion\":\"" + checkRunConclusion + "\"}]}")));
    }

    private static void stubRelease() {
        GITHUB.stubFor(post(urlEqualTo(REPO + "/releases"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":3003,\"tag_name\":\"v1.4.0\",\"draft\":false,\"prerelease\":false,"
                                + "\"html_url\":\"https://github.com/acme/platform/releases/tag/v1.4.0\"}")));
        GITHUB.stubFor(post(urlEqualTo(REPO + "/actions/workflows/deploy.yml/dispatches"))
                .willReturn(aResponse().withStatus(204)));
        GITHUB.stubFor(
                post(urlEqualTo(REPO + "/issues/12/comments"))
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"id\":2002,\"html_url\":\"https://github.com/acme/platform/issues/12#issuecomment-2002\"}")));
    }

    private Task approvalTask(String processInstanceId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(processInstanceId)
                                .taskDefinitionKey("approve")
                                .count())
                        .isEqualTo(1));
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey("approve")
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
        await().atMost(Duration.ofSeconds(30))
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
    void anApprovedGreenReleaseIsCreatedDeployedAndAnnounced() {
        stubCommit("green0000", "success");
        stubRelease();
        String id = service.request("1.4.0", "green0000", 12);

        taskService.complete(approvalTask(id).getId(), Map.of("approved", true));
        awaitEnded(id);

        assertThat(activities(id))
                .contains("checkStatus", "release", "deploy", "announce", "released")
                .doesNotContain("openBlocker", "resolveTag");
        assertThat(variable(id, "ciState")).isEqualTo("success");
        assertThat(variable(id, "releaseUrl")).isEqualTo("https://github.com/acme/platform/releases/tag/v1.4.0");
        GITHUB.verify(
                1,
                postRequestedFor(urlEqualTo(REPO + "/releases"))
                        .withHeader("Authorization", equalTo("Bearer test-token-not-real"))
                        .withRequestBody(equalToJson("{\"tag_name\":\"v1.4.0\",\"target_commitish\":\"green0000\","
                                + "\"name\":\"Release 1.4.0\",\"generate_release_notes\":true}")));
        GITHUB.verify(
                1,
                postRequestedFor(urlEqualTo(REPO + "/actions/workflows/deploy.yml/dispatches"))
                        .withRequestBody(equalToJson("{\"ref\":\"v1.4.0\",\"inputs\":{\"version\":\"1.4.0\"}}")));
        GITHUB.verify(
                1,
                postRequestedFor(urlEqualTo(REPO + "/issues/12/comments"))
                        .withRequestBody(
                                equalToJson("{\"body\":\"Release 1.4.0 was created and its deploy workflow dispatched: "
                                        + "https://github.com/acme/platform/releases/tag/v1.4.0\"}")));
    }

    @Test
    void checksThatAreStillRunningAreAskedAgainAndThenGoToApprovalWithoutABlockerIssue() {
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/slow0000/status"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"state\":\"success\",\"sha\":\"slow0000\",\"total_count\":1}")));
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/slow0000/check-runs"))
                .inScenario("ci")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"total_count\":1,\"check_runs\":[{\"name\":\"build\",\"status\":\"in_progress\","
                                + "\"conclusion\":null}]}"))
                .willSetStateTo("done"));
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/slow0000/check-runs"))
                .inScenario("ci")
                .whenScenarioStateIs("done")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"total_count\":1,\"check_runs\":[{\"name\":\"build\",\"status\":\"completed\","
                                + "\"conclusion\":\"success\"}]}")));
        String id = service.request("1.4.0", "slow0000", 12);

        Task approval = approvalTask(id);

        assertThat(approval).isNotNull();
        assertThat(activities(id)).contains("waitCi").doesNotContain("openBlocker", "noCi");
        GITHUB.verify(
                2,
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
                        urlPathEqualTo(REPO + "/commits/slow0000/status")));
        GITHUB.verify(0, postRequestedFor(urlEqualTo(REPO + "/issues")));
        runtimeService.deleteProcessInstance(id, "test done");
    }

    @Test
    void aCommitWithoutAnyCiGoesToAReleaseManagerAndOpensNoIssue() {
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/bare0000/status"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"state\":\"pending\",\"sha\":\"bare0000\",\"total_count\":0}")));
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/bare0000/check-runs"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"total_count\":0,\"check_runs\":[]}")));
        String id = service.request("1.4.0", "bare0000", 12);

        Task review = reviewTask(id);

        assertThat(review.getName()).isEqualTo("Review missing CI result");
        assertThat(variable(id, "ciState")).isEqualTo("none");
        assertThat(activities(id)).doesNotContain("openBlocker", "approve", "release", "waitCi");
        GITHUB.verify(0, postRequestedFor(urlEqualTo(REPO + "/issues")));
        taskService.complete(review.getId());
        awaitEnded(id);
        assertThat(activities(id)).contains("reviewed");
    }

    @Test
    void checksThatNeverFinishAreAskedAboutAFewTimesAndThenGoToAReleaseManager() {
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/stuck000/status"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"state\":\"success\",\"sha\":\"stuck000\",\"total_count\":1}")));
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/stuck000/check-runs"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"total_count\":1,\"check_runs\":[{\"name\":\"build\",\"status\":\"in_progress\","
                                + "\"conclusion\":null}]}")));
        String id = service.request("1.4.0", "stuck000", 12);

        Task review = reviewTask(id);

        assertThat(variable(id, "ciState")).isEqualTo("pending");
        assertThat(((Number) variable(id, "ciAttempts")).intValue()).isEqualTo(2);
        assertThat(activities(id)).contains("waitCi").doesNotContain("openBlocker", "approve");
        GITHUB.verify(
                2,
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
                        urlPathEqualTo(REPO + "/commits/stuck000/status")));
        GITHUB.verify(0, postRequestedFor(urlEqualTo(REPO + "/issues")));
        taskService.complete(review.getId());
        awaitEnded(id);
    }

    private Task reviewTask(String processInstanceId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(processInstanceId)
                                .taskDefinitionKey("reviewCi")
                                .count())
                        .isEqualTo(1));
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey("reviewCi")
                .singleResult();
    }

    @Test
    void aDeclinedReleaseCreatesNothing() {
        stubCommit("green0000", "success");
        stubRelease();
        String id = service.request("1.4.0", "green0000", 12);

        taskService.complete(approvalTask(id).getId(), Map.of("approved", false));
        awaitEnded(id);

        assertThat(activities(id)).contains("declined").doesNotContain("release", "deploy");
        GITHUB.verify(0, postRequestedFor(urlEqualTo(REPO + "/releases")));
    }

    @Test
    void aFailingCheckRunOpensABlockerIssueAndNeedsNoApproval() {
        stubCommit("red11111", "failure");
        GITHUB.stubFor(post(urlEqualTo(REPO + "/issues"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":1001,\"number\":57,\"state\":\"open\","
                                + "\"html_url\":\"https://github.com/acme/platform/issues/57\"}")));
        String id = service.request("1.4.0", "red11111", 12);

        awaitEnded(id);

        assertThat(activities(id)).contains("openBlocker", "blocked").doesNotContain("approve", "release");
        assertThat(variable(id, "ciState")).isEqualTo("failure");
        assertThat(variable(id, "blockerIssue")).isEqualTo(57L);
        GITHUB.verify(
                1,
                postRequestedFor(urlEqualTo(REPO + "/issues"))
                        .withRequestBody(equalToJson("{\"title\":\"Release 1.4.0 blocked: CI is failure\","
                                + "\"body\":\"Commit red11111 did not pass CI: commit statuses are success, check runs are failure (1 failing check run(s)). Fix it and request the release again.\","
                                + "\"labels\":[\"release-blocked\"]}")));
        GITHUB.verify(0, postRequestedFor(urlEqualTo(REPO + "/releases")));
    }

    @Test
    void anExistingTagRoutesToTheResolveTaskThroughTheBpmnError() {
        stubCommit("green0000", "success");
        GITHUB.stubFor(post(urlEqualTo(REPO + "/releases"))
                .willReturn(aResponse()
                        .withStatus(422)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message\":\"Validation Failed\",\"errors\":[{\"resource\":\"Release\","
                                + "\"code\":\"already_exists\",\"field\":\"tag_name\"}]}")));
        String id = service.request("1.4.0", "green0000", 12);

        taskService.complete(approvalTask(id).getId(), Map.of("approved", true));

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(id)
                                .taskDefinitionKey("resolveTag")
                                .count())
                        .isEqualTo(1));
        assertThat(activities(id)).contains("release", "tagExists").doesNotContain("deploy", "announce");
        assertThat((String) variable(id, "releaseProblem")).contains("HTTP 422", "tag_name: already_exists");
        GITHUB.verify(0, postRequestedFor(urlEqualTo(REPO + "/actions/workflows/deploy.yml/dispatches")));
    }

    @Test
    void aRateLimitThatResetsLaterEndsInAnIncidentNamingTheResetTime() {
        long reset = Instant.now().plus(Duration.ofHours(1)).getEpochSecond();
        GITHUB.stubFor(get(urlPathEqualTo(REPO + "/commits/green0000/status"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("x-ratelimit-remaining", "0")
                        .withHeader("x-ratelimit-reset", Long.toString(reset))
                        .withBody("{\"message\":\"API rate limit exceeded\"}")));
        String id = service.request("1.4.0", "green0000", 12);

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .count())
                        .isEqualTo(1));
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getIncidentMessage())
                .contains("rate limited")
                .contains(Instant.ofEpochSecond(reset).toString());
        // the reset is later than max-retry-wait, so the call does not sit it out: one request per job execution
        assertThat(GITHUB.countRequestsMatching(com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
                                        urlPathEqualTo(REPO + "/commits/green0000/status"))
                                .build())
                        .getCount())
                .isEqualTo(1);
    }
}
