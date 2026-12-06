/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation against the stubbed API: exact request bodies and paths, results, parameter
 * validation and the BPMN error mapping. Request and response shapes are the examples of the GitHub REST
 * reference (API version 2022-11-28), cited per operation in {@link GithubAction}.
 */
class GithubActionTest {

    private static final String REPO = "/repos/acme/platform";

    private final GithubAccountRegistry registry = new GithubAccountRegistry(
            Map.of("acme", GithubStub.token()),
            null,
            new RecordingSleeper(),
            new MutableClock(Instant.parse("2026-12-06T10:00:00Z")));

    @BeforeEach
    void reset() {
        GithubStub.reset();
    }

    private Map<String, Object> run(GithubAction action, Object... keysAndValues) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return action.execute(registry, parameters);
    }

    private static void stub(MappingBuilder mapping, int status, String body) {
        GithubStub.SERVER.stubFor(
                mapping.willReturn(aResponse().withStatus(status).withBody(body)));
    }

    // --- issues -----------------------------------------------------------------------------------

    @Test
    void issueCreateSendsEveryGivenFieldAndReturnsTheNewIssue() {
        stub(
                post(urlEqualTo(REPO + "/issues")),
                201,
                "{\"id\":1,\"number\":1347,\"state\":\"open\","
                        + "\"html_url\":\"https://github.com/acme/platform/issues/1347\"}");

        Map<String, Object> result = run(
                GithubAction.ISSUE_CREATE,
                "title",
                "Found a bug",
                "body",
                "I'm having a problem with this.",
                "labels",
                "bug, help wanted",
                "assignees",
                List.of("octocat"),
                "milestone",
                "3");

        assertThat(result)
                .containsEntry("number", 1347L)
                .containsEntry("issueId", 1L)
                .containsEntry("state", "open")
                .containsEntry("htmlUrl", "https://github.com/acme/platform/issues/1347");
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/issues"))
                .withRequestBody(equalToJson("{\"title\":\"Found a bug\",\"body\":\"I'm having a problem with this.\","
                        + "\"labels\":[\"bug\",\"help wanted\"],\"assignees\":[\"octocat\"],\"milestone\":3}")));
    }

    @Test
    void issueCreateSendsOnlyTheTitleWhenNothingElseIsGiven() {
        stub(
                post(urlEqualTo(REPO + "/issues")),
                201,
                "{\"id\":1,\"number\":1,\"state\":\"open\",\"html_url\":\"https://github.com/acme/platform/issues/1\"}");
        run(GithubAction.ISSUE_CREATE, "title", "Only a title", "body", " ", "labels", List.of());
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/issues"))
                .withRequestBody(equalToJson("{\"title\":\"Only a title\"}")));
    }

    @Test
    void anAnswerWithoutTheNumberFailsInsteadOfReturningADefault() {
        stub(post(urlEqualTo(REPO + "/issues")), 201, "{\"id\":1}");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_CREATE, "title", "t"))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("github-issue-create")
                .hasMessageContaining("'number'");
    }

    @Test
    void ownerAndRepoOverrideTheAccountDefaults() {
        stub(
                post(urlEqualTo("/repos/other/tools/issues")),
                201,
                "{\"id\":2,\"number\":2,\"state\":\"open\",\"html_url\":\"https://github.com/acme/platform/issues/1\"}");
        assertThat(run(GithubAction.ISSUE_CREATE, "title", "t", "owner", "other", "repo", "tools"))
                .containsEntry("number", 2L);
    }

    @Test
    void ownerAndRepoMustBeNamesAndExist() {
        assertThatThrownBy(() -> run(GithubAction.ISSUE_CREATE, "title", "t", "owner", "../x"))
                .hasMessageContaining("parameter 'owner'");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_CREATE, "title", "t", "repo", "a/b"))
                .hasMessageContaining("parameter 'repo'");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_CREATE, "title", "t", "repo", ".."))
                .hasMessageContaining("parameter 'repo'");
        GithubAccountRegistry bare = new GithubAccountRegistry(Map.of("bare", bareToken()), null);
        assertThatThrownBy(() -> GithubAction.ISSUE_CREATE.execute(bare, Map.of("title", "t")))
                .hasMessageContaining("no 'owner' given and the account has no default-owner");
        assertThatThrownBy(() -> GithubAction.ISSUE_CREATE.execute(bare, Map.of("title", "t", "owner", "acme")))
                .hasMessageContaining("no 'repo' given and the account has no default-repo");
    }

    private static GithubAccountConfig bareToken() {
        GithubAccountConfig config = GithubStub.token();
        config.setDefaultOwner(null);
        config.setDefaultRepo(null);
        return config;
    }

    @Test
    void issueUpdateSendsOnlyTheGivenFieldsAndCanClear() {
        stub(
                patch(urlEqualTo(REPO + "/issues/7")),
                200,
                "{\"id\":9,\"number\":7,\"state\":\"closed\",\"html_url\":\"https://github.com/acme/platform/issues/1\"}");

        Map<String, Object> result = run(
                GithubAction.ISSUE_UPDATE,
                "issueNumber",
                7,
                "title",
                "New title",
                "body",
                "",
                "state",
                "closed",
                "stateReason",
                "not_planned",
                "labels",
                List.of(),
                "assignees",
                "octocat");

        assertThat(result).containsEntry("number", 7L).containsEntry("state", "closed");
        GithubStub.SERVER.verify(patchRequestedFor(urlEqualTo(REPO + "/issues/7"))
                .withRequestBody(equalToJson("{\"title\":\"New title\",\"body\":\"\",\"state\":\"closed\","
                        + "\"state_reason\":\"not_planned\",\"labels\":[],\"assignees\":[\"octocat\"]}")));
    }

    @Test
    void issueUpdateValidatesBeforeCalling() {
        assertThatThrownBy(() -> run(GithubAction.ISSUE_UPDATE, "issueNumber", 7))
                .hasMessageContaining("nothing to update");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_UPDATE, "issueNumber", 7, "state", "merged"))
                .hasMessageContaining("parameter 'state' must be one of [closed, open]");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_UPDATE, "issueNumber", 7, "stateReason", "because"))
                .hasMessageContaining("stateReason");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_UPDATE, "issueNumber", 0, "title", "t"))
                .hasMessageContaining("positive");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_UPDATE, "issueNumber", "seven", "title", "t"))
                .hasMessageContaining("whole number");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_UPDATE, "title", "t"))
                .hasMessageContaining("'issueNumber' is required");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_UPDATE, "issueNumber", 7, "title", " "))
                .hasMessageContaining("'title' is required");
        assertThat(GithubStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void issueCloseCompletesByDefaultAndAcceptsOtherReasons() {
        stub(
                patch(urlEqualTo(REPO + "/issues/7")),
                200,
                "{\"id\":9,\"number\":7,\"state\":\"closed\",\"html_url\":\"https://github.com/acme/platform/issues/1\"}");
        run(GithubAction.ISSUE_CLOSE, "issueNumber", 7);
        run(GithubAction.ISSUE_CLOSE, "issueNumber", 7, "stateReason", "duplicate");
        GithubStub.SERVER.verify(
                1,
                patchRequestedFor(urlEqualTo(REPO + "/issues/7"))
                        .withRequestBody(equalToJson("{\"state\":\"closed\",\"state_reason\":\"completed\"}")));
        GithubStub.SERVER.verify(
                1,
                patchRequestedFor(urlEqualTo(REPO + "/issues/7"))
                        .withRequestBody(equalToJson("{\"state\":\"closed\",\"state_reason\":\"duplicate\"}")));
        assertThatThrownBy(() -> run(GithubAction.ISSUE_CLOSE, "issueNumber", 7, "stateReason", "reopened"))
                .hasMessageContaining("stateReason");
    }

    @Test
    void issueCommentPostsToTheIssueAndPullRequestEndpoint() {
        stub(
                post(urlEqualTo(REPO + "/issues/7/comments")),
                201,
                "{\"id\":1,\"html_url\":\"https://github.com/acme/platform/issues/7#issuecomment-1\",\"body\":\"Me too\"}");
        assertThat(run(GithubAction.ISSUE_COMMENT, "issueNumber", 7, "body", "Me too"))
                .containsEntry("commentId", 1L)
                .containsEntry("htmlUrl", "https://github.com/acme/platform/issues/7#issuecomment-1");
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/issues/7/comments"))
                .withRequestBody(equalToJson("{\"body\":\"Me too\"}")));
        assertThatThrownBy(() -> run(GithubAction.ISSUE_COMMENT, "issueNumber", 7))
                .hasMessageContaining("'body'");
    }

    @Test
    void labelsAddReturnsAllLabelsOfTheIssue() {
        stub(
                post(urlEqualTo(REPO + "/issues/7/labels")),
                200,
                "[{\"id\":208045946,\"name\":\"bug\",\"color\":\"f29513\"},{\"id\":1,\"name\":\"urgent\"}]");
        Map<String, Object> result = run(GithubAction.LABELS_ADD, "issueNumber", 7, "labels", "urgent");
        assertThat(result)
                .containsEntry("labels", List.of("bug", "urgent"))
                .containsEntry("labelsJson", "[\"bug\",\"urgent\"]")
                .containsEntry("labelCount", 2L);
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/issues/7/labels"))
                .withRequestBody(equalToJson("{\"labels\":[\"urgent\"]}")));
        assertThatThrownBy(() -> run(GithubAction.LABELS_ADD, "issueNumber", 7)).hasMessageContaining("'labels'");
        assertThatThrownBy(() -> run(GithubAction.LABELS_ADD, "issueNumber", 7, "labels", List.of("a", " ")))
                .hasMessageContaining("blank entries");
    }

    // --- pull requests ----------------------------------------------------------------------------

    @Test
    void prCreateSendsHeadBaseAndDraft() {
        stub(
                post(urlEqualTo(REPO + "/pulls")),
                201,
                "{\"id\":1,\"number\":1347,\"state\":\"open\",\"draft\":true,"
                        + "\"html_url\":\"https://github.com/acme/platform/pull/1347\",\"head\":{\"ref\":\"new-feature\",\"sha\":\"6dcb09b5b57875f334f61aebed695e2e4193db5e\"}}");

        Map<String, Object> result = run(
                GithubAction.PR_CREATE,
                "title",
                "Amazing new feature",
                "head",
                "octocat:new-feature",
                "base",
                "master",
                "body",
                "Please pull these awesome changes in!",
                "draft",
                "true",
                "maintainerCanModify",
                false);

        assertThat(result)
                .containsEntry("number", 1347L)
                .containsEntry("draft", true)
                .containsEntry("headSha", "6dcb09b5b57875f334f61aebed695e2e4193db5e")
                .containsEntry("htmlUrl", "https://github.com/acme/platform/pull/1347");
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/pulls"))
                .withRequestBody(equalToJson("{\"title\":\"Amazing new feature\",\"head\":\"octocat:new-feature\","
                        + "\"base\":\"master\",\"body\":\"Please pull these awesome changes in!\",\"draft\":true,"
                        + "\"maintainer_can_modify\":false}")));
        assertThatThrownBy(() -> run(GithubAction.PR_CREATE, "title", "t", "head", "h"))
                .hasMessageContaining("'base' is required");
        assertThatThrownBy(() -> run(GithubAction.PR_CREATE, "title", "t", "head", "h", "base", "b", "draft", "maybe"))
                .hasMessageContaining("must be a boolean");
    }

    private static final String PR_BODY =
            "{\"id\":1,\"number\":1347,\"state\":\"open\",\"draft\":false,\"merged\":false,"
                    + "\"mergeable\":%s,\"mergeable_state\":\"%s\",\"title\":\"Amazing new feature\","
                    + "\"html_url\":\"https://github.com/acme/platform/pull/1347\","
                    + "\"head\":{\"ref\":\"new-feature\",\"sha\":\"6dcb09b\"},\"base\":{\"ref\":\"main\",\"sha\":\"abc\"}}";

    @Test
    void prGetReportsMergeabilityAndKeepsUnknownAsNull() {
        stub(get(urlEqualTo(REPO + "/pulls/1347")), 200, PR_BODY.formatted("true", "clean"));
        assertThat(run(GithubAction.PR_GET, "pullNumber", 1347))
                .containsEntry("number", 1347L)
                .containsEntry("state", "open")
                .containsEntry("merged", false)
                .containsEntry("mergeable", true)
                .containsEntry("mergeableState", "clean")
                .containsEntry("headRef", "new-feature")
                .containsEntry("baseRef", "main")
                .containsEntry("headSha", "6dcb09b")
                .containsEntry("title", "Amazing new feature");

        // GitHub computes mergeability lazily: null means "ask again", never "not mergeable"
        stub(get(urlEqualTo(REPO + "/pulls/1348")), 200, PR_BODY.formatted("null", "unknown"));
        Map<String, Object> pending = run(GithubAction.PR_GET, "pullNumber", 1348);
        assertThat(pending).containsKey("mergeable");
        assertThat(pending.get("mergeable")).isNull();
        assertThat(pending).containsEntry("mergeableState", "unknown");
    }

    // --- commit status ----------------------------------------------------------------------------

    private static String runs(String... statusAndConclusion) {
        List<String> list = new ArrayList<>();
        for (String entry : statusAndConclusion) {
            String[] parts = entry.split("/");
            list.add("{\"status\":\"" + parts[0] + "\",\"conclusion\":"
                    + (parts.length > 1 ? "\"" + parts[1] + "\"" : "null") + "}");
        }
        return "{\"total_count\":" + list.size() + ",\"check_runs\":[" + String.join(",", list) + "]}";
    }

    private static void stubCommit(String ref, String statusState, int statusCount, String checkRuns) {
        stub(
                get(urlPathEqualTo(REPO + "/commits/" + ref + "/status")),
                200,
                "{\"state\":\"" + statusState + "\",\"sha\":\"6dcb09b\",\"total_count\":" + statusCount
                        + ",\"statuses\":[]}");
        stub(get(urlPathEqualTo(REPO + "/commits/" + ref + "/check-runs")), 200, checkRuns);
    }

    @Test
    void commitStatusCombinesStatusesAndCheckRuns() {
        record Case(
                String name, String statusState, int statusCount, String checkRuns, String overall, String checks) {}
        List<Case> cases = List.of(
                new Case(
                        "c1",
                        "success",
                        2,
                        runs("completed/success", "completed/neutral", "completed/skipped"),
                        "success",
                        "success"),
                new Case("c2", "pending", 0, runs(), "none", "none"),
                new Case("c3", "pending", 2, runs("completed/success"), "pending", "success"),
                new Case("c4", "success", 1, runs("completed/success", "in_progress"), "pending", "pending"),
                new Case("c5", "success", 1, runs("completed/success", "completed/failure"), "failure", "failure"),
                new Case("c6", "failure", 1, runs(), "failure", "none"),
                new Case("c7", "pending", 0, runs("completed/success"), "success", "success"),
                new Case("c8", "success", 1, runs("queued", "completed/timed_out"), "failure", "failure"),
                new Case("c9", "error", 1, runs("completed/success"), "failure", "success"));
        for (Case c : cases) {
            stubCommit(c.name(), c.statusState(), c.statusCount(), c.checkRuns());
            Map<String, Object> result = run(GithubAction.COMMIT_STATUS, "ref", c.name());
            assertThat(result)
                    .as(c.name())
                    .containsEntry("overallState", c.overall())
                    .containsEntry("checksState", c.checks());
        }
    }

    @Test
    void everyFailingConclusionCountsAsFailing() {
        for (String conclusion :
                List.of("failure", "timed_out", "cancelled", "action_required", "startup_failure", "stale")) {
            stubCommit("f-" + conclusion, "success", 1, runs("completed/" + conclusion));
            assertThat(run(GithubAction.COMMIT_STATUS, "ref", "f-" + conclusion))
                    .as(conclusion)
                    .containsEntry("checkRunsFailing", 1L)
                    .containsEntry("overallState", "failure");
        }
    }

    @Test
    void commitStatusReportsCountsAndTheSha() {
        stubCommit("main", "success", 3, runs("completed/success", "completed/failure", "in_progress", "queued"));
        assertThat(run(GithubAction.COMMIT_STATUS, "ref", "main"))
                .containsEntry("statusState", "success")
                .containsEntry("statusCount", 3L)
                .containsEntry("checkRunsTotal", 4L)
                .containsEntry("checkRunsFailing", 1L)
                .containsEntry("checkRunsPending", 2L)
                .containsEntry("sha", "6dcb09b");
    }

    @Test
    void commitStatusReadsEveryPageOfCheckRuns() {
        String first = "{\"total_count\":150,\"check_runs\":["
                + "{\"status\":\"completed\",\"conclusion\":\"success\"},".repeat(99)
                + "{\"status\":\"completed\",\"conclusion\":\"success\"}]}";
        String second = "{\"total_count\":150,\"check_runs\":["
                + "{\"status\":\"completed\",\"conclusion\":\"success\"},".repeat(49)
                + "{\"status\":\"completed\",\"conclusion\":\"failure\"}]}";
        stub(
                get(urlPathEqualTo(REPO + "/commits/paged/status")),
                200,
                "{\"state\":\"success\",\"sha\":\"s\",\"total_count\":1}");
        stub(get(urlPathEqualTo(REPO + "/commits/paged/check-runs")).withQueryParam("page", equalTo("1")), 200, first);
        stub(get(urlPathEqualTo(REPO + "/commits/paged/check-runs")).withQueryParam("page", equalTo("2")), 200, second);

        assertThat(run(GithubAction.COMMIT_STATUS, "ref", "paged"))
                .containsEntry("checkRunsTotal", 150L)
                .containsEntry("checkRunsFailing", 1L)
                .containsEntry("overallState", "failure");
        GithubStub.SERVER.verify(2, getRequestedFor(urlPathEqualTo(REPO + "/commits/paged/check-runs")));
    }

    @Test
    void commitStatusFailsLoudlyWhenThereAreMoreCheckRunsThanItReads() {
        String page = "{\"total_count\":5000,\"check_runs\":["
                + "{\"status\":\"completed\",\"conclusion\":\"success\"},".repeat(99)
                + "{\"status\":\"completed\",\"conclusion\":\"success\"}]}";
        stub(
                get(urlPathEqualTo(REPO + "/commits/huge/status")),
                200,
                "{\"state\":\"success\",\"sha\":\"s\",\"total_count\":1}");
        stub(get(urlPathEqualTo(REPO + "/commits/huge/check-runs")), 200, page);
        assertThatThrownBy(() -> run(GithubAction.COMMIT_STATUS, "ref", "huge"))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("5000 check runs");
    }

    @Test
    void commitStatusEncodesSlashesOfBranchNamesAndRefusesDotSegments() {
        stub(
                get(urlPathEqualTo(REPO + "/commits/feature%2Fx/status")),
                200,
                "{\"state\":\"success\",\"sha\":\"s\",\"total_count\":1}");
        stub(get(urlPathEqualTo(REPO + "/commits/feature%2Fx/check-runs")), 200, runs("completed/success"));
        assertThat(run(GithubAction.COMMIT_STATUS, "ref", "feature/x")).containsEntry("overallState", "success");
        assertThatThrownBy(() -> run(GithubAction.COMMIT_STATUS, "ref", ".."))
                .hasMessageContaining("not a valid reference");
    }

    // --- workflows and releases -------------------------------------------------------------------

    @Test
    void workflowDispatchSendsRefAndStringInputs() {
        stub(post(urlEqualTo(REPO + "/actions/workflows/deploy.yml/dispatches")), 204, "");
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("environment", "staging");
        inputs.put("replicas", 3);
        inputs.put("dryRun", false);

        Map<String, Object> result =
                run(GithubAction.WORKFLOW_DISPATCH, "workflowId", "deploy.yml", "ref", "main", "inputs", inputs);

        assertThat(result).containsEntry("dispatched", true).containsEntry("status", 204L);
        GithubStub.SERVER.verify(
                postRequestedFor(urlEqualTo(REPO + "/actions/workflows/deploy.yml/dispatches"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"ref\":\"main\",\"inputs\":{\"environment\":\"staging\",\"replicas\":\"3\",\"dryRun\":\"false\"}}")));
    }

    @Test
    void workflowDispatchAcceptsInputsAsJsonTextAndNoInputs() {
        stub(post(urlEqualTo(REPO + "/actions/workflows/12345/dispatches")), 204, "");
        run(GithubAction.WORKFLOW_DISPATCH, "workflowId", "12345", "ref", "refs/tags/v1", "inputs", "{\"a\":\"b\"}");
        run(GithubAction.WORKFLOW_DISPATCH, "workflowId", "12345", "ref", "main");
        GithubStub.SERVER.verify(
                1,
                postRequestedFor(urlEqualTo(REPO + "/actions/workflows/12345/dispatches"))
                        .withRequestBody(equalToJson("{\"ref\":\"refs/tags/v1\",\"inputs\":{\"a\":\"b\"}}")));
        GithubStub.SERVER.verify(
                1,
                postRequestedFor(urlEqualTo(REPO + "/actions/workflows/12345/dispatches"))
                        .withRequestBody(equalToJson("{\"ref\":\"main\"}")));
    }

    @Test
    void workflowDispatchRejectsInputsGithubCannotTake() {
        assertThatThrownBy(() -> run(
                        GithubAction.WORKFLOW_DISPATCH,
                        "workflowId",
                        "w.yml",
                        "ref",
                        "main",
                        "inputs",
                        Map.of("nested", Map.of("a", "b"))))
                .hasMessageContaining("entry 'nested' must be a text, number or boolean");
        assertThatThrownBy(() -> run(
                        GithubAction.WORKFLOW_DISPATCH, "workflowId", "w.yml", "ref", "main", "inputs", List.of("a")))
                .hasMessageContaining("parameter 'inputs' must be a map or a JSON object");
        assertThatThrownBy(() -> run(GithubAction.WORKFLOW_DISPATCH, "workflowId", "..", "ref", "main"))
                .hasMessageContaining("workflowId");
        assertThatThrownBy(() -> run(GithubAction.WORKFLOW_DISPATCH, "ref", "main"))
                .hasMessageContaining("'workflowId' is required");
    }

    @Test
    void releaseCreateSendsTheDocumentedFields() {
        stub(
                post(urlEqualTo(REPO + "/releases")),
                201,
                "{\"id\":1,\"tag_name\":\"v1.0.0\",\"name\":\"v1.0.0\","
                        + "\"draft\":false,\"prerelease\":true,\"html_url\":\"https://github.com/acme/platform/releases/tag/v1.0.0\"}");

        Map<String, Object> result = run(
                GithubAction.RELEASE_CREATE,
                "tagName",
                "v1.0.0",
                "targetCommitish",
                "master",
                "name",
                "v1.0.0",
                "body",
                "Description of the release",
                "prerelease",
                true,
                "generateReleaseNotes",
                true);

        assertThat(result)
                .containsEntry("releaseId", 1L)
                .containsEntry("tagName", "v1.0.0")
                .containsEntry("prerelease", true)
                .containsEntry("draft", false)
                .containsEntry("htmlUrl", "https://github.com/acme/platform/releases/tag/v1.0.0");
        GithubStub.SERVER.verify(
                postRequestedFor(urlEqualTo(REPO + "/releases"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"tag_name\":\"v1.0.0\",\"target_commitish\":\"master\",\"name\":\"v1.0.0\","
                                                + "\"body\":\"Description of the release\",\"prerelease\":true,\"generate_release_notes\":true}")));
        assertThatThrownBy(() -> run(GithubAction.RELEASE_CREATE)).hasMessageContaining("'tagName' is required");
    }

    // --- BPMN errors and class-level invariants ---------------------------------------------------

    @Test
    void aSelectedFailureBecomesABpmnErrorAndOthersStayExceptions() {
        stub(
                post(urlEqualTo(REPO + "/releases")),
                422,
                "{\"message\":\"Validation Failed\",\"errors\":[{\"resource\":\"Release\",\"code\":\"already_exists\",\"field\":\"tag_name\"}]}");

        assertThatThrownBy(() -> run(GithubAction.RELEASE_CREATE, "tagName", "v1", "bpmnErrorOn", "unprocessable"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("GITHUB_UNPROCESSABLE");
                    assertThat(e.getMessage()).contains("HTTP 422").contains("tag_name: already_exists");
                });
        assertThatThrownBy(
                        () -> run(GithubAction.RELEASE_CREATE, "tagName", "v1", "bpmnErrorOn", "NOT_FOUND, conflict"))
                .isInstanceOf(GithubApiException.class);
        assertThatThrownBy(() -> run(GithubAction.RELEASE_CREATE, "tagName", "v1"))
                .isInstanceOf(GithubApiException.class);
    }

    @Test
    void everyKindIsSelectableWithItsOwnCode() {
        for (Object[] row : new Object[][] {
            {400, "BAD_REQUEST"}, {403, "FORBIDDEN"}, {404, "NOT_FOUND"}, {409, "CONFLICT"}, {422, "UNPROCESSABLE"}
        }) {
            GithubStub.reset();
            stub(get(urlEqualTo(REPO + "/pulls/5")), (Integer) row[0], "{\"message\":\"Nope\"}");
            assertThatThrownBy(() -> run(GithubAction.PR_GET, "pullNumber", 5, "bpmnErrorOn", row[1]))
                    .isInstanceOfSatisfying(
                            BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GITHUB_" + row[1]));
        }
    }

    @Test
    void aRateLimitIsNeverABpmnErrorEvenWhenForbiddenIsSelected() {
        stub(get(urlEqualTo(REPO + "/pulls/5")), 403, "{\"message\":\"You have exceeded a secondary rate limit\"}");
        assertThatThrownBy(() -> run(GithubAction.PR_GET, "pullNumber", 5, "bpmnErrorOn", "FORBIDDEN,NOT_FOUND"))
                .isInstanceOf(GithubRateLimitedException.class);
    }

    @Test
    void unknownBpmnErrorKindsAreRefusedBeforeAnyCall() {
        assertThatThrownBy(() -> run(GithubAction.PR_GET, "pullNumber", 5, "bpmnErrorOn", "TEAPOT"))
                .hasMessageContaining("unknown value")
                .hasMessageContaining("NOT_FOUND");
        assertThat(GithubStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void everyOperationFailsWithAGithubExceptionForMissingParameters() {
        for (GithubAction action : GithubAction.values()) {
            assertThatThrownBy(() -> action.execute(registry, Map.of()))
                    .as(action.id())
                    .isInstanceOf(GithubException.class)
                    .hasMessageContaining(action.id());
        }
        assertThat(GithubStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void anUnknownAccountFailsBeforeAnyCall() {
        assertThatThrownBy(() -> run(GithubAction.PR_GET, "account", "nope", "pullNumber", 1))
                .hasMessageContaining("Unknown GitHub account");
    }

    @Test
    void unknownParameterNamesAreRejectedBeforeAnyCall() {
        assertThatThrownBy(() -> run(GithubAction.ISSUE_CREATE, "title", "t", "lables", "bug"))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("github-issue-create: unknown parameter 'lables'")
                .hasMessageContaining("labels")
                .hasMessageContaining("bpmnErrorOn");
        assertThatThrownBy(() -> run(GithubAction.PR_GET, "pullNumber", 1, "resultPrefix", "x"))
                .hasMessageContaining("unknown parameter 'resultPrefix'");
        assertThat(GithubStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void everyOperationAcceptsExactlyItsDocumentedParameters() {
        // the class-level invariant behind the README table: a parameter named there is accepted, any other is not
        for (GithubAction action : GithubAction.values()) {
            assertThatThrownBy(() -> action.execute(registry, Map.of("surelyNotAParameter", "x")))
                    .as(action.id())
                    .hasMessageContaining("unknown parameter 'surelyNotAParameter'");
        }
    }

    @Test
    void anAnswerMissingAFieldTheResultNeedsFailsInsteadOfFabricatingAValue() {
        stub(
                post(urlEqualTo(REPO + "/releases")),
                201,
                "{\"id\":1,\"tag_name\":\"v1\",\"html_url\":\"https://github.com/x\",\"prerelease\":false}");
        assertThatThrownBy(() -> run(GithubAction.RELEASE_CREATE, "tagName", "v1"))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("no 'draft'");

        stub(
                post(urlEqualTo(REPO + "/pulls")),
                201,
                "{\"id\":1,\"number\":2,\"state\":\"open\",\"html_url\":\"https://github.com/x\",\"head\":{\"sha\":\"s\"}}");
        assertThatThrownBy(() -> run(GithubAction.PR_CREATE, "title", "t", "head", "h", "base", "b"))
                .hasMessageContaining("no 'draft'");

        stub(post(urlEqualTo(REPO + "/issues")), 201, "{\"id\":1,\"number\":2,\"state\":\"open\"}");
        assertThatThrownBy(() -> run(GithubAction.ISSUE_CREATE, "title", "t")).hasMessageContaining("no 'html_url'");

        stub(
                post(urlEqualTo(REPO + "/pulls")),
                201,
                "{\"id\":1,\"number\":2,\"state\":\"open\",\"draft\":false,\"html_url\":\"https://github.com/x\"}");
        assertThatThrownBy(() -> run(GithubAction.PR_CREATE, "title", "t", "head", "h", "base", "b"))
                .hasMessageContaining("no 'head.sha'");
    }

    @Test
    void aReleaseWithoutANameKeepsItsNullAsTheOneDocumentedNullableResult() {
        stub(
                post(urlEqualTo(REPO + "/releases")),
                201,
                "{\"id\":1,\"tag_name\":\"v1\",\"name\":null,"
                        + "\"html_url\":\"https://github.com/x\",\"draft\":true,\"prerelease\":false}");
        Map<String, Object> result = run(GithubAction.RELEASE_CREATE, "tagName", "v1", "draft", true);
        assertThat(result).containsKey("name").containsEntry("draft", true).containsEntry("prerelease", false);
        assertThat(result.get("name")).isNull();
    }

    @Test
    void delegatesTolerateUnknownNamesBecauseTheyReadEveryLocalVariable() {
        stub(
                post(urlEqualTo(REPO + "/issues/7/comments")),
                201,
                "{\"id\":1,\"html_url\":\"https://github.com/acme/platform/issues/7#c1\"}");
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("issueNumber", 7);
        parameters.put("body", "hi");
        parameters.put("loopCounter", 0);
        parameters.put("nrOfInstances", 3);
        assertThat(GithubAction.ISSUE_COMMENT.executeLenient(registry, parameters))
                .containsEntry("commentId", 1L);
        assertThatThrownBy(() -> GithubAction.ISSUE_COMMENT.execute(registry, parameters))
                .hasMessageContaining("unknown parameter 'loopCounter'");
    }

    @Test
    void credentialAndEndpointNamesFailForConnectorsAndDelegatesAlike() {
        for (String name :
                List.of("token", "Token", "url", "baseUrl", "apiKey", "password", "authorization", "privateKey")) {
            Map<String, Object> parameters = Map.of("pullNumber", 1, name, "x");
            assertThatThrownBy(() -> GithubAction.PR_GET.execute(registry, parameters))
                    .as(name)
                    .hasMessageContaining("is not accepted")
                    .hasMessageNotContaining("known parameters");
            assertThatThrownBy(() -> GithubAction.PR_GET.executeLenient(registry, parameters))
                    .as(name + " (delegate)")
                    .hasMessageContaining("is not accepted");
        }
        assertThat(GithubStub.SERVER.getAllServeEvents()).isEmpty();
    }
}
