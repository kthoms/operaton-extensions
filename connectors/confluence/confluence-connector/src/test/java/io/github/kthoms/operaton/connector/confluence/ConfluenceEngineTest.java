/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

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
class ConfluenceEngineTest extends AbstractConfluenceEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy(
                "confluence-connectors",
                "confluence-delegates",
                "confluence-not-found-connector",
                "confluence-not-found-delegate",
                "confluence-unmapped-connector",
                "confluence-unmapped-delegate",
                "confluence-async-connector",
                "confluence-async-delegate");
    }

    private static String cloudPage(int version, String body) {
        return "{\"id\":\"4711\",\"status\":\"current\",\"title\":\"Release 1.2\",\"spaceId\":\"98\","
                + "\"version\":{\"number\":" + version + "},"
                + "\"body\":{\"storage\":{\"value\":\"" + body + "\"}},"
                + "\"_links\":{\"webui\":\"/spaces/DOC/pages/4711/Release+1.2\"}}";
    }

    private static String dcPage(int version, String body) {
        return "{\"id\":\"4711\",\"type\":\"page\",\"status\":\"current\",\"title\":\"Release 1.2\","
                + "\"space\":{\"key\":\"DOC\"},\"version\":{\"number\":" + version + "},"
                + "\"body\":{\"storage\":{\"value\":\"" + body + "\"}},"
                + "\"_links\":{\"webui\":\"/display/DOC/Release+1.2\"}}";
    }

    /** Stubs a whole page life cycle under the REST roots of the deployment. */
    private static void stubLifeCycle(boolean cloud) {
        String hit = "{\"id\":\"4711\",\"type\":\"page\",\"title\":\"Release 1.2\","
                + "\"_links\":{\"webui\":\"/display/DOC/Release+1.2\"}}";
        if (cloud) {
            WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/api/v2/spaces"))
                    .willReturn(okJson("{\"results\":[{\"id\":\"98\",\"key\":\"DOC\"}]}")));
            WIREMOCK.stubFor(post("/wiki/api/v2/pages").willReturn(okJson(cloudPage(1, "<p>Notes</p>"))));
            WIREMOCK.stubFor(
                    get(urlPathEqualTo("/wiki/api/v2/pages/4711")).willReturn(okJson(cloudPage(1, "<p>Notes</p>"))));
            WIREMOCK.stubFor(put("/wiki/api/v2/pages/4711").willReturn(okJson(cloudPage(2, "<p>Approved</p>"))));
            WIREMOCK.stubFor(post("/wiki/api/v2/footer-comments").willReturn(okJson("{\"id\":\"900\"}")));
            WIREMOCK.stubFor(post("/wiki/rest/api/content/4711/child/attachment")
                    .willReturn(okJson("{\"results\":[{\"id\":\"att1\",\"title\":\"report.txt\"}]}")));
            WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/rest/api/content/search"))
                    .willReturn(okJson("{\"results\":[" + hit + "],\"_links\":{}}")));
        } else {
            String root = "/confluence/rest/api";
            WIREMOCK.stubFor(post(root + "/content")
                    .inScenario("dc")
                    .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                    .willReturn(okJson(dcPage(1, "<p>Notes</p>")))
                    .willSetStateTo("created"));
            WIREMOCK.stubFor(post(root + "/content")
                    .inScenario("dc")
                    .whenScenarioStateIs("created")
                    .willReturn(okJson("{\"id\":\"900\",\"type\":\"comment\"}")));
            WIREMOCK.stubFor(get(urlPathEqualTo(root + "/content/4711")).willReturn(okJson(dcPage(1, "<p>Notes</p>"))));
            WIREMOCK.stubFor(put(root + "/content/4711").willReturn(okJson(dcPage(2, "<p>Approved</p>"))));
            WIREMOCK.stubFor(post(root + "/content/4711/child/attachment")
                    .willReturn(okJson("{\"results\":[{\"id\":\"att1\",\"title\":\"report.txt\"}]}")));
            WIREMOCK.stubFor(get(urlPathEqualTo(root + "/content/search"))
                    .willReturn(okJson("{\"results\":[" + hit + "],\"_links\":{}}")));
        }
    }

    private static Map<String, Object> variables(String instance) {
        return Map.of(
                "inst", instance,
                "space", "DOC",
                "title", "Release 1.2",
                "body", "<p>Notes</p>",
                "report", "build ok".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void assertLifeCycleRequests(boolean cloud) {
        String authorization = cloud ? TestInstances.BASIC : "Bearer " + TestInstances.PAT;
        String pages = cloud ? "/wiki/api/v2/pages" : "/confluence/rest/api/content";
        String attachments = (cloud ? "/wiki/rest/api" : "/confluence/rest/api") + "/content/4711/child/attachment";
        WIREMOCK.verify(postRequestedFor(urlEqualTo(pages))
                .withHeader("Authorization", equalTo(authorization))
                .withRequestBody(containing("Release 1.2"))
                .withRequestBody(containing("<p>Notes</p>")));
        // the update was told the version it read: 1 became 2
        WIREMOCK.verify(putRequestedFor(urlEqualTo(pages + "/4711"))
                .withRequestBody(equalToJson("{\"version\":{\"number\":2}}", true, true)));
        WIREMOCK.verify(postRequestedFor(urlEqualTo(attachments))
                .withHeader("X-Atlassian-Token", equalTo("no-check"))
                .withRequestBody(containing("build ok")));
    }

    @Test
    void theConnectorsRunAPageThroughItsLifeCycleOnCloud() {
        stubLifeCycle(true);

        ProcessInstance instance = start("confluence-connectors", variables("cloud"));

        assertThat(historic(instance, "createdId")).isEqualTo("4711");
        assertThat(historic(instance, "createdVersion")).isEqualTo(1L);
        assertThat(historic(instance, "createdUrl"))
                .isEqualTo(TestInstances.base() + "/wiki/spaces/DOC/pages/4711/Release+1.2");
        assertThat(historic(instance, "gotTitle")).isEqualTo("Release 1.2");
        assertThat(historic(instance, "gotBody")).isEqualTo("<p>Notes</p>");
        assertThat(historic(instance, "updatedVersion")).isEqualTo(2L);
        assertThat(historic(instance, "updated")).isEqualTo(true);
        assertThat(historic(instance, "commentId")).isEqualTo("900");
        assertThat(historic(instance, "attachmentId")).isEqualTo("att1");
        assertThat(historic(instance, "foundCount")).isEqualTo(1);
        assertThat(historic(instance, "foundIdsJson")).isEqualTo("[\"4711\"]");
        assertThat(historic(instance, "truncated")).isEqualTo(false);
        assertLifeCycleRequests(true);
    }

    @Test
    void theConnectorsRunAPageThroughItsLifeCycleOnDataCenter() {
        stubLifeCycle(false);

        ProcessInstance instance = start("confluence-connectors", variables("dc"));

        assertThat(historic(instance, "createdId")).isEqualTo("4711");
        assertThat(historic(instance, "createdUrl"))
                .isEqualTo(TestInstances.base() + "/confluence/display/DOC/Release+1.2");
        assertThat(historic(instance, "gotBody")).isEqualTo("<p>Notes</p>");
        assertThat(historic(instance, "updatedVersion")).isEqualTo(2L);
        assertThat(historic(instance, "commentId")).isEqualTo("900");
        assertThat(historic(instance, "attachmentId")).isEqualTo("att1");
        assertThat(historic(instance, "foundCount")).isEqualTo(1);
        assertLifeCycleRequests(false);
    }

    @Test
    void theDelegatesDoTheSameAndWriteResultVariablesWithThePrefix() {
        stubLifeCycle(true);

        ProcessInstance instance = start("confluence-delegates", variables("cloud"));

        assertThat(historic(instance, "createPageId")).isEqualTo("4711");
        assertThat(historic(instance, "createPageUrl"))
                .isEqualTo(TestInstances.base() + "/wiki/spaces/DOC/pages/4711/Release+1.2");
        assertThat(historic(instance, "getTitle")).isEqualTo("Release 1.2");
        assertThat(historic(instance, "getBody")).isEqualTo("<p>Notes</p>");
        assertThat(historic(instance, "updateVersion")).isEqualTo(2L);
        assertThat(historic(instance, "updateUpdated")).isEqualTo(true);
        assertThat(historic(instance, "commentCommentId")).isEqualTo("900");
        assertThat(historic(instance, "attachAttachmentId")).isEqualTo("att1");
        assertThat(historic(instance, "searchCount")).isEqualTo(1);
        assertThat(historic(instance, "searchIdsJson")).isEqualTo("[\"4711\"]");
        assertThat(historic(instance, "searchIds"))
                .as("lists are only available as JSON text")
                .isNull();
        assertThat(historic(instance, "searchResults")).isNull();
        assertLifeCycleRequests(true);
    }

    @Test
    void aNotFoundPageEndsAtTheErrorBoundaryEventWhenTheTaskSelectsBpmnErrors() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/api/v2/pages/404"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"confluence-not-found-connector", "confluence-not-found-delegate"}) {
            ProcessInstance instance = start(process, Map.of("pageId", "404"));

            assertThat(engine.getHistoryService()
                            .createHistoricActivityInstanceQuery()
                            .processInstanceId(instance.getId())
                            .activityId("gone")
                            .count())
                    .as(process)
                    .isEqualTo(1);
            assertThat(historic(instance, "errorMessage"))
                    .isEqualTo("Confluence instance 'cloud': GET page 404 failed with HTTP 404");
        }
    }

    @Test
    void anUnselectedFailureFailsTheSynchronousStartAndLeavesNoInstance() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/api/v2/pages/404"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"confluence-unmapped-connector", "confluence-unmapped-delegate"}) {
            assertThatThrownBy(() -> start(process, Map.of("pageId", "404")))
                    .as(process)
                    .hasStackTraceContaining(
                            "ConfluenceApiException: Confluence instance 'cloud': GET page 404 failed with HTTP 404");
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
        WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/api/v2/pages/404"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"confluence-async-connector", "confluence-async-delegate"}) {
            ProcessInstance instance = start(process, Map.of("pageId", "404"));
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
                    .isEqualTo("Confluence instance 'cloud': GET page 404 failed with HTTP 404");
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
        deploy("confluence-bad-parameter", "confluence-credential-parameter");

        assertThatThrownBy(() -> start("confluence-bad-parameter", Map.of()))
                .hasStackTraceContaining("confluence-get-page: unknown parameter 'summry'");
        assertThatThrownBy(() -> start("confluence-credential-parameter", Map.of()))
                .hasStackTraceContaining(
                        "confluence-get-page: parameter 'apiToken' is not accepted: credentials and endpoints"
                                + " are configuration");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void manyProcessInstancesUseTheSameInstanceConcurrently() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/api/v2/pages/1")).willReturn(okJson(cloudPage(1, "x"))));
        deploy("confluence-unmapped-connector");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<ProcessInstance>> futures = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                futures.add(pool.submit(() -> start("confluence-unmapped-connector", Map.of("pageId", "1"))));
            }
            for (Future<ProcessInstance> future : futures) {
                assertThat(future.get().isEnded()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
        WIREMOCK.verify(40, getRequestedFor(urlPathEqualTo("/wiki/api/v2/pages/1")));
    }
}
