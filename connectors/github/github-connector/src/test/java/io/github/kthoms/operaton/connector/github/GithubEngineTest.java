/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The connectors and the delegates inside a real embedded engine (H2, Connect plugin and {@link
 * GithubConnectorPlugin} from {@code operaton.cfg.xml}) against the stubbed API. The same ten
 * operations run once as connectors and once as delegates.
 */
class GithubEngineTest {

    static {
        // the engine configuration reads the stub server's port from a system property set by GithubStub
        GithubStub.url();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static final String REPO = "/repos/acme/platform";

    @BeforeEach
    void resetStubs() {
        GithubStub.reset();
    }

    private static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("github-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    private static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private static void stubFlow() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":11,\"number\":42,\"state\":\"open\","
                                + "\"html_url\":\"https://github.com/acme/platform/issues/42\"}")));
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues/42/comments"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":5,\"html_url\":\"https://github.com/acme/platform/issues/42#c5\"}")));
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues/42/labels"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("[{\"name\":\"release\"},{\"name\":\"blocked\"},{\"name\":\"urgent\"}]")));
        GithubStub.SERVER.stubFor(
                patch(urlEqualTo(REPO + "/issues/42"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withBody(
                                                "{\"id\":11,\"number\":42,\"state\":\"closed\",\"html_url\":\"https://github.com/acme/platform/issues/1\"}")));
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/pulls"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":7,\"number\":77,\"state\":\"open\",\"draft\":true,"
                                + "\"html_url\":\"https://github.com/acme/platform/pull/77\","
                                + "\"head\":{\"ref\":\"release-1.2.0\",\"sha\":\"abc123\"}}")));
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(REPO + "/pulls/77"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withBody(
                                                "{\"id\":7,\"number\":77,\"state\":\"open\",\"draft\":true,"
                                                        + "\"html_url\":\"https://github.com/acme/platform/pull/77\",\"merged\":false,\"mergeable\":true,\"mergeable_state\":\"clean\",\"title\":\"Bump\","
                                                        + "\"head\":{\"ref\":\"release-1.2.0\",\"sha\":\"abc123\"},\"base\":{\"ref\":\"main\"}}")));
        GithubStub.SERVER.stubFor(get(urlPathEqualTo(REPO + "/commits/abc123/status"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"state\":\"success\",\"sha\":\"abc123\",\"total_count\":1}")));
        GithubStub.SERVER.stubFor(
                get(urlPathEqualTo(REPO + "/commits/abc123/check-runs"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withBody(
                                                "{\"total_count\":2,\"check_runs\":["
                                                        + "{\"status\":\"completed\",\"conclusion\":\"success\"},{\"status\":\"completed\",\"conclusion\":\"failure\"}]}")));
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/actions/workflows/deploy.yml/dispatches"))
                .willReturn(aResponse().withStatus(204)));
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/releases"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":99,\"tag_name\":\"v1.2.0\",\"draft\":false,\"prerelease\":false,"
                                + "\"html_url\":\"https://github.com/acme/platform/releases/tag/v1.2.0\"}")));
    }

    private static void verifyRequests() {
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/issues"))
                .withRequestBody(
                        equalToJson("{\"title\":\"Release 1.2.0 blocked\",\"labels\":[\"release\",\"blocked\"]}")));
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/issues/42/comments"))
                .withRequestBody(equalToJson("{\"body\":\"Checks are red for 1.2.0\"}")));
        GithubStub.SERVER.verify(
                1,
                patchRequestedFor(urlEqualTo(REPO + "/issues/42"))
                        .withRequestBody(equalToJson("{\"title\":\"Release 1.2.0 unblocked\"}")));
        GithubStub.SERVER.verify(
                1,
                patchRequestedFor(urlEqualTo(REPO + "/issues/42"))
                        .withRequestBody(equalToJson("{\"state\":\"closed\",\"state_reason\":\"completed\"}")));
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/pulls"))
                .withRequestBody(equalToJson(
                        "{\"title\":\"Bump to 1.2.0\",\"head\":\"release-1.2.0\",\"base\":\"main\",\"draft\":true}")));
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/actions/workflows/deploy.yml/dispatches"))
                .withRequestBody(equalToJson("{\"ref\":\"main\",\"inputs\":{\"version\":\"1.2.0\"}}")));
        GithubStub.SERVER.verify(postRequestedFor(urlEqualTo(REPO + "/releases"))
                .withRequestBody(equalToJson(
                        "{\"tag_name\":\"v1.2.0\",\"name\":\"Release 1.2.0\",\"generate_release_notes\":true}")));
    }

    @Test
    void connectorsRunTheWholeFlowAndMapTheirResults() {
        deploy("github-connectors");
        stubFlow();

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("github-connectors", Map.of("version", "1.2.0"));

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "issueNumber")).isEqualTo(42L);
        assertThat(historic(instance, "issueUrl")).isEqualTo("https://github.com/acme/platform/issues/42");
        assertThat(historic(instance, "commentId")).isEqualTo(5L);
        assertThat(historic(instance, "labelNames")).isEqualTo("[\"release\",\"blocked\",\"urgent\"]");
        assertThat(historic(instance, "updatedState")).isEqualTo("closed");
        assertThat(historic(instance, "closedState")).isEqualTo("closed");
        assertThat(historic(instance, "prNumber")).isEqualTo(77L);
        assertThat(historic(instance, "prHead")).isEqualTo("abc123");
        assertThat(historic(instance, "prMergeable")).isEqualTo(true);
        assertThat(historic(instance, "prMerged")).isEqualTo(false);
        assertThat(historic(instance, "ciState")).isEqualTo("failure");
        assertThat(historic(instance, "ciFailing")).isEqualTo(1L);
        assertThat(historic(instance, "dispatched")).isEqualTo(true);
        assertThat(historic(instance, "releaseUrl")).isEqualTo("https://github.com/acme/platform/releases/tag/v1.2.0");
        verifyRequests();
    }

    @Test
    void delegatesRunTheWholeFlowAndWritePrefixedVariables() {
        deploy("github-delegates");
        stubFlow();

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("github-delegates", Map.of("version", "1.2.0"));

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "createNumber")).isEqualTo(42L);
        assertThat(historic(instance, "createHtmlUrl")).isEqualTo("https://github.com/acme/platform/issues/42");
        assertThat(historic(instance, "commentCommentId")).isEqualTo(5L);
        assertThat(historic(instance, "labelsLabelsJson")).isEqualTo("[\"release\",\"blocked\",\"urgent\"]");
        assertThat(historic(instance, "labelsLabelCount")).isEqualTo(3L);
        assertThat(historic(instance, "closeState")).isEqualTo("closed");
        assertThat(historic(instance, "prCreateNumber")).isEqualTo(77L);
        assertThat(historic(instance, "prGetMergeable")).isEqualTo(true);
        assertThat(historic(instance, "statusOverallState")).isEqualTo("failure");
        assertThat(historic(instance, "dispatchDispatched")).isEqualTo(true);
        assertThat(historic(instance, "releaseReleaseId")).isEqualTo(99L);
        // lists are not process variables: only their ...Json text is
        assertThat(historic(instance, "labelsLabels")).isNull();
        verifyRequests();
    }

    @Test
    void aNotFoundIsCaughtByTheErrorBoundaryWhenSelected() {
        deploy("github-not-found-connector", "github-not-found-delegate");
        GithubStub.SERVER.stubFor(get(urlEqualTo(REPO + "/pulls/404"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"Not Found\"}")));

        for (String key : new String[] {"github-not-found-connector", "github-not-found-delegate"}) {
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey(key);
            assertThat(instance.isEnded()).as(key).isTrue();
            assertThat(engine.getHistoryService()
                            .createHistoricActivityInstanceQuery()
                            .processInstanceId(instance.getId())
                            .activityId("handled")
                            .list())
                    .as(key)
                    .extracting(HistoricActivityInstance::getActivityId)
                    .containsExactly("handled");
            assertThat((String) historic(instance, "problem"))
                    .as(key)
                    .contains("HTTP 404")
                    .contains("Not Found");
        }
    }

    @Test
    void anUnselectedFailureFailsTheServiceTaskWithTheStatus() {
        deploy("github-not-found-unmapped");
        GithubStub.SERVER.stubFor(get(urlEqualTo(REPO + "/pulls/404"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"Not Found\"}")));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("github-not-found-unmapped"))
                .hasMessageContaining("HTTP 404")
                .hasMessageNotContaining(GithubStub.TOKEN);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("github-not-found-unmapped")
                        .count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("github-not-found-unmapped")
                        .count())
                .isZero();
    }

    private static void stubFailureAfterSuccess() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":11,\"number\":42,\"state\":\"open\","
                                + "\"html_url\":\"https://github.com/acme/platform/issues/42\"}")));
        GithubStub.SERVER.stubFor(get(urlEqualTo(REPO + "/pulls/404"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"Not Found\"}")));
    }

    @Test
    void aFailureAfterAnEarlierStepRollsBackTheWholeCommandButNotTheGithubSideEffect() {
        deploy("github-failure-after-success");
        stubFailureAfterSuccess();

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("github-failure-after-success"))
                .hasMessageContaining("HTTP 404");

        // the engine transaction is rolled back: no instance, no history, no variables ...
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("github-failure-after-success")
                        .count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("github-failure-after-success")
                        .count())
                .isZero();
        // ... but GitHub cannot be rolled back: the issue exists. This is why the README says to design
        // the model for a repeated service task.
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo(REPO + "/issues")));
    }

    @Test
    void anAsyncFailureLeavesAnIncidentAndTheEarlierStepStaysCommitted() {
        deploy("github-failure-async");
        stubFailureAfterSuccess();
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("github-failure-async");

        var management = engine.getManagementService();
        management.executeJob(job(instance, "create").getId());
        org.operaton.bpm.engine.runtime.Job failing = job(instance, "prGet");
        management.setJobRetries(failing.getId(), 1);
        assertThatThrownBy(() -> management.executeJob(failing.getId())).hasMessageContaining("HTTP 404");

        org.operaton.bpm.engine.runtime.Job after =
                management.createJobQuery().jobId(failing.getId()).singleResult();
        assertThat(after.getRetries()).isZero();
        assertThat(after.getExceptionMessage()).contains("HTTP 404").doesNotContain(GithubStub.TOKEN);
        assertThat(engine.getRuntimeService()
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getIncidentMessage())
                .contains("HTTP 404");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo(REPO + "/issues")));
    }

    private static org.operaton.bpm.engine.runtime.Job job(ProcessInstance instance, String activityId) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .activityId(activityId)
                .singleResult();
    }

    @Test
    void aDelegateInAParallelMultiInstanceActivityIgnoresTheEngineVariables() {
        deploy("github-multi-instance");
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues/42/comments"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":5,\"html_url\":\"https://github.com/acme/platform/issues/42#c5\"}")));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "github-multi-instance", Map.of("teams", java.util.List.of("red", "blue", "green")));

        assertThat(instance.isEnded()).isTrue();
        // loopCounter and the loop's element variable "team" are local variables of each instance; the
        // delegate reads all local variables and must not reject them
        GithubStub.SERVER.verify(3, postRequestedFor(urlEqualTo(REPO + "/issues/42/comments")));
    }
}
