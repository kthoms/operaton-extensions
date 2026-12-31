/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.havingExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.airtable.Fixture.ATTENDEES;
import static io.github.kthoms.operaton.connector.airtable.Fixture.TOKEN;
import static io.github.kthoms.operaton.connector.airtable.Fixture.error;
import static io.github.kthoms.operaton.connector.airtable.Fixture.json;
import static io.github.kthoms.operaton.connector.airtable.Fixture.params;
import static io.github.kthoms.operaton.connector.airtable.Fixture.record;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation against WireMock in the shapes the Airtable Web API documents
 * (https://airtable.com/developers/web/api/introduction): the request that reaches Airtable (method,
 * path, query, headers, body), the result map, the error mapping and the retry policy including the 30
 * second penalty after HTTP 429 and 422 validation errors.
 */
class AirtableClientTest {

    static final String REC1 = "recATTENDEE000001";
    static final String REC2 = "recATTENDEE000002";
    static final String REC3 = "recATTENDEE000003";

    private static WireMockServer wiremock;

    private final Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
    private AirtableAccountConfig config;
    private AirtableClient client;

    @BeforeAll
    static void start() {
        wiremock = new WireMockServer(wireMockConfig().dynamicPort());
        wiremock.start();
    }

    @AfterAll
    static void stop() {
        wiremock.stop();
    }

    @BeforeEach
    void reset() {
        wiremock.resetAll();
        config = Fixture.account("http://localhost:" + wiremock.port());
        client = Fixture.client(config, sleeper, Clock.systemUTC());
    }

    private Map<String, Object> run(Object... keysAndValues) {
        return client.execute(params(keysAndValues), true);
    }

    private static String records(String... recordJson) {
        return "{\"records\":[" + String.join(",", recordJson) + "]}";
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object value) {
        return (List<Map<String, Object>>) value;
    }

    // --- create -----------------------------------------------------------------------------

    @Test
    void createPostsOneRecordWithTheBearerTokenAndReturnsItsId() {
        wiremock.stubFor(post(urlEqualTo(ATTENDEES))
                .willReturn(json(200, records(record(REC1, "{\"Email\":\"ada@example.com\",\"Seats\":2}")))));

        Map<String, Object> result =
                run("operation", "create", "table", "Attendees", "fields", Map.of("Email", "ada@example.com"));

        assertThat(result)
                .containsEntry("ok", true)
                .containsEntry("operation", "create")
                .containsEntry("status", 200)
                .containsEntry("recordId", REC1)
                .containsEntry("recordIds", List.of(REC1))
                .containsEntry("recordIdsJson", "[\"" + REC1 + "\"]")
                .containsEntry("recordCount", 1);
        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo(ATTENDEES))
                        .withHeader("Authorization", equalTo("Bearer " + TOKEN))
                        .withHeader("Content-Type", equalTo("application/json; charset=UTF-8"))
                        .withRequestBody(equalToJson(
                                "{\"records\":[{\"fields\":{\"Email\":\"ada@example.com\"}}],\"typecast\":false}")));
    }

    @Test
    void createSendsABatchOfTenRecordsInOneRequestWithTypecastAndHasNoSingleRecordId() {
        List<Map<String, Object>> input = new ArrayList<>();
        List<String> answers = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < AirtableClient.MAX_BATCH; i++) {
            input.add(Map.of("Email", "guest" + i + "@example.com"));
            String id = "recBATCH0000000" + i + "0"; // rec + 14 characters
            ids.add(id);
            answers.add(record(id, "{}"));
        }
        wiremock.stubFor(post(urlEqualTo(ATTENDEES)).willReturn(json(200, records(answers.toArray(new String[0])))));

        Map<String, Object> result =
                run("operation", "create", "table", "Attendees", "records", input, "typecast", "true");

        assertThat(result)
                .containsEntry("recordIds", ids)
                .containsEntry("recordCount", 10)
                .containsEntry("recordId", null);
        assertThat(result.get("recordIdsJson").toString()).hasSize(AirtableClient.LONGEST_WRITE_TEXT);
        wiremock.verify(1, postRequestedFor(urlEqualTo(ATTENDEES)));
        wiremock.verify(postRequestedFor(urlEqualTo(ATTENDEES))
                .withRequestBody(equalToJson("{\"typecast\":true}", true, true)));
    }

    @Test
    void elevenRecordsAreRefusedBeforeAnyRequest() {
        List<Map<String, Object>> input = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            input.add(Map.of("Email", "guest" + i + "@example.com"));
        }

        assertThatThrownBy(() -> run("operation", "create", "table", "Attendees", "records", input))
                .isInstanceOf(AirtableException.class)
                .hasMessage("airtable create: Airtable accepts at most 10 records per request, got 11; split the"
                        + " records, for example with a multi-instance task");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void createAcceptsTheRecordsAsJsonTextAndWritesTypedValues() {
        wiremock.stubFor(post(urlEqualTo(ATTENDEES))
                .willReturn(json(200, records(record(REC1, "{}"), record(REC2, "{}")))));
        Map<String, Object> typed = new LinkedHashMap<>();
        typed.put("Seats", new BigDecimal("2.50"));
        typed.put("Confirmed", true);
        typed.put("Day", java.time.LocalDate.of(2026, 3, 14));

        run("operation", "create", "table", "Attendees", "records", "[{\"Email\":\"a@b.io\"},{\"Email\":\"c@d.io\"}]");
        run("operation", "create", "table", "Attendees", "fields", typed);

        wiremock.verify(postRequestedFor(urlEqualTo(ATTENDEES))
                .withRequestBody(equalToJson("{\"records\":[{\"fields\":{\"Email\":\"a@b.io\"}},"
                        + "{\"fields\":{\"Email\":\"c@d.io\"}}],\"typecast\":false}")));
        wiremock.verify(postRequestedFor(urlEqualTo(ATTENDEES))
                .withRequestBody(equalToJson("{\"records\":[{\"fields\":{\"Seats\":2.50,\"Confirmed\":true,"
                        + "\"Day\":\"2026-03-14\"}}],\"typecast\":false}")));
    }

    @Test
    void createIsNotRetriedAfterAServerErrorUnlessConfigured() {
        wiremock.stubFor(post(urlEqualTo(ATTENDEES)).willReturn(json(503, error("RETRIABLE_ERROR", "busy"))));

        assertThatThrownBy(() -> run("operation", "create", "table", "Attendees", "fields", Map.of("A", "b")))
                .isInstanceOfSatisfying(AirtableApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.getMessage())
                            .isEqualTo("Airtable create in the given table (account 'events') failed with HTTP 503"
                                    + " (RETRIABLE_ERROR)");
                });
        wiremock.verify(1, postRequestedFor(urlEqualTo(ATTENDEES)));

        config.setRetryUnsafeOperations(true);
        client = Fixture.client(config, sleeper, Clock.systemUTC());
        wiremock.resetRequests();
        assertThatThrownBy(() -> run("operation", "create", "table", "Attendees", "fields", Map.of("A", "b")))
                .hasMessageContaining("still failing after 3 retries");
        wiremock.verify(4, postRequestedFor(urlEqualTo(ATTENDEES)));
    }

    @Test
    void aRateLimitedCreateWaitsTheThirtySecondPenaltyAndIsRetriedBecauseAirtableDidNotRunIt() {
        wiremock.stubFor(post(urlEqualTo(ATTENDEES))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(429, error("RATE_LIMIT_REACHED", "Rate limit exceeded")))
                .willSetStateTo("open"));
        wiremock.stubFor(post(urlEqualTo(ATTENDEES))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(json(200, records(record(REC1, "{}")))));

        Map<String, Object> result = run("operation", "create", "table", "Attendees", "fields", Map.of("A", "b"));

        assertThat(result).containsEntry("recordId", REC1);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(30));
        wiremock.verify(2, postRequestedFor(urlEqualTo(ATTENDEES)));
    }

    // --- update -----------------------------------------------------------------------------

    @Test
    void updatePatchesOneRecordAndReplaceUsesPut() {
        wiremock.stubFor(patch(urlEqualTo(ATTENDEES)).willReturn(json(200, records(record(REC1, "{\"A\":\"b\"}")))));
        wiremock.stubFor(put(urlEqualTo(ATTENDEES)).willReturn(json(200, records(record(REC1, "{\"A\":\"b\"}")))));

        Map<String, Object> patched =
                run("operation", "update", "table", "Attendees", "recordId", REC1, "fields", Map.of("A", "b"));
        Map<String, Object> replaced = run(
                "operation",
                "update",
                "table",
                "Attendees",
                "recordId",
                REC1,
                "fields",
                Map.of("A", "b"),
                "replace",
                true);

        assertThat(patched).containsEntry("recordId", REC1).containsEntry("status", 200);
        assertThat(replaced).containsEntry("recordId", REC1);
        String body = "{\"records\":[{\"id\":\"" + REC1 + "\",\"fields\":{\"A\":\"b\"}}],\"typecast\":false}";
        wiremock.verify(1, patchRequestedFor(urlEqualTo(ATTENDEES)).withRequestBody(equalToJson(body)));
        wiremock.verify(1, putRequestedFor(urlEqualTo(ATTENDEES)).withRequestBody(equalToJson(body)));
    }

    @Test
    void updateOfSeveralRecordsSendsEachIdAndIsRetriedAfterABadGateway() {
        wiremock.stubFor(patch(urlEqualTo(ATTENDEES))
                .inScenario("gateway")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(502).withBody("Bad Gateway"))
                .willSetStateTo("up"));
        wiremock.stubFor(patch(urlEqualTo(ATTENDEES))
                .inScenario("gateway")
                .whenScenarioStateIs("up")
                .willReturn(json(200, records(record(REC1, "{}"), record(REC2, "{}")))));

        Map<String, Object> result = run(
                "operation",
                "update",
                "table",
                "Attendees",
                "records",
                List.of(
                        Map.of("id", REC1, "fields", Map.of("Status", "Confirmed")),
                        Map.of("id", REC2, "fields", Map.of("Status", "Waitlist"))));

        assertThat(result).containsEntry("recordIds", List.of(REC1, REC2)).containsEntry("recordId", null);
        assertThat(sleeper.waits()).hasSize(1);
        wiremock.verify(2, patchRequestedFor(urlEqualTo(ATTENDEES)));
    }

    @Test
    void updateEntriesNeedExactlyIdAndFields() {
        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "table",
                        "Attendees",
                        "records",
                        List.of(Map.of("fields", Map.of("A", 1)))))
                .hasMessage("airtable update: every entry of 'records' must have exactly the keys 'id' and 'fields'");
        assertThatThrownBy(() -> run("operation", "update", "table", "Attendees", "fields", Map.of("A", 1)))
                .hasMessageStartingWith("airtable update: 'fields' needs 'recordId'");
        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "table",
                        "Attendees",
                        "recordId",
                        REC1,
                        "fields",
                        Map.of("A", 1),
                        "records",
                        List.of()))
                .hasMessage("airtable update: give either 'recordId' with 'fields' or 'records', not both");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    // --- upsert -----------------------------------------------------------------------------

    @Test
    void upsertPatchesWithPerformUpsertAndReportsCreated() {
        wiremock.stubFor(patch(urlEqualTo(ATTENDEES))
                .willReturn(json(
                        200,
                        "{\"createdRecords\":[\"" + REC1 + "\"],\"updatedRecords\":[],\"records\":["
                                + record(REC1, "{\"Email\":\"ada@example.com\",\"Name\":\"Ada\"}") + "]}")));

        Map<String, Object> result = run(
                "operation",
                "upsert",
                "table",
                "Attendees",
                "fieldsToMergeOn",
                "Email",
                "fields",
                Map.of("Email", "ada@example.com", "Name", "Ada"));

        assertThat(result)
                .containsEntry("recordId", REC1)
                .containsEntry("created", true)
                .containsEntry("createdRecordIds", List.of(REC1))
                .containsEntry("createdRecordIdsJson", "[\"" + REC1 + "\"]")
                .containsEntry("updatedRecordIds", List.of())
                .containsEntry("updatedRecordIdsJson", "[]");
        wiremock.verify(
                1,
                patchRequestedFor(urlEqualTo(ATTENDEES))
                        .withRequestBody(equalToJson("{\"performUpsert\":{\"fieldsToMergeOn\":[\"Email\"]},"
                                + "\"records\":[{\"fields\":{\"Email\":\"ada@example.com\",\"Name\":\"Ada\"}}],"
                                + "\"typecast\":false}")));
    }

    @Test
    void upsertOfABatchReportsWhichRecordsWereCreatedAndWhichUpdated() {
        wiremock.stubFor(patch(urlEqualTo(ATTENDEES))
                .willReturn(json(
                        200,
                        "{\"createdRecords\":[\"" + REC2 + "\"],\"updatedRecords\":[\"" + REC1 + "\"],\"records\":["
                                + record(REC1, "{}") + "," + record(REC2, "{}") + "]}")));

        Map<String, Object> result = run(
                "operation",
                "upsert",
                "table",
                "Attendees",
                "fieldsToMergeOn",
                List.of("Email", "Session"),
                "records",
                List.of(
                        Map.of("Email", "ada@example.com", "Session", "Keynote"),
                        Map.of("Email", "bob@example.com", "Session", "Keynote")));

        assertThat(result)
                .containsEntry("recordIds", List.of(REC1, REC2))
                .containsEntry("created", null)
                .containsEntry("createdRecordIds", List.of(REC2))
                .containsEntry("updatedRecordIds", List.of(REC1));
    }

    @Test
    void upsertNeedsOneToThreeMergeFieldsWithAValueInEveryRecord() {
        assertThatThrownBy(() -> run("operation", "upsert", "table", "Attendees", "fields", Map.of("Email", "a")))
                .hasMessage("airtable upsert: 'fieldsToMergeOn' is required: 1 to 3 field names whose values identify"
                        + " a record");
        assertThatThrownBy(() -> run(
                        "operation", "upsert", "table", "T", "fieldsToMergeOn", "A,B,C,D", "fields", Map.of("A", 1)))
                .hasMessageStartingWith("airtable upsert: 'fieldsToMergeOn' is required: 1 to 3");
        assertThatThrownBy(() -> run(
                        "operation",
                        "upsert",
                        "table",
                        "T",
                        "fieldsToMergeOn",
                        "Email",
                        "fields",
                        Map.of("Name", "Ada")))
                .hasMessage("airtable upsert: every record needs a value for the 'fieldsToMergeOn' field 'Email'");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void anUpsertAnswerThatMatchesSeveralRecordsIsAValidationErrorThatCanBeABpmnError() {
        wiremock.stubFor(patch(urlEqualTo(ATTENDEES))
                .willReturn(json(
                        422,
                        error("INVALID_VALUE_FOR_COLUMN", "Field \\\"Email\\\" matched 2 records: ada@example.com"))));

        assertThatThrownBy(() -> run(
                        "operation",
                        "upsert",
                        "table",
                        "Attendees",
                        "fieldsToMergeOn",
                        "Email",
                        "fields",
                        Map.of("Email", "ada@example.com"),
                        "bpmnErrorCodes",
                        "INVALID_VALUE_FOR_COLUMN"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("INVALID_VALUE_FOR_COLUMN");
                    assertThat(e.getMessage()).doesNotContain("ada@example.com");
                });
    }

    // --- delete -----------------------------------------------------------------------------

    @Test
    void deleteSendsTheRecordIdsAsQueryArrayAndReturnsTheDeletedIds() {
        wiremock.stubFor(delete(urlPathEqualTo(ATTENDEES))
                .willReturn(json(
                        200,
                        "{\"records\":[{\"id\":\"" + REC1 + "\",\"deleted\":true},{\"id\":\"" + REC2
                                + "\",\"deleted\":true}]}")));

        Map<String, Object> result = run("operation", "delete", "table", "Attendees", "recordIds", List.of(REC1, REC2));

        assertThat(result).containsEntry("recordIds", List.of(REC1, REC2)).containsEntry("recordCount", 2);
        wiremock.verify(
                1,
                deleteRequestedFor(urlEqualTo(ATTENDEES + "?records%5B%5D=" + REC1 + "&records%5B%5D=" + REC2))
                        .withQueryParam("records[]", havingExactly(REC1, REC2)));
    }

    @Test
    void deleteOfOneRecordIsNotRetriedAfterAServerErrorAndRefusesDuplicates() {
        wiremock.stubFor(delete(urlPathEqualTo(ATTENDEES)).willReturn(json(500, error("SERVER_ERROR", "boom"))));

        assertThatThrownBy(() -> run("operation", "delete", "table", "Attendees", "recordId", REC1))
                .isInstanceOf(AirtableApiException.class)
                .hasMessageContaining("failed with HTTP 500 (SERVER_ERROR)");
        wiremock.verify(1, deleteRequestedFor(urlPathEqualTo(ATTENDEES)));
        assertThatThrownBy(() -> run("operation", "delete", "table", "Attendees", "recordIds", REC1 + "," + REC1))
                .hasMessage("airtable delete: 'recordIds' lists a record more than once");
        assertThatThrownBy(() -> run("operation", "delete", "table", "Attendees"))
                .hasMessage("airtable delete: 'recordId' or 'recordIds' is required");
    }

    @Test
    void deletingAMissingRecordIsNotFoundAndBecomesABpmnErrorOnlyWhenListed() {
        wiremock.stubFor(delete(urlPathEqualTo(ATTENDEES)).willReturn(json(404, "{\"error\":\"NOT_FOUND\"}")));

        assertThatThrownBy(() -> run("operation", "delete", "table", "Attendees", "recordId", REC3))
                .isInstanceOfSatisfying(AirtableApiException.class, e -> {
                    assertThat(e.getType()).isEqualTo("NOT_FOUND");
                    assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND");
                    assertThat(e.getDetail()).isNull();
                    assertThat(e.isTechnical()).isFalse();
                });
        assertThatThrownBy(() -> run(
                        "operation", "delete", "table", "Attendees", "recordId", REC3, "bpmnErrorCodes", "NOT_FOUND"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND"));
    }

    // --- get --------------------------------------------------------------------------------

    @Test
    void getReturnsTheFieldsAsMapAndJsonAndTheCreatedTime() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(json(200, record(REC1, "{\"Email\":\"ada@example.com\",\"Seats\":2}"))));

        Map<String, Object> result = run("operation", "get", "table", "Attendees", "recordId", REC1);

        assertThat(result)
                .containsEntry("status", 200)
                .containsEntry("recordId", REC1)
                .containsEntry("createdTime", "2026-01-15T10:00:00.000Z")
                .containsEntry("fields", Map.of("Email", "ada@example.com", "Seats", 2L))
                .containsEntry("fieldsJson", "{\"Email\":\"ada@example.com\",\"Seats\":2}");
    }

    @Test
    void aTableNameIsEncodedAsOnePathSegment() {
        String path = "/v0/" + Fixture.BASE + "/Sessions%20%2F%20Rooms%3F/" + REC1;
        wiremock.stubFor(get(urlEqualTo(path)).willReturn(json(200, record(REC1, "{}"))));

        run("operation", "get", "table", "Sessions / Rooms?", "recordId", REC1);

        wiremock.verify(1, getRequestedFor(urlEqualTo(path)));
    }

    @Test
    void aGetAnswerForAnotherRecordFailsLoudly() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1)).willReturn(json(200, record(REC2, "{}"))));

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .hasMessage("airtable get: the answer of get from the given table is not the requested record");
    }

    // --- list -------------------------------------------------------------------------------

    @Test
    void listSendsViewFormulaFieldsAndSortAndFollowsTheOffset() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", absent())
                .willReturn(json(
                        200,
                        "{\"records\":[" + record(REC1, "{\"Name\":\"Ada\"}") + "],\"offset\":\"itrA1/" + REC1
                                + "\"}")));
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", equalTo("itrA1/" + REC1))
                .willReturn(json(200, records(record(REC2, "{\"Name\":\"Bob\"}")))));

        Map<String, Object> result = run(
                "operation",
                "list",
                "table",
                "Attendees",
                "view",
                "Confirmed guests",
                "filterByFormula",
                "{Seats} > 0",
                "fields",
                List.of("Name", "Seats"),
                "sortField",
                "Name",
                "sortDirection",
                "DESC");

        assertThat(result).containsEntry("recordCount", 2).containsEntry("truncated", false);
        List<Map<String, Object>> records = listOfMaps(result.get("records"));
        assertThat(records).extracting(r -> r.get("id")).containsExactly(REC1, REC2);
        assertThat(records.get(0)).containsEntry("fields", Map.of("Name", "Ada"));
        assertThat(result.get("recordsJson").toString())
                .isEqualTo("[{\"id\":\"" + REC1 + "\",\"createdTime\":\"2026-01-15T10:00:00.000Z\",\"fields\":"
                        + "{\"Name\":\"Ada\"}},{\"id\":\"" + REC2 + "\",\"createdTime\":\"2026-01-15T10:00:00.000Z\","
                        + "\"fields\":{\"Name\":\"Bob\"}}]");
        wiremock.verify(
                2,
                getRequestedFor(urlPathEqualTo(ATTENDEES))
                        .withQueryParam("view", equalTo("Confirmed guests"))
                        .withQueryParam("filterByFormula", equalTo("{Seats} > 0"))
                        .withQueryParam("fields[]", havingExactly("Name", "Seats"))
                        .withQueryParam("sort[0][field]", equalTo("Name"))
                        .withQueryParam("sort[0][direction]", equalTo("desc")));
        wiremock.verify(getRequestedFor(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", absent())
                .withQueryParam("pageSize", equalTo(String.valueOf(AirtableClient.LIST_PAGE))));
        // the second page asks only for what is left of maxRecords (default 100)
        wiremock.verify(getRequestedFor(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", equalTo("itrA1/" + REC1))
                .withQueryParam("pageSize", equalTo("99")));
    }

    @Test
    void listStopsAtMaxRecordsAndReportsTruncated() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .willReturn(json(
                        200,
                        "{\"records\":[" + record(REC1, "{}") + "," + record(REC2, "{}") + "],\"offset\":\"itrNext/"
                                + REC2 + "\"}")));

        Map<String, Object> result = run("operation", "list", "table", "Attendees", "maxRecords", 2);

        assertThat(result).containsEntry("recordCount", 2).containsEntry("truncated", true);
        wiremock.verify(1, getRequestedFor(urlPathEqualTo(ATTENDEES)).withQueryParam("pageSize", equalTo("2")));
    }

    @Test
    void exactlyMaxRecordsWithoutAnOffsetIsNotTruncatedAndAnEmptyTableIsAnEmptyList() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES)).willReturn(json(200, records(record(REC1, "{}")))));
        assertThat(run("operation", "list", "table", "Attendees", "maxRecords", "1"))
                .containsEntry("recordCount", 1)
                .containsEntry("truncated", false);

        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES)).willReturn(json(200, "{\"records\":[]}")));
        assertThat(run("operation", "list", "table", "Attendees"))
                .containsEntry("recordCount", 0)
                .containsEntry("recordsJson", "[]")
                .containsEntry("truncated", false);
    }

    @Test
    void listDefaultsToAHundredRecordsAndRefusesMoreThanMaxListRecords() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES)).willReturn(json(200, "{\"records\":[]}")));
        run("operation", "list", "table", "Attendees");
        wiremock.verify(getRequestedFor(urlPathEqualTo(ATTENDEES)).withQueryParam("pageSize", equalTo("100")));

        assertThatThrownBy(() -> run("operation", "list", "table", "Attendees", "maxRecords", 1001))
                .hasMessage("airtable list: parameter 'maxRecords' must be between 1 and 1000");
        assertThatThrownBy(() -> run("operation", "list", "table", "Attendees", "maxRecords", 0))
                .hasMessage("airtable list: parameter 'maxRecords' must be between 1 and 1000");
        wiremock.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void matchValuesAreWrittenAsEscapedFormulaLiteralsAndCombinedWithTheFormula() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES)).willReturn(json(200, "{\"records\":[]}")));
        Map<String, Object> match = new LinkedHashMap<>();
        match.put("Email", "x\"),TRUE(),(\"");
        match.put("Seats", 2);
        match.put("Confirmed", false);
        match.put("Score", 1.0e10);
        match.put("Rate", 2.5f);

        run("operation", "list", "table", "Attendees", "filterByFormula", "{Seats} > 0", "match", match);

        wiremock.verify(getRequestedFor(urlPathEqualTo(ATTENDEES))
                .withQueryParam(
                        "filterByFormula",
                        equalTo("AND({Seats} > 0,{Email}=\"x\\\"),TRUE(),(\\\"\",{Seats}=2,{Confirmed}=FALSE(),"
                                + "{Score}=10000000000,{Rate}=2.5)")));
    }

    @Test
    void aSingleMatchIsTheFormulaItselfAndUnsupportedMatchValuesFail() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES)).willReturn(json(200, "{\"records\":[]}")));
        run("operation", "list", "table", "Attendees", "match", Map.of("Email", "ada@example.com"));
        wiremock.verify(getRequestedFor(urlPathEqualTo(ATTENDEES))
                .withQueryParam("filterByFormula", equalTo("{Email}=\"ada@example.com\"")));

        assertThatThrownBy(() -> run("operation", "list", "table", "T", "match", Map.of("Day", List.of(1))))
                .hasMessage("airtable list: a 'match' value must be a text, number or boolean, was List12");
        assertThatThrownBy(() -> run("operation", "list", "table", "T", "match", Map.of("A}", "x")))
                .hasMessage("airtable list: a 'match' field name must not contain '}'; use 'filterByFormula' for it");
        assertThatThrownBy(() -> run("operation", "list", "table", "T", "match", Map.of("A", "x\u0001")))
                .hasMessage("airtable list: the 'match' value for the field 'A' contains a control character (a line"
                        + " break, a tab or similar)");
    }

    @Test
    void emptyOrBlankMatchTextIsRefusedBecauseItWouldMatchEveryEmptyField() {
        for (String blank : List.of("", " ", "\u2003")) {
            assertThatThrownBy(() -> run("operation", "list", "table", "T", "match", Map.of("Email", blank)))
                    .isInstanceOf(AirtableException.class)
                    .hasMessage("airtable list: the 'match' value for the field 'Email' is empty or blank, which would"
                            + " match every record whose field is empty; use 'filterByFormula' (for example"
                            + " {Field}=BLANK()) if that is meant");
        }
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void matchTextWithAnEscapeAirtableDoesNotDocumentIsRefusedWithoutQuotingIt() {
        for (String value : List.of("C:\\secret-path", "secret\nline", "secret\ttab", "secret\u007F")) {
            assertThatThrownBy(() -> run("operation", "list", "table", "T", "match", Map.of("Note", value)))
                    .isInstanceOf(AirtableException.class)
                    .hasMessageStartingWith("airtable list: the 'match' value for the field 'Note' contains a ")
                    .hasMessageNotContaining("secret");
        }
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void aListWhoseAnswersAddUpToMoreThanMaxResultBytesFailsAtThatPage() {
        config.setMaxResultBytes(65_536);
        client = Fixture.client(config, sleeper, Clock.systemUTC());
        String first = padded("{\"records\":[" + record(REC1, "{}") + "],\"offset\":\"itrNext\"}", 32_768);
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", absent())
                .willReturn(json(200, first)));
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", equalTo("itrNext"))
                .willReturn(json(200, padded(records(record(REC2, "{}")), 32_768))));

        // exactly max-result-bytes in all is accepted
        assertThat(run("operation", "list", "table", "Attendees")).containsEntry("recordCount", 2);

        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", equalTo("itrNext"))
                .willReturn(json(200, padded(records(record(REC2, "{}")), 32_769))));
        assertThatThrownBy(() -> run("operation", "list", "table", "Attendees"))
                .isInstanceOf(AirtableException.class)
                .hasMessage("airtable list: the list answers add up to more than 65536 bytes (max-result-bytes) at"
                        + " page 2; narrow the list ('fields', 'filterByFormula', 'match', 'maxRecords') or raise"
                        + " max-result-bytes");
    }

    @Test
    void oneAnswerIsCappedAtMaxResultBytes() {
        config.setMaxResultBytes(65_536);
        client = Fixture.client(config, sleeper, Clock.systemUTC());
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(json(200, padded(record(REC1, "{}"), 65_537))));

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .isInstanceOf(AirtableException.class)
                .hasMessageEndingWith("more than the allowed 65536 bytes (max-result-bytes)")
                .satisfies(e -> assertThat(e.getMessage()).contains("Airtable get from the given table"));

        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(json(200, padded(record(REC1, "{}"), 65_536))));
        assertThat(run("operation", "get", "table", "Attendees", "recordId", REC1))
                .containsEntry("recordId", REC1);
    }

    /** {@code json} followed by spaces up to exactly {@code bytes} bytes (ASCII only). */
    private static String padded(String json, int bytes) {
        return json + " ".repeat(bytes - json.length());
    }

    @Test
    void anEmptyPageWithAnOffsetFailsAfterOneRequest() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES)).willReturn(json(200, "{\"records\":[],\"offset\":\"itr1\"}")));

        assertThatThrownBy(() -> run("operation", "list", "table", "Attendees"))
                .hasMessage("airtable list: the list answer has an empty page with an offset (page 1)");
        wiremock.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void aRequestUrlOf16000CharactersOrMoreIsRefusedBeforeTheCall() {
        String formula = "{Name}=\"" + "x".repeat(16_000) + "\"";

        assertThatThrownBy(() -> run("operation", "list", "table", "Attendees", "filterByFormula", formula))
                .hasMessageStartingWith("airtable list: the request URL would be ")
                .hasMessageEndingWith("shorten 'filterByFormula', 'match' or 'fields'");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void anExpiredOffsetFailsWithTheIteratorErrorType() {
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", absent())
                .willReturn(json(200, "{\"records\":[" + record(REC1, "{}") + "],\"offset\":\"itrOld\"}")));
        wiremock.stubFor(get(urlPathEqualTo(ATTENDEES))
                .withQueryParam("offset", equalTo("itrOld"))
                .willReturn(json(422, error("LIST_RECORDS_ITERATOR_NOT_AVAILABLE", "iterator expired"))));

        assertThatThrownBy(() -> run("operation", "list", "table", "Attendees"))
                .isInstanceOf(AirtableApiException.class)
                .hasMessage("Airtable list the given table (page 2) (account 'events') failed with HTTP 422"
                        + " (LIST_RECORDS_ITERATOR_NOT_AVAILABLE)");
    }

    // --- errors, rate limits and retries ----------------------------------------------------

    @Test
    void aValidationErrorNamesTheTypeButNeverTheValues() {
        wiremock.stubFor(post(urlEqualTo(ATTENDEES))
                .willReturn(json(
                        422,
                        error("INVALID_VALUE_FOR_COLUMN", "Field \\\"Seats\\\" cannot accept the value secret-42"))));

        assertThatThrownBy(() -> run("operation", "create", "table", "Attendees", "fields", Map.of("Seats", "x")))
                .isInstanceOfSatisfying(AirtableApiException.class, e -> {
                    assertThat(e.getMessage())
                            .isEqualTo("Airtable create in the given table (account 'events') failed with HTTP 422"
                                    + " (INVALID_VALUE_FOR_COLUMN)");
                    assertThat(e.getDetail()).isEqualTo("Field \"Seats\" cannot accept the value secret-42");
                    assertThat(e.isTechnical()).isFalse();
                });
    }

    @Test
    void anErrorTypeThatIsNotATokenIsNotEchoedAndAnErrorThatIsNotJsonKeepsTheStatus() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(json(422, "{\"error\":{\"type\":\"ada@example.com\",\"message\":\"m\"}}")));
        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .hasMessageEndingWith("failed with HTTP 422 (no error type)")
                .satisfies(e ->
                        assertThat(((AirtableApiException) e).getErrorCode()).isEqualTo("HTTP_422"));

        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(aResponse().withStatus(413).withBody("<html>too large</html>")));
        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .hasMessageEndingWith("failed with HTTP 413 (no error type)");
    }

    @Test
    void aRateLimitWithRetryAfterWaitsThatLongInsteadOfThePenalty() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(429, error("RATE_LIMIT_REACHED", "x")).withHeader("Retry-After", "2"))
                .willSetStateTo("open"));
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(json(200, record(REC1, "{}"))));

        run("operation", "get", "table", "Attendees", "recordId", REC1);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void thePenaltyIsWaitedForAtMaxRetryWaitAndFailsAtOnceOneSecondAbove() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(429, error("RATE_LIMIT_REACHED", "x")))
                .willSetStateTo("open"));
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(json(200, record(REC1, "{}"))));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        client = Fixture.client(config, sleeper, Clock.systemUTC());

        run("operation", "get", "table", "Attendees", "recordId", REC1);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(30));

        wiremock.resetScenarios();
        wiremock.resetRequests();
        config.setRateLimitPenalty(Duration.ofSeconds(31));
        Fixture.RecordingSleeper second = new Fixture.RecordingSleeper();
        client = Fixture.client(config, second, Clock.systemUTC());
        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .isInstanceOfSatisfying(AirtableApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.isTechnical()).isTrue();
                    assertThat(e.getMessage())
                            .endsWith("failed with HTTP 429 (RATE_LIMIT_REACHED) (the service asks to wait PT31S, more"
                                    + " than max-retry-wait PT30S; the engine's job retry takes over)");
                });
        assertThat(second.waits()).isEmpty();
        wiremock.verify(1, getRequestedFor(urlEqualTo(ATTENDEES + "/" + REC1)));
    }

    @Test
    void aRateLimitThatPersistsFailsAfterMaxRetries() {
        wiremock.stubFor(
                get(urlEqualTo(ATTENDEES + "/" + REC1)).willReturn(json(429, error("RATE_LIMIT_REACHED", "x"))));

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .hasMessageContaining("failed with HTTP 429 (RATE_LIMIT_REACHED) (still failing after 3 retries)");
        wiremock.verify(4, getRequestedFor(urlEqualTo(ATTENDEES + "/" + REC1)));
        assertThat(sleeper.waits()).hasSize(3).allMatch(d -> d.equals(Duration.ofSeconds(30)));
    }

    @Test
    void serverErrorsOfReadsBackOffExponentially() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("down")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(503, error("RETRIABLE_ERROR", "x")))
                .willSetStateTo("two"));
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("down")
                .whenScenarioStateIs("two")
                .willReturn(json(500, error("SERVER_ERROR", "x")))
                .willSetStateTo("up"));
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("down")
                .whenScenarioStateIs("up")
                .willReturn(json(200, record(REC1, "{}"))));

        run("operation", "get", "table", "Attendees", "recordId", REC1);

        List<Duration> waits = sleeper.waits();
        assertThat(waits).hasSize(2);
        assertThat(waits.get(0)).isBetween(Duration.ofMillis(10), Duration.ofMillis(13));
        assertThat(waits.get(1)).isBetween(Duration.ofMillis(20), Duration.ofMillis(25));
    }

    @Test
    void anInvalidTokenFailsAtOnceAndIsNeverABpmnError() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(json(401, error("AUTHENTICATION_REQUIRED", "Authentication required"))));

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .isInstanceOfSatisfying(AirtableApiException.class, e -> {
                    assertThat(e.isTechnical()).isTrue();
                    assertThat(e.getMessage()).doesNotContain(TOKEN);
                });
        wiremock.verify(1, getRequestedFor(urlEqualTo(ATTENDEES + "/" + REC1)));
        wiremock.stubFor(
                get(urlEqualTo(ATTENDEES + "/" + REC1)).willReturn(json(403, error("SOMETHING_NEW", "forbidden"))));
        assertThatThrownBy(() -> run(
                        "operation", "get", "table", "Attendees", "recordId", REC1, "bpmnErrorCodes", "SOMETHING_NEW"))
                .isInstanceOf(AirtableApiException.class);
    }

    @Test
    void technicalTypesAndMalformedCodesAreRefusedInTheList() {
        for (String code : List.of("RATE_LIMIT_REACHED", "AUTHENTICATION_REQUIRED", "HTTP_429", "HTTP_503")) {
            assertThatThrownBy(() -> run("operation", "get", "table", "T", "recordId", REC1, "bpmnErrorCodes", code))
                    .hasMessage("airtable get: 'bpmnErrorCodes' must not list " + code
                            + ": it is a technical failure, not a business outcome; let it become an incident");
        }
        assertThatThrownBy(
                        () -> run("operation", "get", "table", "T", "recordId", REC1, "bpmnErrorCodes", "not-a-code"))
                .hasMessageStartingWith("airtable get: 'bpmnErrorCodes' must list Airtable error types");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void anUnlistedTypeStaysAnExceptionAndAnAnswerWithoutTypeCanBeListedAsHttpStatus() {
        wiremock.stubFor(post(urlEqualTo(ATTENDEES)).willReturn(json(422, error("UNKNOWN_FIELD_NAME", "x"))));
        assertThatThrownBy(() -> run(
                        "operation",
                        "create",
                        "table",
                        "Attendees",
                        "fields",
                        Map.of("A", 1),
                        "bpmnErrorCodes",
                        "NOT_FOUND"))
                .isInstanceOf(AirtableApiException.class);

        wiremock.stubFor(post(urlEqualTo(ATTENDEES)).willReturn(aResponse().withStatus(413)));
        assertThatThrownBy(() -> run(
                        "operation",
                        "create",
                        "table",
                        "Attendees",
                        "fields",
                        Map.of("A", 1),
                        "bpmnErrorCodes",
                        "HTTP_413"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("HTTP_413"));
    }

    // --- a confirmed change whose answer cannot be read (ERR-9) -----------------------------

    @Test
    void aCreateConfirmedWithAnUnreadableAnswerSucceedsWithTheIdsNull() {
        wiremock.stubFor(post(urlEqualTo(ATTENDEES))
                .willReturn(aResponse().withStatus(200).withBody("<html>ok")));

        Map<String, Object> result = run("operation", "create", "table", "Attendees", "fields", Map.of("A", 1));

        assertThat(result)
                .containsEntry("ok", true)
                .containsEntry("status", 200)
                .containsEntry("recordId", null)
                .containsEntry("recordIds", null)
                .containsEntry("recordIdsJson", null)
                .containsEntry("recordCount", null);
        wiremock.verify(1, postRequestedFor(urlEqualTo(ATTENDEES)));
    }

    @Test
    void confirmedUpsertUpdateAndDeleteAnswersOfTheWrongShapeLeaveTheirResultsNull() {
        wiremock.stubFor(patch(urlEqualTo(ATTENDEES)).willReturn(json(200, records(record(REC1, "{}")))));
        Map<String, Object> upsert =
                run("operation", "upsert", "table", "Attendees", "fieldsToMergeOn", "A", "fields", Map.of("A", 1));
        assertThat(upsert)
                .containsEntry("status", 200)
                .containsEntry("recordId", null)
                .containsEntry("created", null)
                .containsEntry("createdRecordIds", null)
                .containsEntry("updatedRecordIdsJson", null);

        wiremock.stubFor(patch(urlEqualTo(ATTENDEES)).willReturn(json(200, "{\"records\":[{\"id\":\"rec1\"}]}")));
        assertThat(run("operation", "update", "table", "Attendees", "recordId", REC1, "fields", Map.of("A", 1)))
                .containsEntry("recordIds", null);

        wiremock.stubFor(delete(urlPathEqualTo(ATTENDEES))
                .willReturn(json(200, "{\"records\":[{\"id\":\"" + REC1 + "\",\"deleted\":false}]}")));
        assertThat(run("operation", "delete", "table", "Attendees", "recordId", REC1))
                .containsEntry("recordIds", null)
                .containsEntry("recordCount", null);
    }

    @Test
    void aReadAnswerThatIsNotAJsonObjectFailsWithoutQuotingIt() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(aResponse().withStatus(200).withBody("[\"ada@example.com\"]")));

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .hasMessage("airtable get: Airtable answered HTTP 200 with a body that is not a JSON object");
    }

    // --- transport bounds -------------------------------------------------------------------

    @Test
    void aServerThatStallsTheBodyFailsWithinTheRequestTimeout() {
        config.setRequestTimeout(Duration.ofMillis(300));
        client = Fixture.client(config, sleeper, Clock.systemUTC());
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(json(200, record(REC1, "{\"Notes\":\"" + "n".repeat(2000) + "\"}"))
                        .withChunkedDribbleDelay(20, 5000)));

        long started = System.nanoTime();
        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .isInstanceOfSatisfying(AirtableException.class, e -> {
                    assertThat(e.getMessage())
                            .isEqualTo("Cannot call Airtable get from the given table (account 'events'):"
                                    + " HttpTimeoutException (check the network, base-url and the timeouts)");
                    assertThat(e.getCause()).isInstanceOf(java.net.http.HttpTimeoutException.class);
                });
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void anAnswerOneByteOverTheCapIsRefused() {
        // whatever max-result-bytes allows, one answer is never read beyond 32 MiB
        config.setMaxResultBytes(AirtableAccountConfig.MAX_RESULT_BYTES);
        client = Fixture.client(config, sleeper, Clock.systemUTC());
        byte[] body = new byte[32 * 1024 * 1024 + 1];
        java.util.Arrays.fill(body, (byte) ' ');
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .willReturn(aResponse().withStatus(200).withBody(body)));

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .isInstanceOf(AirtableException.class)
                .hasMessageStartingWith("Airtable get from the given table (account 'events') answers with ")
                .hasMessageEndingWith("33554432 bytes (max-result-bytes)");
    }

    @Test
    void aConnectionResetFailsWithTheTransportMessageAndIsNotRepeated() {
        wiremock.stubFor(
                patch(urlEqualTo(ATTENDEES)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThatThrownBy(() ->
                        run("operation", "update", "table", "Attendees", "recordId", REC1, "fields", Map.of("A", 1)))
                .isInstanceOfSatisfying(AirtableException.class, e -> {
                    assertThat(e.getMessage())
                            .startsWith("Cannot call Airtable update in the given table (account 'events'): ")
                            .endsWith(" (check the network, base-url and the timeouts)")
                            .doesNotContain(TOKEN);
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                });
        wiremock.verify(1, patchRequestedFor(urlEqualTo(ATTENDEES)));
    }

    @Test
    void theOperationBudgetStopsRetriesThatWouldRunPastMaxCallDuration() {
        Fixture.MovableClock clock = new Fixture.MovableClock();
        config.setMaxCallDuration(Duration.ofSeconds(150));
        Fixture.RecordingSleeper advancing = new Fixture.RecordingSleeper() {
            @Override
            public void sleep(Duration duration) {
                super.sleep(duration);
                clock.advance(Duration.ofSeconds(60));
            }
        };
        client = Fixture.client(config, advancing, clock);
        wiremock.stubFor(
                get(urlEqualTo(ATTENDEES + "/" + REC1)).willReturn(json(429, error("RATE_LIMIT_REACHED", "x"))));

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining("longer than max-call-duration PT2M30S");
        wiremock.verify(3, getRequestedFor(urlEqualTo(ATTENDEES + "/" + REC1)));
    }

    @Test
    void anInterruptDuringTheRetryWaitFailsTheCallAndKeepsTheInterruptFlag() {
        Sleeper interrupted = duration -> {
            throw new InterruptedException("stop");
        };
        client = new AirtableRegistry(Map.of("events", config), null, interrupted, Clock.systemUTC()).account("events");
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1)).willReturn(json(503, error("RETRIABLE_ERROR", "x"))));

        try {
            assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                    .hasMessage(
                            "Interrupted while waiting to retry Airtable get from the given table (account 'events')")
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted(); // clear the flag for the following tests
        }
    }

    // --- parameters -------------------------------------------------------------------------

    @Test
    void invalidParametersFailBeforeAnyRequest() {
        assertThatThrownBy(() -> run("operation", "find"))
                .hasMessage(
                        "Unknown Airtable operation; valid operations: [create, delete, get, list, update, upsert]");
        assertThatThrownBy(() -> run("operation", "get", "recordId", REC1))
                .hasMessage("airtable get: parameter 'table' is required");
        assertThatThrownBy(() -> run("operation", "get", "table", "T", "recordId", "123"))
                .hasMessage("airtable get: 'recordId' is not an Airtable record id ('rec' followed by 14 letters or"
                        + " digits)");
        assertThatThrownBy(() -> run("operation", "get", "table", "T\nX", "recordId", REC1))
                .hasMessageStartingWith("airtable get: 'table' must hold table, view or field names or ids");
        assertThatThrownBy(() -> run("operation", "get", "table", "..", "recordId", REC1))
                .hasMessage("a table name must not be '.' or '..'");
        assertThatThrownBy(() -> run("operation", "get", "table", "T", "recordId", REC1, "fields", "A"))
                .hasMessageStartingWith("airtable get: unknown parameter 'fields'");
        assertThatThrownBy(() -> run("operation", "create", "table", "T"))
                .hasMessage("airtable create: 'fields' (one record) or 'records' (a list of field maps) is required");
        assertThatThrownBy(() -> run("operation", "create", "table", "T", "fields", Map.of()))
                .hasMessageStartingWith("airtable create: parameter 'fields' is required");
        assertThatThrownBy(() -> run("operation", "create", "table", "T", "fields", Map.of("A", 1), "records", "[]"))
                .hasMessage("airtable create: give either 'fields' or 'records', not both");
        assertThatThrownBy(() -> run("operation", "create", "table", "T", "records", "[1]"))
                .hasMessage("airtable create: every entry of 'records' must be a map");
        assertThatThrownBy(() -> run("operation", "create", "table", "T", "records", "{oops"))
                .hasMessage("airtable create: parameter 'records' is not a valid JSON array");
        assertThatThrownBy(() -> run("operation", "create", "table", "T", "fields", Map.of("A", 1), "typecast", "yes"))
                .hasMessage("airtable create: parameter 'typecast' must be true or false");
        assertThatThrownBy(() -> run("operation", "list", "table", "T", "sortDirection", "desc"))
                .hasMessage("airtable list: 'sortDirection' needs 'sortField'");
        assertThatThrownBy(() -> run("operation", "list", "table", "T", "sortField", "A", "sortDirection", "up"))
                .hasMessage("airtable list: 'sortDirection' must be asc or desc");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void theDelegateStyleCallIgnoresUnknownParametersButRefusesCredentialNames() {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1)).willReturn(json(200, record(REC1, "{}"))));
        Map<String, Object> parameters =
                params("operation", "get", "table", "Attendees", "recordId", REC1, "customerNote", "x");

        assertThat(client.execute(parameters, false)).containsEntry("recordId", REC1);
        for (String name : List.of("token", "baseId", "base_url", "personal_access_token")) {
            assertThatThrownBy(() -> client.execute(
                            params("operation", "get", "table", "Attendees", "recordId", REC1, name, "MARKER"), false))
                    .hasMessageContaining("parameter '" + name + "' is not accepted")
                    .hasMessageNotContaining("MARKER");
        }
        wiremock.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void writeResultLengthTellsWhichOperationsChangeAirtable() {
        for (String write : List.of("create", "update", "upsert", "delete")) {
            assertThat(AirtableClient.writeResultLength(params("operation", write)))
                    .as(write)
                    .isEqualTo(201);
        }
        assertThat(AirtableClient.writeResultLength(params("operation", "get"))).isZero();
        assertThat(AirtableClient.writeResultLength(params("operation", "list")))
                .isZero();
        assertThat(AirtableClient.operationId(params("operation", " list "))).isEqualTo("list");
    }

    @Test
    void updateUpsertAndDeleteRefuseElevenRecordsBeforeAnyRequest() {
        List<Map<String, Object>> updates = new ArrayList<>();
        List<Map<String, Object>> upserts = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            String id = "recBOUND0000000" + String.format("%02d", i); // rec + 14 characters
            ids.add(id);
            updates.add(Map.of("id", id, "fields", Map.of("Seats", i)));
            upserts.add(Map.of("Email", "guest" + i + "@example.com"));
        }
        String message = "Airtable accepts at most 10 records per request, got 11";

        assertThatThrownBy(() -> run("operation", "update", "table", "Attendees", "records", updates))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining(message);
        assertThatThrownBy(() -> run(
                        "operation", "upsert", "table", "Attendees", "fieldsToMergeOn", "Email", "records", upserts))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining(message);
        assertThatThrownBy(() -> run("operation", "delete", "table", "Attendees", "recordIds", ids))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining(message);
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    private void stubRateLimitThenOk(String retryAfter) {
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("retry-after")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(429, error("RATE_LIMIT_REACHED", "x")).withHeader("Retry-After", retryAfter))
                .willSetStateTo("open"));
        wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                .inScenario("retry-after")
                .whenScenarioStateIs("open")
                .willReturn(json(200, record(REC1, "{}"))));
    }

    private AirtableClient clientAt(String instant) {
        return Fixture.client(config, sleeper, Clock.fixed(java.time.Instant.parse(instant), java.time.ZoneOffset.UTC));
    }

    @Test
    void aFutureHttpDateInRetryAfterIsWaitedFor() {
        stubRateLimitThenOk("Thu, 31 Dec 2026 12:00:02 GMT");

        clientAt("2026-12-31T12:00:00Z")
                .execute(params("operation", "get", "table", "Attendees", "recordId", REC1), true);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void aPastHttpDateInRetryAfterMeansNoWait() {
        stubRateLimitThenOk("Thu, 31 Dec 2026 11:59:00 GMT");

        clientAt("2026-12-31T12:00:00Z")
                .execute(params("operation", "get", "table", "Attendees", "recordId", REC1), true);

        assertThat(sleeper.waits()).containsExactly(Duration.ZERO);
    }

    @Test
    void anUnparseableRetryAfterFallsBackToThePenalty() {
        stubRateLimitThenOk("soon-ish");

        run("operation", "get", "table", "Attendees", "recordId", REC1);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(30));
    }

    @Test
    void aRetryAfterWithMoreThanEighteenDigitsExceedsMaxRetryWaitAndFailsAtOnce() {
        stubRateLimitThenOk("1234567890123456789");

        assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                .isInstanceOf(AirtableApiException.class)
                .hasMessageContaining("HTTP 429");

        assertThat(sleeper.waits()).isEmpty();
        wiremock.verify(1, getRequestedFor(urlEqualTo(ATTENDEES + "/" + REC1)));
    }

    @Test
    void aRedirectIsNotFollowedAndTheOtherServerSeesNoRequest() {
        com.github.tomakehurst.wiremock.WireMockServer other = new com.github.tomakehurst.wiremock.WireMockServer(
                wireMockConfig().dynamicPort());
        other.start();
        try {
            other.stubFor(get(anyUrl()).willReturn(json(200, record(REC1, "{}"))));
            wiremock.stubFor(get(urlEqualTo(ATTENDEES + "/" + REC1))
                    .willReturn(aResponse()
                            .withStatus(302)
                            .withHeader("Location", "http://localhost:" + other.port() + ATTENDEES + "/" + REC1)));

            assertThatThrownBy(() -> run("operation", "get", "table", "Attendees", "recordId", REC1))
                    .isInstanceOf(AirtableException.class)
                    .hasMessageContaining("HTTP 302");

            other.verify(0, anyRequestedFor(anyUrl()));
        } finally {
            other.stop();
        }
    }
}
