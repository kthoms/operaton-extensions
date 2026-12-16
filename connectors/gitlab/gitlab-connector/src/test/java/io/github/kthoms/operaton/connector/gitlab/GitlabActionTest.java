/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation against the stubbed API: exact request bodies and paths, results, parameter validation, the
 * pipeline wait and the BPMN error mapping. Request and response shapes are the examples of the GitLab REST
 * reference (API v4), cited per operation in {@link GitlabAction}.
 */
class GitlabActionTest {

    private static final String PROJECT = GitlabStub.PROJECT;

    private final RecordingSleeper sleeper = new RecordingSleeper();
    private final GitlabAccountRegistry registry = new GitlabAccountRegistry(
            Map.of("acme", GitlabStub.token()), null, sleeper, new MutableClock(Instant.parse("2026-12-06T10:00:00Z")));

    @BeforeEach
    void reset() {
        GitlabStub.reset();
    }

    private Map<String, Object> run(GitlabAction action, Object... keysAndValues) {
        return action.execute(registry, params(keysAndValues));
    }

    private static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return parameters;
    }

    private static void stub(MappingBuilder mapping, int status, String body) {
        GitlabStub.SERVER.stubFor(
                mapping.willReturn(aResponse().withStatus(status).withBody(body)));
    }

    private static final String ISSUE =
            "{\"id\":11,\"iid\":42,\"state\":\"opened\",\"web_url\":\"https://gitlab.example.com/acme/platform/-/issues/42\"}";

    // --- issues -----------------------------------------------------------------------------------

    @Test
    void issueCreateSendsTheDocumentedBodyAndMapsTheResult() {
        stub(post(urlEqualTo(PROJECT + "/issues")), 201, ISSUE);

        Map<String, Object> result = run(
                GitlabAction.ISSUE_CREATE,
                "title",
                "Release \"1.2\" blocked",
                "description",
                "Checks are red",
                "labels",
                "release, blocked",
                "assigneeIds",
                "5;6",
                "confidential",
                true,
                "milestoneId",
                9);

        assertThat(result)
                .containsEntry("iid", 42L)
                .containsEntry("issueId", 11L)
                .containsEntry("webUrl", "https://gitlab.example.com/acme/platform/-/issues/42")
                .containsEntry("state", "opened");
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/issues"))
                .withRequestBody(
                        equalToJson("{\"title\":\"Release \\\"1.2\\\" blocked\",\"description\":\"Checks are red\","
                                + "\"labels\":\"release,blocked\",\"assignee_ids\":[5,6],\"confidential\":true,"
                                + "\"milestone_id\":9}")));
    }

    @Test
    void issueCreateWithOnlyATitleSendsOnlyTheTitle() {
        stub(post(urlEqualTo(PROJECT + "/issues")), 201, ISSUE);
        run(GitlabAction.ISSUE_CREATE, "title", "t");
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/issues"))
                .withRequestBody(equalToJson("{\"title\":\"t\"}", false, false)));
    }

    @Test
    void theProjectParameterOverridesTheDefaultByNumericIdOrEncodedPath() {
        stub(post(urlEqualTo(GitlabStub.API + "/projects/77/issues")), 201, ISSUE);
        stub(post(urlEqualTo(GitlabStub.API + "/projects/group%2Fsub%2Fapp/issues")), 201, ISSUE);

        run(GitlabAction.ISSUE_CREATE, "project", "77", "title", "t");
        run(GitlabAction.ISSUE_CREATE, "project", "group/sub/app", "title", "t");

        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(GitlabStub.API + "/projects/77/issues")));
        GitlabStub.SERVER.verify(
                1, postRequestedFor(urlEqualTo(GitlabStub.API + "/projects/group%2Fsub%2Fapp/issues")));
    }

    @Test
    void issueUpdateSendsPutWithOnlyTheGivenFields() {
        stub(put(urlEqualTo(PROJECT + "/issues/42")), 200, ISSUE.replace("opened", "closed"));

        Map<String, Object> result =
                run(GitlabAction.ISSUE_UPDATE, "issueIid", 42, "title", "Unblocked", "stateEvent", "close");

        assertThat(result).containsEntry("state", "closed").containsEntry("iid", 42L);
        GitlabStub.SERVER.verify(
                1,
                putRequestedFor(urlEqualTo(PROJECT + "/issues/42"))
                        .withRequestBody(equalToJson("{\"title\":\"Unblocked\",\"state_event\":\"close\"}")));
    }

    @Test
    void issueUpdateCanClearLabelsAndAssignees() {
        stub(put(urlEqualTo(PROJECT + "/issues/42")), 200, ISSUE);

        run(GitlabAction.ISSUE_UPDATE, "issueIid", 42, "labels", "", "assigneeIds", "");

        GitlabStub.SERVER.verify(putRequestedFor(urlEqualTo(PROJECT + "/issues/42"))
                .withRequestBody(equalToJson("{\"labels\":\"\",\"assignee_ids\":[0]}")));
    }

    @Test
    void issueUpdateWithNothingToUpdateFailsBeforeTheCall() {
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_UPDATE, "issueIid", 42))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("nothing to update");
        assertThat(GitlabStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void parametersAreValidatedBeforeAnyCall() {
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE))
                .hasMessageContaining("gitlab-issue-create: parameter 'title' is required");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_UPDATE, "title", "t"))
                .hasMessageContaining("parameter 'issueIid' is required");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_UPDATE, "issueIid", 0, "title", "t"))
                .hasMessageContaining("must be a positive number");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_UPDATE, "issueIid", "abc", "title", "t"))
                .hasMessageContaining("must be a whole number");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_UPDATE, "issueIid", 1, "stateEvent", "delete"))
                .hasMessageContaining("parameter 'stateEvent' must be one of [close, reopen]");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "title", "t", "assigneeIds", "5,x"))
                .hasMessageContaining("parameter 'assigneeIds' must be a list of positive whole numbers");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "title", "t", "confidential", "maybe"))
                .hasMessageContaining("must be a boolean");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "title", "x".repeat(1024 * 1024 + 1)))
                .hasMessageContaining("longer than the allowed");
        assertThat(GitlabStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void aHostileProjectNeverReachesTheUrl() {
        for (String project :
                new String[] {"acme/../admin", "acme/platform?x=1", "acme platform", "..", "a/./b", "%2e%2e"}) {
            assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "project", project, "title", "t"))
                    .as(project)
                    .isInstanceOf(GitlabException.class)
                    .hasMessageContaining("parameter 'project'");
        }
        assertThat(GitlabStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void noProjectGivenAndNoDefaultFailsLoudly() {
        GitlabAccountConfig config = GitlabStub.token();
        config.setDefaultProject(null);
        GitlabAccountRegistry noDefault = new GitlabAccountRegistry(Map.of("acme", config), null);
        assertThatThrownBy(() -> GitlabAction.ISSUE_CREATE.execute(noDefault, params("title", "t")))
                .hasMessageContaining("no 'project' given and the account has no default-project");
    }

    // --- comments and merge requests -----------------------------------------------------------------

    @Test
    void commentCreateAddsANoteToAnIssueOrAMergeRequest() {
        stub(post(urlEqualTo(PROJECT + "/issues/42/notes")), 201, "{\"id\":501,\"body\":\"x\"}");
        stub(post(urlEqualTo(PROJECT + "/merge_requests/7/notes")), 201, "{\"id\":502,\"body\":\"x\"}");

        Map<String, Object> onIssue =
                run(GitlabAction.COMMENT_CREATE, "targetType", "issue", "targetIid", 42, "body", "Checks are red");
        Map<String, Object> onMr =
                run(GitlabAction.COMMENT_CREATE, "targetType", "merge_request", "targetIid", 7, "body", "LGTM");

        assertThat(onIssue).containsEntry("noteId", 501L).containsEntry("targetType", "issue");
        assertThat(onMr).containsEntry("noteId", 502L).containsEntry("targetIid", 7L);
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/issues/42/notes"))
                .withRequestBody(equalToJson("{\"body\":\"Checks are red\"}")));
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/merge_requests/7/notes"))
                .withRequestBody(equalToJson("{\"body\":\"LGTM\"}")));
        assertThatThrownBy(() -> run(GitlabAction.COMMENT_CREATE, "targetType", "commit", "targetIid", 1, "body", "b"))
                .hasMessageContaining("parameter 'targetType' must be one of [issue, merge_request]");
    }

    @Test
    void mrCreateSendsTheDocumentedBody() {
        stub(
                post(urlEqualTo(PROJECT + "/merge_requests")),
                201,
                "{\"id\":31,\"iid\":7,\"state\":\"opened\",\"draft\":true,"
                        + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/merge_requests/7\"}");

        Map<String, Object> result = run(
                GitlabAction.MR_CREATE,
                "sourceBranch",
                "release-1.2.0",
                "targetBranch",
                "main",
                "title",
                "Bump to 1.2.0",
                "draft",
                true,
                "removeSourceBranch",
                true,
                "squash",
                "true",
                "labels",
                "release",
                "assigneeIds",
                java.util.List.of(5));

        assertThat(result)
                .containsEntry("iid", 7L)
                .containsEntry("mergeRequestId", 31L)
                .containsEntry("draft", true)
                .containsEntry("state", "opened");
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/merge_requests"))
                .withRequestBody(equalToJson("{\"source_branch\":\"release-1.2.0\",\"target_branch\":\"main\","
                        + "\"title\":\"Draft: Bump to 1.2.0\",\"remove_source_branch\":true,\"squash\":true,"
                        + "\"labels\":\"release\",\"assignee_ids\":[5]}")));
    }

    @Test
    void mrCreateDoesNotPrefixATitleThatIsAlreadyADraft() {
        stub(
                post(urlEqualTo(PROJECT + "/merge_requests")),
                201,
                "{\"id\":31,\"iid\":7,\"state\":\"opened\",\"draft\":true,\"web_url\":\"https://x/mr/7\"}");
        run(GitlabAction.MR_CREATE, "sourceBranch", "a", "targetBranch", "b", "title", "Draft: Already", "draft", true);
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/merge_requests"))
                .withRequestBody(
                        equalToJson("{\"source_branch\":\"a\",\"target_branch\":\"b\",\"title\":\"Draft: Already\"}")));
    }

    // --- pipelines ------------------------------------------------------------------------------------

    private static String pipeline(long id, String status) {
        return "{\"id\":" + id + ",\"status\":\"" + status + "\",\"ref\":\"main\",\"sha\":\"abc123\","
                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/pipelines/" + id + "\"}";
    }

    private static void pipelineSequence(String... statuses) {
        String state = Scenario.STARTED;
        for (int i = 0; i < statuses.length; i++) {
            String next = "poll-" + (i + 1);
            GitlabStub.SERVER.stubFor(get(urlEqualTo(PROJECT + "/pipelines/9"))
                    .inScenario("pipeline")
                    .whenScenarioStateIs(state)
                    .willReturn(aResponse().withStatus(200).withBody(pipeline(9, statuses[i])))
                    .willSetStateTo(i == statuses.length - 1 ? state : next));
            state = next;
        }
    }

    @Test
    void pipelineRunWithoutAWaitTriggersAndReturnsAtOnce() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "created"));

        Map<String, Object> result = run(
                GitlabAction.PIPELINE_RUN, "ref", "main", "variables", Map.of("VERSION", "1.2.0", "DRY_RUN", false));

        assertThat(result)
                .containsEntry("pipelineId", 9L)
                .containsEntry("status", "created")
                .containsEntry("ref", "main")
                .containsEntry("sha", "abc123")
                .containsEntry("finished", false)
                .containsEntry("successful", false)
                .containsEntry("webUrl", "https://gitlab.example.com/acme/platform/-/pipelines/9")
                .doesNotContainKey("failedJobs");
        GitlabStub.SERVER.verify(
                1,
                postRequestedFor(urlEqualTo(PROJECT + "/pipeline"))
                        .withRequestBody(equalToJson(
                                "{\"ref\":\"main\",\"variables\":["
                                        + "{\"key\":\"VERSION\",\"value\":\"1.2.0\",\"variable_type\":\"env_var\"},"
                                        + "{\"key\":\"DRY_RUN\",\"value\":\"false\",\"variable_type\":\"env_var\"}]}",
                                true,
                                false)));
        GitlabStub.SERVER.verify(0, getRequestedFor(urlPathEqualTo(PROJECT + "/pipelines/9")));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void pipelineRunTakesVariablesAsAJsonObjectText() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "created"));
        run(GitlabAction.PIPELINE_RUN, "ref", "main", "variables", "{\"A\":\"1\"}");
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/pipeline"))
                .withRequestBody(equalToJson("{\"ref\":\"main\",\"variables\":[{\"key\":\"A\",\"value\":\"1\","
                        + "\"variable_type\":\"env_var\"}]}")));
    }

    @Test
    void pipelineRunPollsUntilTheSuccessAndSleepsTheInterval() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        pipelineSequence("running", "running", "success");

        Map<String, Object> result =
                run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT1M", "pollInterval", "PT5S");

        assertThat(result)
                .containsEntry("status", "success")
                .containsEntry("finished", true)
                .containsEntry("successful", true);
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5));
        GitlabStub.SERVER.verify(3, getRequestedFor(urlEqualTo(PROJECT + "/pipelines/9")));
    }

    @Test
    void pipelineRunUsesTheAccountsPollIntervalByDefault() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        pipelineSequence("success");
        run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT1M");
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void pipelineRunThatTimesOutReturnsTheLastStatusNotAFailure() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        pipelineSequence("running");

        Map<String, Object> result =
                run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT3S", "pollInterval", "PT2S");

        assertThat(result).containsEntry("status", "running").containsEntry("finished", false);
        // 2s + the remaining 1s: the wait never exceeds the timeout
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(1));
        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(PROJECT + "/pipeline")));
    }

    @Test
    void pipelineRunThatFindsAFailedPipelineNamesTheFailedJobsButDoesNotFail() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        pipelineSequence("failed");
        stub(
                get(urlPathEqualTo(PROJECT + "/pipelines/9/jobs")),
                200,
                "[{\"name\":\"unit-tests\",\"status\":\"failed\"},{\"name\":\"lint<script>\",\"status\":\"failed\"}]");

        Map<String, Object> result = run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT1M");

        assertThat(result)
                .containsEntry("status", "failed")
                .containsEntry("finished", true)
                .containsEntry("successful", false)
                .containsEntry("failedJobs", List.of("unit-tests", "lint?script?"))
                .containsEntry("failedJobsJson", "[\"unit-tests\",\"lint?script?\"]")
                .containsEntry("failedJobCount", 2L);
        GitlabStub.SERVER.verify(getRequestedFor(urlPathEqualTo(PROJECT + "/pipelines/9/jobs"))
                .withQueryParam("scope[]", com.github.tomakehurst.wiremock.client.WireMock.equalTo("failed")));
    }

    @Test
    void aReadThatFailsWhileWaitingEndsTheWaitWithTheLastStatusAfterTheEffectWasConfirmed() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 404, "{\"message\":\"404 Not Found\"}");

        Map<String, Object> result = run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT1M");

        assertThat(result).containsEntry("status", "pending").containsEntry("finished", false);
        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(PROJECT + "/pipeline")));
    }

    @Test
    void aPipelineThatGitlabCreatedButAnswersWithoutABodyHasNullResultsNotMissingOnes() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, "");
        Map<String, Object> result = run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT1M");
        assertThat(result)
                .containsOnlyKeys("pipelineId", "webUrl", "status", "ref", "sha", "finished", "successful")
                .containsEntry("pipelineId", null)
                .containsEntry("status", null)
                .containsEntry("finished", null);
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aCreateThatGitlabConfirmedWithAnUnreadableAnswerHasNullResultsNotMissingOnes() {
        stub(post(urlEqualTo(PROJECT + "/issues")), 201, "{\"iid\":\"not-a-number\",\"web_url\":\"u\"}");
        stub(post(urlEqualTo(PROJECT + "/issues/1/notes")), 201, "[]");
        stub(post(urlEqualTo(PROJECT + "/merge_requests")), 201, "<html>created</html>");

        assertThat(run(GitlabAction.ISSUE_CREATE, "title", "t"))
                .containsOnlyKeys("iid", "issueId", "webUrl", "state")
                .containsEntry("iid", null)
                .containsEntry("webUrl", "u");
        assertThat(run(GitlabAction.COMMENT_CREATE, "targetType", "issue", "targetIid", 1, "body", "b"))
                .containsEntry("noteId", null)
                .containsEntry("targetIid", 1L);
        assertThat(run(GitlabAction.MR_CREATE, "sourceBranch", "a", "targetBranch", "b", "title", "t"))
                .containsOnlyKeys("iid", "mergeRequestId", "webUrl", "state", "draft")
                .containsEntry("iid", null);
    }

    @Test
    void aJobsAnswerThatIsNotAnArrayOfObjectsDoesNotFailAPipelineRunThatGitlabCreated() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "failed"));
        stub(get(urlPathEqualTo(PROJECT + "/pipelines/9/jobs")), 200, "[\"x\", 1]");

        Map<String, Object> result = run(GitlabAction.PIPELINE_RUN, "ref", "main");

        assertThat(result).containsEntry("status", "failed").doesNotContainKey("failedJobs");
        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(PROJECT + "/pipeline")));
    }

    @Test
    void aJobsAnswerThatIsNotAnArrayOfObjectsFailsAPipelineGetWithTheConnectorsException() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 200, pipeline(9, "failed"));
        stub(get(urlPathEqualTo(PROJECT + "/pipelines/9/jobs")), 200, "[\"x\"]");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", 9))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("expected a JSON array of objects");
    }

    @Test
    void anInterruptWhileWaitingEndsTheWaitWithTheLastStatusAndKeepsTheInterruptFlag() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        Sleeper interrupted = duration -> {
            throw new InterruptedException("engine shutdown");
        };
        GitlabAccountRegistry interruptible = new GitlabAccountRegistry(
                Map.of("acme", GitlabStub.token()), null, interrupted, new MutableClock(Instant.now()));
        try {
            Map<String, Object> result =
                    GitlabAction.PIPELINE_RUN.execute(interruptible, params("ref", "main", "waitTimeout", "PT1M"));

            assertThat(result).containsEntry("status", "pending").containsEntry("finished", false);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(PROJECT + "/pipeline")));
        } finally {
            Thread.interrupted(); // clear the flag for the other tests
            interruptible.close();
        }
    }

    @Test
    void aListGivenAsTextMustNotHaveBlankEntries() {
        for (String labels : new String[] {"a,,b", "a;", ",a", "a, ,b"}) {
            assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "title", "t", "labels", labels))
                    .as(labels)
                    .hasMessageContaining("parameter 'labels' must not contain blank entries");
        }
        assertThatThrownBy(
                        () -> run(GitlabAction.ISSUE_CREATE, "title", "t", "labels", java.util.Arrays.asList("a", " ")))
                .hasMessageContaining("must not contain blank entries");
        assertThat(GitlabStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void anUpdateWithAnUnreadableAnswerFailsLoudlyBecauseARetryIsHarmless() {
        stub(put(urlEqualTo(PROJECT + "/issues/42")), 200, "{\"iid\":42}");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_UPDATE, "issueIid", 42, "title", "t"))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("gitlab-issue-update: the GitLab answer has no 'id'");
    }

    @Test
    void aRefusedCreationFailsLoudlyAndNamesNoWait() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 400, "{\"message\":{\"base\":[\"Reference not found\"]}}");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_RUN, "ref", "nope", "waitTimeout", "PT1M"))
                .isInstanceOfSatisfying(GitlabApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(400);
                    assertThat(e.getMessage())
                            .contains("POST /projects/{id}/pipeline")
                            .contains("base Reference not found");
                });
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void pipelineRunRefusesWaitsAndIntervalsOutOfBoundsBeforeTheCall() {
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT3M"))
                .hasMessageContaining("waitTimeout")
                .hasMessageContaining("max-pipeline-wait PT2M")
                .hasMessageContaining("gitlab-pipeline-get");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "-PT1S"))
                .hasMessageContaining("must not be negative");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "soon"))
                .hasMessageContaining("ISO-8601 duration");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_RUN, "ref", "main", "pollInterval", "PT0S"))
                .hasMessageContaining("between PT1S and PT5M");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_RUN, "ref", "main", "variables", Map.of("bad name", "x")))
                .hasMessageContaining("pipeline variable name");
        assertThat(GitlabStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void theWaitTimeoutBoundaryIsAcceptedAndZeroMeansNoWait() {
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        pipelineSequence("success");
        assertThat(run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT2M"))
                .containsEntry("status", "success");
        GitlabStub.reset();
        stub(post(urlEqualTo(PROJECT + "/pipeline")), 201, pipeline(9, "pending"));
        assertThat(run(GitlabAction.PIPELINE_RUN, "ref", "main", "waitTimeout", "PT0S"))
                .containsEntry("status", "pending");
    }

    @Test
    void pipelineGetReadsTheStatus() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 200, pipeline(9, "running"));
        assertThat(run(GitlabAction.PIPELINE_GET, "pipelineId", 9))
                .containsEntry("status", "running")
                .containsEntry("finished", false)
                .containsEntry("successful", false);
    }

    @Test
    void pipelineGetOfASuccessfulPipelineWithFailOnFailureReturnsNormally() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 200, pipeline(9, "success"));
        assertThat(run(GitlabAction.PIPELINE_GET, "pipelineId", 9, "failOnFailure", true))
                .containsEntry("successful", true);
    }

    @Test
    void pipelineGetFailsWithAnExceptionThatNamesTheFailedJobs() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 200, pipeline(9, "failed"));
        stub(
                get(urlPathEqualTo(PROJECT + "/pipelines/9/jobs")),
                200,
                "[{\"name\":\"integration-tests\"},{\"name\":\"deploy: staging\"}]");

        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", 9, "failOnFailure", true))
                .isInstanceOfSatisfying(GitlabPipelineFailedException.class, e -> {
                    assertThat(e.getPipelineId()).isEqualTo(9L);
                    assertThat(e.getStatus()).isEqualTo("failed");
                    assertThat(e.getFailedJobs()).containsExactly("integration-tests", "deploy: staging");
                    assertThat(e.getMessage())
                            .isEqualTo("gitlab-pipeline-get: pipeline 9 ended with status failed; "
                                    + "failed jobs: integration-tests, deploy: staging");
                });
    }

    @Test
    void pipelineGetWithoutFailOnFailureReportsAFailedPipelineAsAResult() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 200, pipeline(9, "failed"));
        stub(get(urlPathEqualTo(PROJECT + "/pipelines/9/jobs")), 200, "[{\"name\":\"build\"}]");
        assertThat(run(GitlabAction.PIPELINE_GET, "pipelineId", 9))
                .containsEntry("status", "failed")
                .containsEntry("failedJobs", List.of("build"));
    }

    @Test
    void aCanceledPipelineWithoutFailedJobsStillFailsWhenAsked() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 200, pipeline(9, "canceled"));
        stub(get(urlPathEqualTo(PROJECT + "/pipelines/9/jobs")), 200, "[]");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", 9, "failOnFailure", "true"))
                .isInstanceOf(GitlabPipelineFailedException.class)
                .hasMessage("gitlab-pipeline-get: pipeline 9 ended with status canceled");
    }

    @Test
    void aSkippedPipelineIsFinishedButNotAFailure() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 200, pipeline(9, "skipped"));
        assertThat(run(GitlabAction.PIPELINE_GET, "pipelineId", 9, "failOnFailure", true))
                .containsEntry("finished", true)
                .containsEntry("successful", false);
    }

    @Test
    void pipelineGetNeedsAPositivePipelineId() {
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET)).hasMessageContaining("'pipelineId' is required");
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", -1))
                .hasMessageContaining("must be a positive number");
    }

    // --- errors and BPMN errors ------------------------------------------------------------------------

    @Test
    void aSelectedFailureBecomesABpmnErrorWithTheCauseAndOthersStayExceptions() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 404, "{\"message\":\"404 Pipeline Not Found\"}");

        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", 9, "bpmnErrorOn", "not-found"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("GITLAB_NOT_FOUND");
                    assertThat(e.getMessage()).contains("404 Pipeline Not Found");
                    assertThat(e.getCause()).isInstanceOf(GitlabApiException.class);
                });
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", 9, "bpmnErrorOn", "CONFLICT"))
                .isInstanceOf(GitlabApiException.class)
                .isNotInstanceOf(BpmnError.class);
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", 9))
                .isInstanceOf(GitlabApiException.class);
    }

    @Test
    void anUnknownBpmnErrorKindFailsTheCall() {
        assertThatThrownBy(() -> run(GitlabAction.PIPELINE_GET, "pipelineId", 9, "bpmnErrorOn", "TEAPOT"))
                .hasMessageContaining("'bpmnErrorOn' has an unknown value");
    }

    @Test
    void aRateLimitIsNeverABpmnErrorWhateverIsSelected() {
        stub(get(urlEqualTo(PROJECT + "/pipelines/9")), 429, "{\"message\":\"Retry later\"}");
        GitlabAccountConfig config = GitlabStub.token();
        config.setMaxRetries(0);
        GitlabAccountRegistry strict =
                new GitlabAccountRegistry(Map.of("acme", config), null, sleeper, new MutableClock(Instant.now()));
        assertThatThrownBy(() -> GitlabAction.PIPELINE_GET.execute(
                        strict,
                        params(
                                "pipelineId",
                                9,
                                "bpmnErrorOn",
                                "BAD_REQUEST,FORBIDDEN,NOT_FOUND,CONFLICT,UNPROCESSABLE")))
                .isInstanceOf(GitlabRateLimitedException.class);
    }

    @Test
    void credentialsAndEndpointsAreRefusedAsParametersWithoutQuotingThem() {
        for (String name : new String[] {
            "token",
            "Token",
            "url",
            "baseUrl",
            "base-url",
            "headers",
            "password",
            "private-token",
            "PRIVATE_TOKEN",
            "authorization"
        }) {
            assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "title", "t", name, "glpat-secret-value"))
                    .as(name)
                    .isInstanceOf(GitlabException.class)
                    .hasMessageContaining("is not accepted")
                    .hasMessageNotContaining("glpat-secret-value");
        }
    }

    @Test
    void connectorsRejectUnknownParametersAndDelegatesTolerateThem() {
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "title", "t", "titel", "typo"))
                .hasMessageContaining("unknown parameter 'titel'")
                .hasMessageContaining("known parameters");
        stub(post(urlEqualTo(PROJECT + "/issues")), 201, ISSUE);
        assertThat(GitlabAction.ISSUE_CREATE.executeLenient(registry, params("title", "t", "loopCounter", 0)))
                .containsEntry("iid", 42L);
    }

    @Test
    void theTokenNeverAppearsInAFailureMessage() {
        stub(post(urlEqualTo(PROJECT + "/issues")), 401, "{\"message\":\"401 Unauthorized\"}");
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "title", "t"))
                .isInstanceOf(GitlabApiException.class)
                .hasMessageContaining("401 Unauthorized")
                .hasMessageNotContaining(GitlabStub.TOKEN);
    }

    @Test
    void anUnknownAccountNamesTheConfiguredOnesButNotTheTokens() {
        assertThatThrownBy(() -> run(GitlabAction.ISSUE_CREATE, "account", "other", "title", "t"))
                .hasMessageContaining("Unknown GitLab account")
                .hasMessageContaining("[acme]")
                .hasMessageNotContaining(GitlabStub.TOKEN);
    }
}
