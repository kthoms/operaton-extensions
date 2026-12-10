/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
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
import static io.github.kthoms.operaton.connector.servicenow.Fixture.INCIDENT;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.TABLE;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.error;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.incident;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.json;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The record operations against WireMock with the answers of the Table API in the shapes the
 * ServiceNow documentation shows: the {@code result} envelope, the 201 / 200 / 204 statuses, the
 * {@code sysparm_*} parameters and the {@code error} object.
 */
class ServiceNowClientTest {

    private static WireMockServer server;
    private ServiceNowClient client;

    @BeforeAll
    static void start() {
        server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        Fixture.stubToken(server);
        client = Fixture.client(Fixture.clientCredentials("http://localhost:" + server.port()));
    }

    private Map<String, Object> run(Object... keysAndValues) {
        return client.execute(params(keysAndValues), true);
    }

    private static String decoded(String url, String parameter) {
        for (String pair : url.substring(url.indexOf('?') + 1).split("&")) {
            if (pair.startsWith(parameter + "=")) {
                return URLDecoder.decode(pair.substring(parameter.length() + 1), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("no parameter " + parameter + " in " + url);
    }

    // --- create / get / update / delete ---------------------------------------------------------

    @Test
    void createPostsTheRecordAndReturnsSysIdAndNumber() {
        server.stubFor(post(urlPathEqualTo(TABLE + "/incident"))
                .willReturn(json(201, "{\"result\":" + incident(INCIDENT, "INC0010001", "Printer down") + "}")));

        Map<String, Object> result = run(
                "operation",
                "create",
                "table",
                "incident",
                "record",
                Map.of(
                        "short_description",
                        "Printer down",
                        "urgency",
                        2,
                        "caller_id",
                        "6816f79cc0a8016401c5a33be04be441"));

        assertThat(result)
                .containsEntry("ok", true)
                .containsEntry("operation", "create")
                .containsEntry("status", 201)
                .containsEntry("sysId", INCIDENT)
                .containsEntry("number", "INC0010001");
        assertThat((Map<String, Object>) result.get("record")).containsEntry("short_description", "Printer down");
        assertThat(result.get("recordJson").toString()).contains("\"number\":\"INC0010001\"");
        server.verify(postRequestedFor(urlPathEqualTo(TABLE + "/incident"))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .withHeader("Content-Type", equalTo("application/json; charset=UTF-8"))
                .withQueryParam("sysparm_exclude_reference_link", equalTo("true"))
                .withRequestBody(equalToJson("{\"short_description\":\"Printer down\",\"urgency\":2,"
                        + "\"caller_id\":\"6816f79cc0a8016401c5a33be04be441\"}")));
    }

    @Test
    void getReadsOneRecordWithFieldsAndDisplayValue() {
        // like the Table API, the stub answers only the fields it was asked for
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withQueryParam("sysparm_fields", equalTo("number,state,assigned_to.name,sys_id"))
                .willReturn(json(
                        200,
                        "{\"result\":{\"number\":\"INC0010001\",\"state\":\"1\",\"assigned_to.name\":\"\","
                                + "\"sys_id\":\"" + INCIDENT + "\"}}")));

        Map<String, Object> result = run(
                "operation",
                "get",
                "table",
                "incident",
                "sysId",
                INCIDENT,
                "fields",
                List.of("number", "state", "assigned_to.name"),
                "displayValue",
                "all");

        assertThat(result).containsEntry("status", 200).containsEntry("sysId", INCIDENT);
        LoggedRequest request = server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT)))
                .get(0);
        assertThat(decoded(request.getUrl(), "sysparm_fields")).isEqualTo("number,state,assigned_to.name,sys_id");
        assertThat(decoded(request.getUrl(), "sysparm_display_value")).isEqualTo("all");
    }

    @Test
    void getAcceptsADisplayValueAnswerForSysIdAndNumber() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(
                        200,
                        "{\"result\":{\"sys_id\":{\"display_value\":\"" + INCIDENT + "\",\"value\":\"" + INCIDENT
                                + "\"},\"number\":{\"display_value\":\"INC0010001\",\"value\":\"INC0010001\"}}}")));

        Map<String, Object> result =
                run("operation", "get", "table", "incident", "sysId", INCIDENT, "displayValue", "all");

        assertThat(result).containsEntry("sysId", INCIDENT).containsEntry("number", "INC0010001");
    }

    @Test
    void updatePatchesOnlyTheGivenFields() {
        server.stubFor(patch(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC0010001", "Printer down") + "}")));

        Map<String, Object> result = run(
                "operation",
                "update",
                "table",
                "incident",
                "sysId",
                INCIDENT,
                "record",
                "{\"state\":\"6\",\"close_notes\":\"Replaced toner\"}");

        assertThat(result).containsEntry("status", 200).containsEntry("sysId", INCIDENT);
        server.verify(patchRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withRequestBody(equalToJson("{\"state\":\"6\",\"close_notes\":\"Replaced toner\"}")));
    }

    @Test
    void deleteAnswers204WithoutBody() {
        server.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(aResponse().withStatus(204)));

        Map<String, Object> result = run("operation", "delete", "table", "incident", "sysId", INCIDENT);

        assertThat(result).containsEntry("status", 204).containsEntry("sysId", INCIDENT);
        server.verify(deleteRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT)));
    }

    // --- query -----------------------------------------------------------------------------------

    @Test
    void queryBuildsTheEncodedQueryFromQueryFilterAndOrder() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .willReturn(json(200, "{\"result\":[" + incident(INCIDENT, "INC0010001", "Printer down") + "]}")
                        .withHeader("X-Total-Count", "1")));

        Map<String, Object> result = run(
                "operation",
                "query",
                "table",
                "incident",
                "query",
                "priority<=2^ORpriority=5",
                "filter",
                params("state", "1", "assignment_group", "287ebd7da9fe198100f92cc8d1d2154e"),
                "orderBy",
                List.of("-opened_at", "number"));

        assertThat(result)
                .containsEntry("status", 200)
                .containsEntry("recordCount", 1)
                .containsEntry("truncated", false)
                .containsEntry("totalCount", 1L);
        LoggedRequest request = server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident")))
                .get(0);
        assertThat(decoded(request.getUrl(), "sysparm_query"))
                .isEqualTo("priority<=2^ORpriority=5^state=1^assignment_group=287ebd7da9fe198100f92cc8d1d2154e"
                        + "^ORDERBYDESCopened_at^ORDERBYnumber");
        assertThat(decoded(request.getUrl(), "sysparm_limit")).isEqualTo("100");
        assertThat(decoded(request.getUrl(), "sysparm_offset")).isEqualTo("0");
    }

    @Test
    void queryWithoutOrderIsOrderedBySysIdSoPagesDoNotOverlap() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident")).willReturn(json(200, "{\"result\":[]}")));

        Map<String, Object> result = run("operation", "query", "table", "incident");

        assertThat(result).containsEntry("recordCount", 0).containsEntry("truncated", false);
        assertThat(result).doesNotContainKey("totalCount");
        String url = server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident")))
                .get(0)
                .getUrl();
        assertThat(decoded(url, "sysparm_query")).isEqualTo("ORDERBYsys_id");
    }

    @Test
    void aFilterValueCannotInjectQuerySyntaxOrParameters() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident")).willReturn(json(200, "{\"result\":[]}")));

        // the caret separates conditions in the encoded query: refused instead of escaped
        assertThatThrownBy(() -> run(
                        "operation", "query", "table", "incident", "filter", Map.of("caller_id", "x^ORactive=true")))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageContaining("must not contain '^'")
                .hasMessageNotContaining("active=true");
        assertThatThrownBy(() ->
                        run("operation", "query", "table", "incident", "filter", Map.of("caller_id", "line\nbreak")))
                .hasMessageContaining("control characters");
        // everything else is percent-encoded, so '&' and '#' stay inside the value
        run("operation", "query", "table", "incident", "filter", Map.of("short_description", "a&sysparm_limit=1#x y"));
        String url = server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident")))
                .get(0)
                .getUrl();
        assertThat(url).contains("a%26sysparm_limit%3D1%23x%20y");
        assertThat(decoded(url, "sysparm_query")).isEqualTo("short_description=a&sysparm_limit=1#x y^ORDERBYsys_id");
        assertThat(decoded(url, "sysparm_limit")).isEqualTo("100");
    }

    @Test
    void queryTextAndFieldNamesAreBounded() {
        assertThatThrownBy(() -> run("operation", "query", "table", "incident", "query", "a".repeat(4001)))
                .hasMessageContaining("longer than 4000 characters");
        assertThatThrownBy(() ->
                        run("operation", "query", "table", "incident", "filter", Map.of("state=1^ORactive", "true")))
                .hasMessageContaining("must hold field names");
        assertThatThrownBy(() -> run("operation", "query", "table", "incident", "orderBy", "-state^ORnumber"))
                .hasMessageContaining("must hold field names");
        assertThatThrownBy(() -> run("operation", "query", "table", "incident", "fields", "number&sysparm_limit"))
                .hasMessageContaining("must hold field names");
        assertThat(server.getAllServeEvents().stream()
                        .filter(e -> e.getRequest().getUrl().startsWith(TABLE))
                        .count())
                .isZero();
    }

    @Test
    void queryPagesThroughSysparmOffsetAndStopsAtMaxRecordsWithTruncated() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .withQueryParam("sysparm_offset", equalTo("0"))
                .willReturn(json(
                        200,
                        "{\"result\":[" + incident("a".repeat(32), "INC1", "one") + ","
                                + incident("b".repeat(32), "INC2", "two") + "]}")));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .withQueryParam("sysparm_offset", equalTo("2"))
                .willReturn(json(
                        200,
                        "{\"result\":[" + incident("c".repeat(32), "INC3", "three") + ","
                                + incident("d".repeat(32), "INC4", "four") + "]}")));
        ServiceNowInstanceConfig config = Fixture.clientCredentials("http://localhost:" + server.port());
        config.setPageSize(2);
        ServiceNowClient paged = Fixture.client(config);

        Map<String, Object> result =
                paged.execute(params("operation", "query", "table", "incident", "maxRecords", 3), true);

        assertThat(result).containsEntry("recordCount", 3).containsEntry("truncated", true);
        List<LoggedRequest> requests = server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident")));
        assertThat(requests).hasSize(2);
        assertThat(decoded(requests.get(0).getUrl(), "sysparm_limit")).isEqualTo("2");
        assertThat(decoded(requests.get(1).getUrl(), "sysparm_limit")).isEqualTo("2");
        assertThat(decoded(requests.get(1).getUrl(), "sysparm_offset")).isEqualTo("2");
        assertThat(result.get("recordsJson").toString()).contains("INC3").doesNotContain("INC4");
    }

    @Test
    void aResultOfExactlyMaxRecordsIsNotTruncated() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .willReturn(json(200, "{\"result\":[" + incident("a".repeat(32), "INC1", "one") + "]}")));

        Map<String, Object> result = run("operation", "query", "table", "incident", "maxRecords", 1);

        // asked for 2 (max + 1), got 1: nothing more matches
        assertThat(result).containsEntry("recordCount", 1).containsEntry("truncated", false);
    }

    // --- fields always carry the sys_id ---------------------------------------------------------

    @Test
    void createUpdateAndGetWithFieldsStillReportTheSysIdBecauseItIsAlwaysRequested() {
        String answer = "{\"result\":{\"number\":\"INC0010001\",\"sys_id\":\"" + INCIDENT + "\"}}";
        server.stubFor(post(urlPathEqualTo(TABLE + "/incident"))
                .withQueryParam("sysparm_fields", equalTo("number,sys_id"))
                .willReturn(json(201, answer)));
        server.stubFor(patch(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withQueryParam("sysparm_fields", equalTo("number,sys_id"))
                .willReturn(json(200, answer)));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withQueryParam("sysparm_fields", equalTo("number,sys_id"))
                .willReturn(json(200, answer)));

        assertThat(run(
                        "operation",
                        "create",
                        "table",
                        "incident",
                        "record",
                        Map.of("short_description", "x"),
                        "fields",
                        "number"))
                .containsEntry("sysId", INCIDENT)
                .containsEntry("number", "INC0010001");
        assertThat(run(
                        "operation",
                        "update",
                        "table",
                        "incident",
                        "sysId",
                        INCIDENT,
                        "record",
                        Map.of("state", "2"),
                        "fields",
                        "number"))
                .containsEntry("sysId", INCIDENT);
        assertThat(run("operation", "get", "table", "incident", "sysId", INCIDENT, "fields", "number,sys_id"))
                .containsEntry("sysId", INCIDENT);
        // a record the answer has no sys_id for still fails loudly
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(200, "{\"result\":{\"number\":\"INC1\"}}")));
        assertThatThrownBy(() -> run("operation", "get", "table", "incident", "sysId", INCIDENT, "fields", "number"))
                .hasMessageContaining("no record sys_id");
    }

    // --- retries: only idempotent operations ------------------------------------------------------

    @Test
    void anUpdateIsNotRetriedAfterAServerErrorBecauseJournalFieldsAppend() {
        server.stubFor(patch(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "table",
                        "incident",
                        "sysId",
                        INCIDENT,
                        "record",
                        Map.of("work_notes", "Reported again")))
                .isInstanceOfSatisfying(
                        ServiceNowApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(503));
        assertThat(server.findAll(patchRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))))
                .hasSize(1);

        // opted in with retry-unsafe-operations
        server.resetRequests();
        ServiceNowInstanceConfig retrying = Fixture.clientCredentials("http://localhost:" + server.port());
        retrying.setRetryUnsafeOperations(true);
        assertThatThrownBy(() -> Fixture.client(retrying)
                        .execute(
                                params(
                                        "operation",
                                        "update",
                                        "table",
                                        "incident",
                                        "sysId",
                                        INCIDENT,
                                        "record",
                                        Map.of("work_notes", "Reported again")),
                                true))
                .isInstanceOf(ServiceNowApiException.class);
        assertThat(server.findAll(patchRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))))
                .hasSize(4);
    }

    @Test
    void aGetAndAQueryAreRetriedAfterAServerError() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("get")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(aResponse().withStatus(502))
                .willSetStateTo("up"));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("get")
                .whenScenarioStateIs("up")
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));

        assertThat(run("operation", "get", "table", "incident", "sysId", INCIDENT))
                .containsEntry("status", 200);
        assertThat(server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))))
                .hasSize(2);
    }

    @Test
    void aDeleteThatFindsTheRecordGoneAfterARetriedServerErrorIsAlreadyDeleted() {
        server.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("delete")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("gone"));
        server.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("delete")
                .whenScenarioStateIs("gone")
                .willReturn(json(404, error("No Record found", "Record doesn't exist"))));

        Map<String, Object> result = run("operation", "delete", "table", "incident", "sysId", INCIDENT);

        assertThat(result)
                .containsEntry("ok", true)
                .containsEntry("status", 404)
                .containsEntry("sysId", INCIDENT)
                .containsEntry("alreadyDeleted", true);
        assertThat(server.findAll(deleteRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))))
                .hasSize(2);
    }

    @Test
    void aDeleteOfAMissingRecordIsNotFoundAndASuccessfulOneIsNotAlreadyDeleted() {
        server.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(404, error("No Record found", "Record doesn't exist"))));
        assertThatThrownBy(() -> run("operation", "delete", "table", "incident", "sysId", INCIDENT))
                .isInstanceOfSatisfying(
                        ServiceNowApiException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND"));

        server.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(aResponse().withStatus(204)));
        assertThat(run("operation", "delete", "table", "incident", "sysId", INCIDENT))
                .containsEntry("alreadyDeleted", false);
    }

    @Test
    void aDeleteAnswered404AfterOnlyA429RetryIsStillNotFound() {
        server.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("delete429")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(aResponse().withStatus(429))
                .willSetStateTo("next"));
        server.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("delete429")
                .whenScenarioStateIs("next")
                .willReturn(json(404, error("No Record found", "x"))));

        assertThatThrownBy(() -> run("operation", "delete", "table", "incident", "sysId", INCIDENT))
                .isInstanceOfSatisfying(
                        ServiceNowApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    // --- paging follows X-Total-Count -------------------------------------------------------------

    /** A server that caps every page at {@code cap} records, whatever sysparm_limit says, like an instance property can. */
    private void stubCappedServer(int total, int cap) {
        stubCappedServer(total, cap, true);
    }

    private void stubCappedServer(int total, int cap, boolean withTotalCount) {
        for (int offset = 0; offset < total; offset += cap) {
            StringBuilder records = new StringBuilder();
            for (int i = offset; i < Math.min(total, offset + cap); i++) {
                records.append(records.length() > 0 ? "," : "")
                        .append(incident(String.format("%032x", i), "INC" + i, "r" + i));
            }
            server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                    .withQueryParam("sysparm_offset", equalTo(String.valueOf(offset)))
                    .willReturn(withTotal(json(200, "{\"result\":[" + records + "]}"), total, withTotalCount)));
        }
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .withQueryParam("sysparm_offset", equalTo(String.valueOf(total)))
                .willReturn(withTotal(json(200, "{\"result\":[]}"), total, withTotalCount)));
    }

    private static ResponseDefinitionBuilder withTotal(
            ResponseDefinitionBuilder response, int total, boolean withTotalCount) {
        return withTotalCount ? response.withHeader("X-Total-Count", String.valueOf(total)) : response;
    }

    @Test
    void aServerCappedPageIsNotTheEndOfTheData() {
        stubCappedServer(5, 2);

        Map<String, Object> result = run("operation", "query", "table", "incident");

        assertThat(result)
                .containsEntry("recordCount", 5)
                .containsEntry("truncated", false)
                .containsEntry("totalCount", 5L);
        assertThat(result.get("recordsJson").toString()).contains("INC0", "INC4");
    }

    @Test
    void aServerCappedQueryOverMaxRecordsReportsTruncatedExactly() {
        stubCappedServer(5, 2);

        // exactly as many as match: complete
        assertThat(run("operation", "query", "table", "incident", "maxRecords", 5))
                .containsEntry("recordCount", 5)
                .containsEntry("truncated", false);
        // fewer than match, the page cap hides the surplus record: still truncated
        assertThat(run("operation", "query", "table", "incident", "maxRecords", 2))
                .containsEntry("recordCount", 2)
                .containsEntry("truncated", true);
        assertThat(run("operation", "query", "table", "incident", "maxRecords", 3))
                .containsEntry("recordCount", 3)
                .containsEntry("truncated", true);
    }

    @Test
    void anEmptyPageWhileTheTotalCountSaysMoreFailsInsteadOfReturningAPartialResult() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .withQueryParam("sysparm_offset", equalTo("0"))
                .willReturn(json(200, "{\"result\":[" + incident("a".repeat(32), "INC1", "one") + "]}")
                        .withHeader("X-Total-Count", "3")));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .withQueryParam("sysparm_offset", equalTo("1"))
                .willReturn(json(200, "{\"result\":[]}").withHeader("X-Total-Count", "3")));

        assertThatThrownBy(() -> run("operation", "query", "table", "incident"))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageContaining("answered no records at offset 1")
                .hasMessageContaining("X-Total-Count says 3");
    }

    @Test
    void theAnswersOfOneQueryAreBoundedInBytes() {
        String big = "x".repeat(17 * 1024 * 1024);
        for (int offset = 0; offset < 2; offset++) {
            server.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                    .withQueryParam("sysparm_offset", equalTo(String.valueOf(offset)))
                    .willReturn(json(
                            200,
                            "{\"result\":[" + incident(String.format("%032x", offset), "INC" + offset, big) + "]}")));
        }
        ServiceNowInstanceConfig config = Fixture.clientCredentials("http://localhost:" + server.port());
        config.setPageSize(1);

        assertThatThrownBy(() -> Fixture.client(config)
                        .execute(params("operation", "query", "table", "incident", "maxRecords", 10), true))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageContaining("larger than " + ServiceNowClient.MAX_QUERY_BYTES + " bytes");
    }

    // --- filter values and allowed-tables ---------------------------------------------------------

    @ParameterizedTest
    @ValueSource(
            strings = {
                "javascript:gs.getUserName()",
                "  JavaScript:gs.getUserID()",
                "\tJAVASCRIPT:1",
                "a@javascript:gs.now()"
            })
    void aFilterValueThatIsAScriptIsRefused(String value) {
        assertThatThrownBy(() -> run("operation", "query", "table", "incident", "filter", Map.of("assigned_to", value)))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageContaining("'javascript:'")
                .hasMessageNotContaining("gs.");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void aFilterValueThatMerelyMentionsJavascriptIsAccepted() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident")).willReturn(json(200, "{\"result\":[]}")));

        run("operation", "query", "table", "incident", "filter", Map.of("short_description", "javascript error"));

        assertThat(server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident"))))
                .hasSize(1);
    }

    @Test
    void allowedTablesAlsoRefuseDottedFieldNamesBecauseTheyReachOtherTables() {
        ServiceNowInstanceConfig config = Fixture.clientCredentials("http://localhost:" + server.port());
        config.setAllowedTables(List.of("incident"));
        ServiceNowClient restricted = Fixture.client(config);

        for (Map<String, Object> call : List.of(
                params("operation", "query", "table", "incident", "fields", "caller_id.email"),
                params("operation", "query", "table", "incident", "filter", Map.of("caller_id.email", "a")),
                params("operation", "query", "table", "incident", "orderBy", "-caller_id.name"),
                params("operation", "get", "table", "incident", "sysId", INCIDENT, "fields", "caller_id.phone"),
                params("operation", "create", "table", "incident", "record", Map.of("caller_id.name", "x")))) {
            assertThatThrownBy(() -> restricted.execute(call, true))
                    .isInstanceOf(ServiceNowException.class)
                    .hasMessageContaining("dotted field name when allowed-tables is set");
        }
        assertThat(server.getAllServeEvents()).isEmpty();

        // without allowed-tables dot-walking is allowed
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident")).willReturn(json(200, "{\"result\":[]}")));
        run("operation", "query", "table", "incident", "fields", "caller_id.email");
    }

    // --- errors ----------------------------------------------------------------------------------

    @Test
    void anErrorAnswerBecomesAnExceptionWithoutServiceNowText() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(
                        404,
                        error(
                                "No Record found",
                                "Record doesn't exist or ACL restricts the record retrieval: Jane Doe"))));

        assertThatThrownBy(() -> run("operation", "get", "table", "incident", "sysId", INCIDENT))
                .isInstanceOfSatisfying(ServiceNowApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND");
                    assertThat(e.getError().message()).isEqualTo("No Record found");
                    assertThat(e.getError().detail()).contains("Jane Doe");
                    assertThat(e.getMessage())
                            .contains("HTTP 404")
                            .doesNotContain("Jane")
                            .doesNotContain("No Record");
                });
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 409})
    void listedErrorCodesBecomeBpmnErrors(int status) {
        server.stubFor(patch(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(status, error("Operation Failed", "Operation against file 'incident' was aborted"))));
        String code = switch (status) {
            case 400 -> "BAD_REQUEST";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            default -> "CONFLICT";
        };

        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "table",
                        "incident",
                        "sysId",
                        INCIDENT,
                        "record",
                        Map.of("state", "7"),
                        "bpmnErrorCodes",
                        code))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
        // not listed: stays an ordinary exception
        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "table",
                        "incident",
                        "sysId",
                        INCIDENT,
                        "record",
                        Map.of("state", "7"),
                        "bpmnErrorCodes",
                        code.equals("NOT_FOUND") ? "CONFLICT" : "NOT_FOUND"))
                .isInstanceOf(ServiceNowApiException.class);
    }

    @Test
    void technicalFailuresCannotBeListedAsBpmnErrors() {
        assertThatThrownBy(() -> run(
                        "operation",
                        "delete",
                        "table",
                        "incident",
                        "sysId",
                        INCIDENT,
                        "bpmnErrorCodes",
                        "UNAUTHORIZED"))
                .hasMessageContaining("may list only [BAD_REQUEST, CONFLICT, FORBIDDEN, NOT_FOUND]");
    }

    @Test
    void anAnswerWithoutResultFailsLoudly() {
        server.stubFor(post(urlPathEqualTo(TABLE + "/incident")).willReturn(json(201, "{\"unexpected\":true}")));
        assertThatThrownBy(() ->
                        run("operation", "create", "table", "incident", "record", Map.of("short_description", "x")))
                .hasMessageContaining("without a 'result' object");

        server.stubFor(get(urlPathEqualTo(TABLE + "/incident")).willReturn(json(200, "{\"result\":{}}")));
        assertThatThrownBy(() -> run("operation", "query", "table", "incident"))
                .hasMessageContaining("without a 'result' array");

        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(200, "{\"result\":{\"number\":\"INC1\"}}")));
        assertThatThrownBy(() -> run("operation", "get", "table", "incident", "sysId", INCIDENT))
                .hasMessageContaining("no record sys_id");

        server.stubFor(get(urlPathEqualTo(TABLE + "/problem")).willReturn(json(200, "<html>proxy</html>")));
        assertThatThrownBy(() -> run("operation", "query", "table", "problem"))
                .hasMessageContaining("not a JSON object")
                .hasMessageNotContaining("proxy");
    }

    // --- parameter validation (no request is made) ----------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"Incident", "incident/../user", "1incident", "incident?x=1", "inc ident", ""})
    void aTableNameIsValidated(String table) {
        assertThatThrownBy(() -> run("operation", "query", "table", table)).isInstanceOf(ServiceNowException.class);
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"9de5069c", "../user", INCIDENT + "?x", "gggggggggggggggggggggggggggggggg", INCIDENT + "00"})
    void aSysIdIsValidated(String sysId) {
        assertThatThrownBy(() -> run("operation", "get", "table", "incident", "sysId", sysId))
                .hasMessageContaining("is not a sys_id");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void recordsAreValidated() {
        assertThatThrownBy(() -> run("operation", "create", "table", "incident"))
                .hasMessageContaining("'record' is required");
        assertThatThrownBy(() -> run("operation", "create", "table", "incident", "record", Map.of()))
                .hasMessageContaining("'record' is required");
        assertThatThrownBy(() ->
                        run("operation", "create", "table", "incident", "record", Map.of("Short Description", "x")))
                .hasMessageContaining("must hold field names");
        assertThatThrownBy(() -> run(
                        "operation", "create", "table", "incident", "record", Map.of("caller_id", Map.of("a", "b"))))
                .hasMessageContaining("sys_id of the referenced record");
        assertThatThrownBy(() -> run("operation", "create", "table", "incident", "record", "[1]"))
                .hasMessageContaining("map or a JSON object");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void unknownOperationsAndParametersAndCredentialsAreRefused() {
        assertThatThrownBy(() -> run("operation", "truncate", "table", "incident"))
                .hasMessageContaining("valid operations: [create, delete, get, query, update]");
        assertThatThrownBy(() -> run("table", "incident")).hasMessageContaining("'operation' is required");
        assertThatThrownBy(() -> run("operation", "get", "table", "incident", "sysId", INCIDENT, "sysparm_limit", 1))
                .hasMessageContaining("unknown parameter 'sysparm_limit'");
        assertThatThrownBy(() -> run("operation", "get", "table", "incident", "sysId", INCIDENT, "password", "p"))
                .hasMessageContaining("is not accepted")
                .hasMessageNotContaining("'p'");
        assertThatThrownBy(() -> run("operation", "query", "table", "incident", "displayValue", "maybe"))
                .hasMessageContaining("true, false or all");
        assertThatThrownBy(() -> run("operation", "query", "table", "incident", "maxRecords", 10_001))
                .hasMessageContaining("between 1 and 10000");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void theDelegateStyleCallIgnoresUnknownLocalVariables() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));

        Map<String, Object> result = client.execute(
                params("operation", "get", "table", "incident", "sysId", INCIDENT, "someProcessVariable", "ignored"),
                false);

        assertThat(result).containsEntry("sysId", INCIDENT);
    }

    @Test
    void allowedTablesRestrictTheCallsBeforeAnyRequest() {
        ServiceNowInstanceConfig config = Fixture.clientCredentials("http://localhost:" + server.port());
        config.setAllowedTables(List.of("incident", "change_request"));
        ServiceNowClient restricted = Fixture.client(config);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident")).willReturn(json(200, "{\"result\":[]}")));

        restricted.execute(params("operation", "query", "table", "incident"), true);
        assertThatThrownBy(() -> restricted.execute(params("operation", "query", "table", "sys_user"), true))
                .hasMessageContaining("table 'sys_user' is not in allowed-tables");
        assertThat(server.findAll(getRequestedFor(urlEqualTo(TABLE + "/sys_user"))))
                .isEmpty();
    }
}
