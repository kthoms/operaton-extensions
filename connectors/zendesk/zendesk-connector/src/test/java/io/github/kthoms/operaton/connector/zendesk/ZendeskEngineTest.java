/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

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
class ZendeskEngineTest extends AbstractZendeskEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy(
                "zendesk-connectors",
                "zendesk-delegates",
                "zendesk-not-found-connector",
                "zendesk-not-found-delegate",
                "zendesk-unmapped-connector",
                "zendesk-unmapped-delegate",
                "zendesk-async-connector",
                "zendesk-async-delegate");
    }

    private static void stubLifeCycle(String root) {
        WIREMOCK.stubFor(post(root + "/tickets.json")
                .willReturn(
                        okJson("{\"ticket\":{\"id\":35436,\"status\":\"new\"}}").withStatus(201)));
        WIREMOCK.stubFor(get(urlPathEqualTo(root + "/tickets/35436.json"))
                .willReturn(okJson("{\"ticket\":{\"id\":35436,\"subject\":\"Complaint\",\"status\":\"new\","
                        + "\"description\":\"Parcel damaged\",\"tags\":[\"complaint\"]}}")));
        WIREMOCK.stubFor(put(root + "/tickets/35436.json")
                .willReturn(okJson("{\"ticket\":{\"id\":35436,\"status\":\"solved\"},\"audit\":{\"id\":1,"
                        + "\"created_at\":\"2026-12-05T08:00:00Z\",\"events\":[{\"id\":900,\"type\":\"Comment\"}]}}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(root + "/search.json"))
                .willReturn(okJson(
                        "{\"results\":[{\"id\":35436,\"subject\":\"Complaint\",\"result_type\":\"ticket\"}],\"count\":1,"
                                + "\"next_page\":null}")));
    }

    private static Map<String, Object> variables(String instance) {
        return Map.of(
                "inst",
                instance,
                "subject",
                "Complaint",
                "description",
                "Parcel damaged",
                "requester",
                "customer@example.test",
                "tags",
                List.of("complaint"),
                "tag",
                "complaint",
                "customFields",
                Map.of("360001234", "4711"),
                "assigneeId",
                1001);
    }

    private static void assertLifeCycleRequests(String root, String authorization) {
        WIREMOCK.verify(postRequestedFor(urlEqualTo(root + "/tickets.json"))
                .withHeader("Authorization", equalTo(authorization))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"subject\":\"Complaint\",\"comment\":{\"body\":\"Parcel damaged\",\"public\":true},"
                                + "\"requester\":{\"email\":\"customer@example.test\"},\"priority\":\"high\","
                                + "\"tags\":[\"complaint\"],\"custom_fields\":[{\"id\":360001234,\"value\":\"4711\"}]}}",
                        false,
                        false)));
        WIREMOCK.verify(putRequestedFor(urlEqualTo(root + "/tickets/35436.json"))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"comment\":{\"body\":\"Looked at ticket 35436\",\"public\":false}}}",
                        false,
                        false)));
        WIREMOCK.verify(putRequestedFor(urlEqualTo(root + "/tickets/35436.json"))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"status\":\"solved\",\"assignee_id\":1001,\"additional_tags\":[\"solved-by-process\"]}}",
                        false,
                        false)));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(root + "/search.json"))
                .withQueryParam("query", equalTo("type:ticket status:solved tags:complaint"))
                .withQueryParam("sort_by", equalTo("updated_at"))
                .withQueryParam("sort_order", equalTo("desc")));
    }

    @Test
    void theConnectorsRunATicketThroughItsLifeCycleWithTokenAuthentication() {
        stubLifeCycle("/api/v2");

        ProcessInstance instance = start("zendesk-connectors", variables("token"));

        assertThat(historic(instance, "createdId")).isEqualTo(35436L);
        assertThat(historic(instance, "createdUrl")).isEqualTo(TestInstances.base() + "/agent/tickets/35436");
        assertThat(historic(instance, "createdStatus")).isEqualTo("new");
        assertThat(historic(instance, "gotStatus")).isEqualTo("new");
        assertThat(historic(instance, "gotSubject")).isEqualTo("Complaint");
        assertThat(historic(instance, "gotDescription")).isEqualTo("Parcel damaged");
        assertThat(historic(instance, "gotTagsJson")).isEqualTo("[\"complaint\"]");
        assertThat(historic(instance, "commentId")).isEqualTo(900L);
        assertThat(historic(instance, "commentPublic")).isEqualTo(false);
        assertThat(historic(instance, "updatedStatus")).isEqualTo("solved");
        assertThat(historic(instance, "updated")).isEqualTo(true);
        assertThat(historic(instance, "foundCount")).isEqualTo(1);
        assertThat(historic(instance, "foundIdsJson")).isEqualTo("[35436]");
        assertThat(historic(instance, "truncated")).isEqualTo(false);
        assertLifeCycleRequests("/api/v2", TestInstances.BASIC);
    }

    @Test
    void theConnectorsRunWithTheOAuthInstanceUnderItsPathPrefix() {
        stubLifeCycle("/proxy/api/v2");

        ProcessInstance instance = start("zendesk-connectors", variables("oauth"));

        assertThat(historic(instance, "createdId")).isEqualTo(35436L);
        assertThat(historic(instance, "foundCount")).isEqualTo(1);
        assertLifeCycleRequests("/proxy/api/v2", "Bearer " + TestInstances.OAUTH);
    }

    @Test
    void theDelegatesDoTheSameAndWriteResultVariablesWithThePrefix() {
        stubLifeCycle("/api/v2");

        ProcessInstance instance = start("zendesk-delegates", variables("token"));

        assertThat(historic(instance, "zendeskTicketId")).isEqualTo(35436L);
        assertThat(historic(instance, "zendeskTicketUrl")).isEqualTo(TestInstances.base() + "/agent/tickets/35436");
        assertThat(historic(instance, "gotStatus")).isEqualTo("new");
        assertThat(historic(instance, "gotSubject")).isEqualTo("Complaint");
        assertThat(historic(instance, "gotTagsJson")).isEqualTo("[\"complaint\"]");
        assertThat(historic(instance, "gotTags"))
                .as("lists are only available as JSON text")
                .isNull();
        assertThat(historic(instance, "zendeskPublic")).isEqualTo(false);
        assertThat(historic(instance, "zendeskUpdated")).isEqualTo(true);
        assertThat(historic(instance, "zendeskCount")).isEqualTo(1);
        assertThat(historic(instance, "zendeskIdsJson")).isEqualTo("[35436]");
        assertThat(historic(instance, "zendeskTickets")).isNull();
        assertLifeCycleRequests("/api/v2", TestInstances.BASIC);
    }

    @Test
    void aNotFoundTicketEndsAtTheErrorBoundaryEventWhenTheTaskSelectsBpmnErrors() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/tickets/404.json"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"zendesk-not-found-connector", "zendesk-not-found-delegate"}) {
            ProcessInstance instance = start(process, Map.of("ticketId", 404));

            assertThat(engine.getHistoryService()
                            .createHistoricActivityInstanceQuery()
                            .processInstanceId(instance.getId())
                            .activityId("gone")
                            .count())
                    .as(process)
                    .isEqualTo(1);
            assertThat(historic(instance, "errorMessage"))
                    .isEqualTo("Zendesk instance 'token': GET ticket 404 failed with HTTP 404");
        }
    }

    @Test
    void anUnselectedFailureFailsTheSynchronousStartAndLeavesNoInstance() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/tickets/404.json"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"zendesk-unmapped-connector", "zendesk-unmapped-delegate"}) {
            assertThatThrownBy(() -> start(process, Map.of("ticketId", 404)))
                    .as(process)
                    .hasStackTraceContaining(
                            "ZendeskApiException: Zendesk instance 'token': GET ticket 404 failed with HTTP 404");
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
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/tickets/404.json"))
                .willReturn(aResponse().withStatus(404)));

        for (String process : new String[] {"zendesk-async-connector", "zendesk-async-delegate"}) {
            ProcessInstance instance = start(process, Map.of("ticketId", 404));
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
                    .isEqualTo("Zendesk instance 'token': GET ticket 404 failed with HTTP 404");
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
        deploy("zendesk-bad-parameter", "zendesk-credential-parameter");

        assertThatThrownBy(() -> start("zendesk-bad-parameter", Map.of()))
                .hasStackTraceContaining("zendesk-get-ticket: unknown parameter 'subjct'");
        assertThatThrownBy(() -> start("zendesk-credential-parameter", Map.of()))
                .hasStackTraceContaining(
                        "zendesk-get-ticket: parameter 'apiToken' is not accepted: credentials and endpoints"
                                + " are configuration");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void manyProcessInstancesUseTheSameInstanceConcurrently() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/tickets/1.json"))
                .willReturn(okJson("{\"ticket\":{\"id\":1,\"subject\":\"S\"}}")));
        deploy("zendesk-unmapped-connector");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<ProcessInstance>> futures = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                futures.add(pool.submit(() -> start("zendesk-unmapped-connector", Map.of("ticketId", 1))));
            }
            for (Future<ProcessInstance> future : futures) {
                assertThat(future.get().isEnded()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
        WIREMOCK.verify(40, getRequestedFor(urlPathEqualTo("/api/v2/tickets/1.json")));
    }
}
