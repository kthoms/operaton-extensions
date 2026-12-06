/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connectors and the delegates run from BPMN in an embedded engine against WireMock. */
class JiraEngineTest extends AbstractJiraEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy(
                "jira-connectors",
                "jira-delegates",
                "jira-not-found-connector",
                "jira-not-found-delegate",
                "jira-unmapped-connector",
                "jira-unmapped-delegate",
                "jira-async-connector",
                "jira-async-delegate");
    }

    /** Stubs a whole issue life cycle under the REST root of the deployment. */
    private static void stubLifeCycle(String root, boolean cloud) {
        WIREMOCK.stubFor(post(root + "/issue")
                .willReturn(okJson("{\"id\":\"10001\",\"key\":\"OPS-7\",\"self\":\"x\"}")
                        .withStatus(201)));
        String description = cloud
                ? "{\"type\":\"doc\",\"version\":1,\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"Run 4711 failed\"}]}]}"
                : "\"Run 4711 failed\"";
        WIREMOCK.stubFor(get(urlPathEqualTo(root + "/issue/OPS-7"))
                .willReturn(okJson("{\"id\":\"10001\",\"key\":\"OPS-7\",\"fields\":{\"summary\":\"Payment run failed\","
                        + "\"status\":{\"name\":\"Open\"},\"labels\":[\"batch\"],\"description\":" + description
                        + "}}")));
        WIREMOCK.stubFor(post(root + "/issue/OPS-7/comment")
                .willReturn(okJson("{\"id\":\"900\",\"created\":\"2026-12-05T08:00:00.000+0000\"}")
                        .withStatus(201)));
        WIREMOCK.stubFor(get(root + "/issue/OPS-7/transitions")
                .willReturn(
                        okJson("{\"transitions\":[{\"id\":\"31\",\"name\":\"Done\",\"to\":{\"name\":\"Closed\"}}]}")));
        WIREMOCK.stubFor(
                post(root + "/issue/OPS-7/transitions").willReturn(aResponse().withStatus(204)));
        WIREMOCK.stubFor(
                put(root + "/issue/OPS-7/assignee").willReturn(aResponse().withStatus(204)));
        WIREMOCK.stubFor(put(root + "/issue/OPS-7").willReturn(aResponse().withStatus(204)));
        String search = "{\"id\":\"10001\",\"key\":\"OPS-7\",\"fields\":{\"summary\":\"Updated OPS-7\"}}";
        WIREMOCK.stubFor(post(root + (cloud ? "/search/jql" : "/search"))
                .willReturn(okJson(
                        cloud
                                ? "{\"issues\":[" + search + "],\"isLast\":true}"
                                : "{\"startAt\":0,\"maxResults\":10,\"total\":1,\"issues\":[" + search + "]}")));
    }

    private static Map<String, Object> variables(String instance) {
        return Map.of(
                "inst", instance,
                "project", "OPS",
                "summary", "Payment run failed",
                "description", "Run 4711 failed",
                "labels", List.of("batch"),
                "assignee", "acc-1");
    }

    private static void assertLifeCycleRequests(String root, boolean cloud) {
        String authorization = cloud ? TestInstances.BASIC : "Bearer " + TestInstances.PAT;
        WIREMOCK.verify(postRequestedFor(urlEqualTo(root + "/issue"))
                .withHeader("Authorization", equalTo(authorization))
                .withRequestBody(equalToJson(
                        "{\"fields\":{\"project\":{\"key\":\"OPS\"},\"issuetype\":{\"name\":\"Bug\"},"
                                + "\"summary\":\"Payment run failed\",\"labels\":[\"batch\"]}}",
                        false,
                        true)));
        WIREMOCK.verify(postRequestedFor(urlEqualTo(root + "/issue/OPS-7/transitions"))
                .withRequestBody(equalToJson(
                        "{\"transition\":{\"id\":\"31\"},\"fields\":{\"resolution\":{\"name\":\"Fixed\"}}}",
                        false,
                        false)));
        WIREMOCK.verify(putRequestedFor(urlEqualTo(root + "/issue/OPS-7/assignee"))
                .withRequestBody(
                        equalToJson(cloud ? "{\"accountId\":\"acc-1\"}" : "{\"name\":\"acc-1\"}", false, false)));
        WIREMOCK.verify(putRequestedFor(urlEqualTo(root + "/issue/OPS-7"))
                .withRequestBody(equalToJson("{\"fields\":{\"summary\":\"Updated OPS-7\"}}", false, false)));
    }

    @Test
    void theConnectorsRunAnIssueThroughItsLifeCycleOnCloud() {
        stubLifeCycle("/rest/api/3", true);

        ProcessInstance instance = start("jira-connectors", variables("cloud"));

        assertThat(historic(instance, "createdKey")).isEqualTo("OPS-7");
        assertThat(historic(instance, "createdId")).isEqualTo("10001");
        assertThat(historic(instance, "gotStatus")).isEqualTo("Open");
        assertThat(historic(instance, "gotSummary")).isEqualTo("Payment run failed");
        assertThat(historic(instance, "gotDescription")).isEqualTo("Run 4711 failed");
        assertThat(historic(instance, "gotLabelsJson")).isEqualTo("[\"batch\"]");
        assertThat(historic(instance, "commentId")).isEqualTo("900");
        assertThat(historic(instance, "newStatus")).isEqualTo("Closed");
        assertThat(historic(instance, "assigned")).isEqualTo(true);
        assertThat(historic(instance, "updated")).isEqualTo(true);
        assertThat(historic(instance, "foundCount")).isEqualTo(1);
        assertThat(historic(instance, "foundKeysJson")).isEqualTo("[\"OPS-7\"]");
        assertThat(historic(instance, "truncated")).isEqualTo(false);
        assertLifeCycleRequests("/rest/api/3", true);
    }

    @Test
    void theConnectorsRunAnIssueThroughItsLifeCycleOnDataCenter() {
        stubLifeCycle("/jira/rest/api/2", false);

        ProcessInstance instance = start("jira-connectors", variables("dc"));

        assertThat(historic(instance, "createdKey")).isEqualTo("OPS-7");
        assertThat(historic(instance, "gotDescription")).isEqualTo("Run 4711 failed");
        assertThat(historic(instance, "newStatus")).isEqualTo("Closed");
        assertThat(historic(instance, "foundCount")).isEqualTo(1);
        assertLifeCycleRequests("/jira/rest/api/2", false);
    }

    @Test
    void theDelegatesDoTheSameAndWriteResultVariablesWithThePrefix() {
        stubLifeCycle("/rest/api/3", true);

        ProcessInstance instance = start("jira-delegates", variables("cloud"));

        assertThat(historic(instance, "jiraIssueKey")).isEqualTo("OPS-7");
        assertThat(historic(instance, "jiraIssueUrl")).isEqualTo(TestInstances.base() + "/browse/OPS-7");
        assertThat(historic(instance, "gotStatus")).isEqualTo("Open");
        assertThat(historic(instance, "gotLabelsJson")).isEqualTo("[\"batch\"]");
        assertThat(historic(instance, "gotLabels"))
                .as("lists are only available as JSON text")
                .isNull();
        assertThat(historic(instance, "jiraCommentId")).isEqualTo("900");
        assertThat(historic(instance, "jiraStatus")).isEqualTo("Closed");
        assertThat(historic(instance, "jiraAssigned")).isEqualTo(true);
        assertThat(historic(instance, "jiraUpdated")).isEqualTo(true);
        assertThat(historic(instance, "jiraCount")).isEqualTo(1);
        assertThat(historic(instance, "jiraKeysJson")).isEqualTo("[\"OPS-7\"]");
        assertThat(historic(instance, "jiraIssues")).isNull();
        assertLifeCycleRequests("/rest/api/3", true);
    }

    @Test
    void aNotFoundIssueEndsAtTheErrorBoundaryEventWhenTheTaskSelectsBpmnErrors() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/rest/api/3/issue/OPS-404"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"jira-not-found-connector", "jira-not-found-delegate"}) {
            ProcessInstance instance = start(process, Map.of("issueKey", "OPS-404"));

            assertThat(engine.getHistoryService()
                            .createHistoricActivityInstanceQuery()
                            .processInstanceId(instance.getId())
                            .activityId("gone")
                            .count())
                    .as(process)
                    .isEqualTo(1);
            assertThat(historic(instance, "errorMessage"))
                    .isEqualTo("Jira instance 'cloud': GET issue OPS-404 failed with HTTP 404");
        }
    }

    @Test
    void anUnselectedFailureFailsTheSynchronousStartAndLeavesNoInstance() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/rest/api/3/issue/OPS-404"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"jira-unmapped-connector", "jira-unmapped-delegate"}) {
            assertThatThrownBy(() -> start(process, Map.of("issueKey", "OPS-404")))
                    .as(process)
                    .hasStackTraceContaining(
                            "JiraApiException: Jira instance 'cloud': GET issue OPS-404 failed with HTTP 404");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey(process)
                            .count())
                    .as(process + " rolled back")
                    .isZero();
        }
    }

    @Test
    void anUnselectedFailureInAJobDecrementsTheRetriesAndEndsInAnIncidentWithTheMessage() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/rest/api/3/issue/OPS-404"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"jira-async-connector", "jira-async-delegate"}) {
            ProcessInstance instance = start(process, Map.of("issueKey", "OPS-404"));
            var management = engine.getManagementService();
            String jobId = management
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .singleResult()
                    .getId();
            assertThat(management.createJobQuery().jobId(jobId).singleResult().getRetries())
                    .as(process)
                    .isGreaterThan(0);

            for (int attempt = 0;
                    attempt < 5
                            && management
                                            .createJobQuery()
                                            .jobId(jobId)
                                            .withRetriesLeft()
                                            .count()
                                    == 1;
                    attempt++) {
                assertThatThrownBy(() -> management.executeJob(jobId)).hasStackTraceContaining("failed with HTTP 404");
            }

            var job = management.createJobQuery().jobId(jobId).singleResult();
            assertThat(job.getRetries()).as(process).isZero();
            var incident = engine.getRuntimeService()
                    .createIncidentQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            assertThat(incident.getIncidentType()).isEqualTo("failedJob");
            assertThat(incident.getIncidentMessage())
                    .isEqualTo("Jira instance 'cloud': GET issue OPS-404 failed with HTTP 404");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceId(instance.getId())
                            .count())
                    .as("the instance waits at the failed job")
                    .isEqualTo(1);
        }
    }

    @Test
    void aConnectorTaskWithAnUnknownParameterOrACredentialFailsTheStartBeforeAnyRequest() {
        deploy("jira-bad-parameter", "jira-credential-parameter");

        assertThatThrownBy(() -> start("jira-bad-parameter", Map.of()))
                .hasStackTraceContaining("jira-get-issue: unknown parameter 'summry'");
        assertThatThrownBy(() -> start("jira-credential-parameter", Map.of()))
                .hasStackTraceContaining(
                        "jira-get-issue: parameter 'apiToken' is not accepted: credentials and endpoints"
                                + " are configuration");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void manyProcessInstancesUseTheSameInstanceConcurrently() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo("/rest/api/3/issue/OPS-1"))
                .willReturn(okJson("{\"id\":\"1\",\"key\":\"OPS-1\",\"fields\":{\"summary\":\"S\"}}")));
        deploy("jira-unmapped-connector");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<ProcessInstance>> futures = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                futures.add(pool.submit(() -> start("jira-unmapped-connector", Map.of("issueKey", "OPS-1"))));
            }
            for (Future<ProcessInstance> future : futures) {
                assertThat(future.get().isEnded()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
        WIREMOCK.verify(40, getRequestedFor(urlPathEqualTo("/rest/api/3/issue/OPS-1")));
    }
}
