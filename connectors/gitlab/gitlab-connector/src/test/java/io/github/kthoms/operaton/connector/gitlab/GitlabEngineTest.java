/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The connectors and the delegates inside a real embedded engine (H2, Connect plugin and {@link
 * GitlabConnectorPlugin} from {@code operaton.cfg.xml}) against the stubbed API: the same six operations run once as
 * connectors and once as delegates, a selected failure ends in a BPMN error boundary event, every other failure in a
 * failed job and an incident that carries the context.
 */
class GitlabEngineTest {

    static {
        // the engine configuration reads the stub server's port from a system property set by GitlabStub
        GitlabStub.url();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static final String PROJECT = GitlabStub.PROJECT;

    @BeforeEach
    void resetStubs() {
        GitlabStub.reset();
    }

    private static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("gitlab-test");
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
        GitlabStub.SERVER.stubFor(post(urlEqualTo(PROJECT + "/issues"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":11,\"iid\":42,\"state\":\"opened\","
                                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/issues/42\"}")));
        GitlabStub.SERVER.stubFor(post(urlEqualTo(PROJECT + "/issues/42/notes"))
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":501}")));
        GitlabStub.SERVER.stubFor(put(urlEqualTo(PROJECT + "/issues/42"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":11,\"iid\":42,\"state\":\"closed\","
                                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/issues/42\"}")));
        GitlabStub.SERVER.stubFor(post(urlEqualTo(PROJECT + "/merge_requests"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":31,\"iid\":7,\"state\":\"opened\",\"draft\":true,"
                                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/merge_requests/7\"}")));
        GitlabStub.SERVER.stubFor(post(urlEqualTo(PROJECT + "/pipeline"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":9,\"status\":\"pending\",\"ref\":\"main\",\"sha\":\"abc123\","
                                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/pipelines/9\"}")));
        GitlabStub.SERVER.stubFor(get(urlEqualTo(PROJECT + "/pipelines/9"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":9,\"status\":\"success\",\"ref\":\"main\",\"sha\":\"abc123\","
                                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/pipelines/9\"}")));
    }

    private static void verifyRequests(String mrTitle, String pipelineBody) {
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/issues"))
                .withRequestBody(equalToJson(
                        "{\"title\":\"Release 1.2.0 blocked\",\"labels\":\"release,blocked\"}", false, true)));
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/issues/42/notes"))
                .withRequestBody(equalToJson("{\"body\":\"Checks are red for 1.2.0\"}")));
        GitlabStub.SERVER.verify(
                1,
                putRequestedFor(urlEqualTo(PROJECT + "/issues/42"))
                        .withRequestBody(equalToJson("{\"state_event\":\"close\"}")));
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/merge_requests"))
                .withRequestBody(equalToJson(
                        "{\"source_branch\":\"release-1.2.0\",\"target_branch\":\"main\",\"title\":\"" + mrTitle
                                + "\"}",
                        false,
                        false)));
        GitlabStub.SERVER.verify(postRequestedFor(urlEqualTo(PROJECT + "/pipeline"))
                .withRequestBody(equalToJson(pipelineBody, true, true)));
    }

    @Test
    void connectorsRunTheWholeFlowAndMapTheirResults() {
        deploy("gitlab-connectors");
        stubFlow();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "gitlab-connectors", Map.of("version", "1.2.0", "variables", "{\"VERSION\":\"1.2.0\"}"));

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "issueIid")).isEqualTo(42L);
        assertThat(historic(instance, "issueUrl")).isEqualTo("https://gitlab.example.com/acme/platform/-/issues/42");
        assertThat(historic(instance, "noteId")).isEqualTo(501L);
        assertThat(historic(instance, "issueState")).isEqualTo("closed");
        assertThat(historic(instance, "mrIid")).isEqualTo(7L);
        assertThat(historic(instance, "mrDraft")).isEqualTo(true);
        assertThat(historic(instance, "pipelineId")).isEqualTo(9L);
        assertThat(historic(instance, "pipelineStatus")).isEqualTo("pending");
        assertThat(historic(instance, "finalStatus")).isEqualTo("success");
        assertThat(historic(instance, "pipelineFinished")).isEqualTo(true);
        verifyRequests(
                "Draft: Bump to 1.2.0", "{\"ref\":\"main\",\"variables\":[{\"key\":\"VERSION\",\"value\":\"1.2.0\"}]}");
    }

    @Test
    void delegatesRunTheWholeFlowAndWritePrefixedVariables() {
        deploy("gitlab-delegates");
        stubFlow();

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("gitlab-delegates", Map.of("version", "1.2.0"));

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "createIid")).isEqualTo(42L);
        assertThat(historic(instance, "createWebUrl"))
                .isEqualTo("https://gitlab.example.com/acme/platform/-/issues/42");
        assertThat(historic(instance, "commentNoteId")).isEqualTo(501L);
        assertThat(historic(instance, "updateState")).isEqualTo("closed");
        assertThat(historic(instance, "mrIid")).isEqualTo(7L);
        assertThat(historic(instance, "mrDraft")).isEqualTo(true);
        assertThat(historic(instance, "runPipelineId")).isEqualTo(9L);
        // the delegate waited (PT10S, interval 1s): the first read already answered success
        assertThat(historic(instance, "runStatus")).isEqualTo("success");
        assertThat(historic(instance, "runFinished")).isEqualTo(true);
        assertThat(historic(instance, "getStatus")).isEqualTo("success");
        // lists are not process variables: only their ...Json text is
        assertThat(historic(instance, "runFailedJobs")).isNull();
        verifyRequests("Bump to 1.2.0", "{\"ref\":\"main\"}");
    }

    @Test
    void aSelectedFailureEndsInTheErrorBoundaryEventOfAConnectorAndOfADelegate() {
        deploy("gitlab-not-found-connector", "gitlab-not-found-delegate");
        GitlabStub.SERVER.stubFor(get(urlEqualTo(PROJECT + "/pipelines/9"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"404 Pipeline Not Found\"}")));

        for (String key : List.of("gitlab-not-found-connector", "gitlab-not-found-delegate")) {
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey(key);

            assertThat(instance.isEnded()).isTrue();
            assertThat(engine.getHistoryService()
                            .createHistoricActivityInstanceQuery()
                            .processInstanceId(instance.getId())
                            .list())
                    .extracting(HistoricActivityInstance::getActivityId)
                    .as(key)
                    .contains("boundary", "handled")
                    .doesNotContain("end");
            assertThat((String) historic(instance, "problem")).as(key).contains("404 Pipeline Not Found");
        }
    }

    @Test
    void anUnselectedFailureFailsTheStartWithTheContext() {
        deploy("gitlab-not-found-unmapped");
        GitlabStub.SERVER.stubFor(get(urlEqualTo(PROJECT + "/pipelines/9"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"404 Pipeline Not Found\"}")));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("gitlab-not-found-unmapped"))
                .hasMessageContaining(
                        "GET /projects/{id}/pipelines HTTP 404".replace("pipelines HTTP", "pipelines failed with HTTP"))
                .hasMessageContaining("404 Pipeline Not Found")
                .hasMessageContaining("[account 'main']");
    }

    @Test
    void aFailedPipelineBecomesAnIncidentThatNamesTheFailingJob() {
        deploy("gitlab-failure-async", "gitlab-failure-async-connector");
        GitlabStub.SERVER.stubFor(get(urlEqualTo(PROJECT + "/pipelines/9"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":9,\"status\":\"failed\",\"ref\":\"main\",\"sha\":\"abc123\","
                                + "\"web_url\":\"https://gitlab.example.com/acme/platform/-/pipelines/9\"}")));
        GitlabStub.SERVER.stubFor(get(urlPathEqualTo(PROJECT + "/pipelines/9/jobs"))
                .willReturn(aResponse().withStatus(200).withBody("[{\"name\":\"integration-tests\"}]")));

        for (String key : List.of("gitlab-failure-async", "gitlab-failure-async-connector")) {
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey(key);
            Job job = engine.getManagementService()
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            engine.getManagementService().setJobRetries(job.getId(), 1);

            assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                    .as(key)
                    .hasMessageContaining("pipeline 9 ended with status failed; failed jobs: integration-tests");

            Incident incident = engine.getRuntimeService()
                    .createIncidentQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            assertThat(incident.getIncidentType()).as(key).isEqualTo("failedJob");
            assertThat(incident.getIncidentMessage())
                    .as(key)
                    .contains("pipeline 9 ended with status failed; failed jobs: integration-tests");
        }
    }

    @Test
    void aConfirmedCreationWithAnUnreadableAnswerCompletesTheStepAndLeavesTheVariablesUnset() {
        deploy("gitlab-unreadable");
        GitlabStub.SERVER.stubFor(post(urlEqualTo(PROJECT + "/issues"))
                .willReturn(aResponse().withStatus(201).withBody("<html>ok</html>")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("gitlab-unreadable");

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "createIid")).isNull();
        assertThat(historic(instance, "createWebUrl")).isNull();
        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(PROJECT + "/issues")));
    }

    @Test
    void aDelegateRefusesACredentialLocalVariableWithoutQuotingIt() {
        deploy("gitlab-credential-parameter");
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("gitlab-credential-parameter"))
                .hasMessageContaining("parameter 'token' is not accepted")
                .hasMessageNotContaining("glpat-from-the-model");
        assertThat(GitlabStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void aDelegateInAMultiInstanceActivityToleratesTheEnginesLocalVariables() {
        deploy("gitlab-multi-instance");
        GitlabStub.SERVER.stubFor(post(urlEqualTo(PROJECT + "/issues/42/notes"))
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":1}")));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("gitlab-multi-instance", Map.of("iids", List.of(1, 2)));

        assertThat(instance.isEnded()).isTrue();
        GitlabStub.SERVER.verify(2, postRequestedFor(urlEqualTo(PROJECT + "/issues/42/notes")));
    }

    @Test
    void aConfirmedCreationWithAnUnreadableAnswerCompletesAConnectorWithOutputMappingsAndCreatesOnce() {
        deploy("gitlab-unreadable-connector");
        for (String path : List.of("/issues", "/pipeline", "/issues/1/notes", "/merge_requests")) {
            GitlabStub.SERVER.stubFor(post(urlEqualTo(PROJECT + path))
                    .willReturn(aResponse().withStatus(201).withBody("<html>created</html>")));
        }

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("gitlab-unreadable-connector");

        assertThat(instance.isEnded()).isTrue();
        for (String variable :
                List.of("issueIid", "issueUrl", "pipelineId", "pipelineFinished", "noteId", "mrIid", "mrDraft")) {
            HistoricVariableInstance stored = engine.getHistoryService()
                    .createHistoricVariableInstanceQuery()
                    .processInstanceId(instance.getId())
                    .variableName(variable)
                    .singleResult();
            assertThat(stored).as(variable).isNotNull();
            assertThat(stored.getValue()).as(variable).isNull();
        }
        for (String path : List.of("/issues", "/pipeline", "/issues/1/notes", "/merge_requests")) {
            GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(PROJECT + path)));
        }
    }
}
