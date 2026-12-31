/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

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
import static io.github.kthoms.operaton.connector.airtable.Fixture.ATTENDEES;
import static io.github.kthoms.operaton.connector.airtable.Fixture.error;
import static io.github.kthoms.operaton.connector.airtable.Fixture.json;
import static io.github.kthoms.operaton.connector.airtable.Fixture.record;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The connector from BPMN on the embedded engine against WireMock: the request that reaches Airtable
 * and the variables the output mapping sets.
 */
class EngineConnectorTest extends AbstractEngineTest {

    static final String ADA = "recATTENDEE000001";
    static final String KEYNOTE = "recSESSION0000001";
    static final String SESSIONS = "/v0/" + Fixture.BASE + "/Sessions";

    @BeforeEach
    void deployProcesses() {
        deploy("airtable-connector");
    }

    private static String records(String... recordJson) {
        return "{\"records\":[" + String.join(",", recordJson) + "]}";
    }

    @Test
    void createPostsTheMappedFieldsAndSetsTheRecordIdAndStatus() {
        WIREMOCK.stubFor(post(urlEqualTo(ATTENDEES)).willReturn(json(200, records(record(ADA, "{}")))));

        ProcessInstance instance = start("at-create", Map.of("email", "ada@example.com", "name", "Ada"));

        assertThat(historic(instance, "attendeeId")).isEqualTo(ADA);
        assertThat(historic(instance, "attendeeStatus")).isEqualTo(200);
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo(ATTENDEES))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.TOKEN))
                        .withRequestBody(equalToJson("{\"records\":[{\"fields\":{\"Email\":\"ada@example.com\","
                                + "\"Name\":\"Ada\"}}],\"typecast\":true}")));
    }

    @Test
    void upsertTwiceCreatesOnceAndTheRepeatUpdatesTheSameRecord() {
        WIREMOCK.stubFor(patch(urlEqualTo(ATTENDEES))
                .inScenario("upsert")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, upsertAnswer(true)))
                .willSetStateTo("exists"));
        WIREMOCK.stubFor(patch(urlEqualTo(ATTENDEES))
                .inScenario("upsert")
                .whenScenarioStateIs("exists")
                .willReturn(json(200, upsertAnswer(false))));

        ProcessInstance first = start("at-upsert", Map.of("email", "ada@example.com", "name", "Ada"));
        ProcessInstance second = start("at-upsert", Map.of("email", "ada@example.com", "name", "Ada"));

        assertThat(historic(first, "attendeeId")).isEqualTo(ADA);
        assertThat(historic(first, "attendeeCreated")).isEqualTo(true);
        assertThat(historic(second, "attendeeId")).isEqualTo(ADA);
        assertThat(historic(second, "attendeeCreated")).isEqualTo(false);
        WIREMOCK.verify(
                2,
                patchRequestedFor(urlEqualTo(ATTENDEES))
                        .withRequestBody(equalToJson("{\"performUpsert\":{\"fieldsToMergeOn\":[\"Email\"]},"
                                + "\"records\":[{\"fields\":{\"Email\":\"ada@example.com\",\"Name\":\"Ada\"}}],"
                                + "\"typecast\":false}")));
    }

    private static String upsertAnswer(boolean created) {
        String ids = "[\"" + ADA + "\"]";
        return "{\"createdRecords\":" + (created ? ids : "[]") + ",\"updatedRecords\":" + (created ? "[]" : ids)
                + ",\"records\":[" + record(ADA, "{\"Email\":\"ada@example.com\"}") + "]}";
    }

    @Test
    void getMapsAFieldIntoAVariableAndTheFieldsAsJson() {
        WIREMOCK.stubFor(get(urlEqualTo(SESSIONS + "/" + KEYNOTE))
                .willReturn(json(200, record(KEYNOTE, "{\"Name\":\"Keynote\",\"Capacity\":120}"))));

        ProcessInstance instance = start("at-get", Map.of("sessionId", KEYNOTE));

        assertThat(historic(instance, "capacity")).isEqualTo(120L);
        assertThat(historic(instance, "sessionJson")).isEqualTo("{\"Name\":\"Keynote\",\"Capacity\":120}");
    }

    @Test
    void listWithAMatchFindsTheFirstRecord() {
        WIREMOCK.stubFor(get(urlPathEqualTo(SESSIONS)).willReturn(json(200, records(record(KEYNOTE, "{}")))));

        ProcessInstance instance = start("at-list", Map.of("sessionName", "Key\"note"));

        assertThat(historic(instance, "found")).isEqualTo(1);
        assertThat(historic(instance, "foundId")).isEqualTo(KEYNOTE);
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(SESSIONS))
                .withQueryParam("filterByFormula", equalTo("{Name}=\"Key\\\"note\""))
                .withQueryParam("pageSize", equalTo("1")));
    }

    @Test
    void updateAndDeleteSetTheirResults() {
        WIREMOCK.stubFor(patch(urlEqualTo(ATTENDEES)).willReturn(json(200, records(record(ADA, "{}")))));
        WIREMOCK.stubFor(delete(urlPathEqualTo(ATTENDEES))
                .willReturn(json(200, "{\"records\":[{\"id\":\"" + ADA + "\",\"deleted\":true}]}")));

        ProcessInstance updated = start("at-update", Map.of("attendeeId", ADA));
        ProcessInstance deleted = start("at-delete", Map.of("attendeeId", ADA));

        assertThat(historic(updated, "updatedId")).isEqualTo(ADA);
        assertThat(historic(deleted, "deletedCount")).isEqualTo(1);
        WIREMOCK.verify(patchRequestedFor(urlEqualTo(ATTENDEES))
                .withRequestBody(equalToJson("{\"records\":[{\"id\":\"" + ADA + "\",\"fields\":{\"Status\":"
                        + "\"Confirmed\"}}],\"typecast\":false}")));
        WIREMOCK.verify(1, deleteRequestedFor(urlEqualTo(ATTENDEES + "?records%5B%5D=" + ADA)));
    }

    @Test
    void aValidationErrorListedInBpmnErrorCodesIsCaughtByTheBoundaryEvent() {
        WIREMOCK.stubFor(post(urlEqualTo(ATTENDEES))
                .willReturn(json(422, error("INVALID_VALUE_FOR_COLUMN", "Field Email cannot accept ada@"))));

        ProcessInstance instance = start("at-invalid", Map.of("email", "ada@"));

        assertThat(endedActivities(instance))
                .contains("error-at-invalid", "endError-at-invalid")
                .doesNotContain("end-at-invalid");
    }

    @Test
    void aValidationErrorWithoutTheListFailsTheTaskWithoutTheValues() {
        WIREMOCK.stubFor(post(urlEqualTo(ATTENDEES))
                .willReturn(json(422, error("INVALID_VALUE_FOR_COLUMN", "Field Email cannot accept ada@"))));

        assertThatThrownBy(() -> start("at-create", Map.of("email", "ada@", "name", "Ada")))
                .hasStackTraceContaining("failed with HTTP 422 (INVALID_VALUE_FOR_COLUMN)")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("ada@"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aRateLimitedCallIsRetriedAfterThePenaltyWithinTheTask() {
        WIREMOCK.stubFor(post(urlEqualTo(ATTENDEES))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(429, error("RATE_LIMIT_REACHED", "Rate limit exceeded"))
                        .withHeader("Retry-After", "0"))
                .willSetStateTo("open"));
        WIREMOCK.stubFor(post(urlEqualTo(ATTENDEES))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(json(200, records(record(ADA, "{}")))));

        ProcessInstance instance = start("at-create", Map.of("email", "ada@example.com", "name", "Ada"));

        assertThat(historic(instance, "attendeeId")).isEqualTo(ADA);
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo(ATTENDEES)));
    }

    @Test
    void aRateLimitAboveMaxRetryWaitFailsTheTaskSoTheEngineCanRetryItLater() {
        WIREMOCK.stubFor(post(urlEqualTo(ATTENDEES))
                .willReturn(json(429, error("RATE_LIMIT_REACHED", "x")).withHeader("Retry-After", "3600")));

        assertThatThrownBy(() -> start("at-create", Map.of("email", "ada@example.com", "name", "Ada")))
                .hasStackTraceContaining("failed with HTTP 429 (RATE_LIMIT_REACHED)")
                .hasStackTraceContaining("more than max-retry-wait");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo(ATTENDEES)));
    }

    @Test
    void aCallThatNamesTheSecondAccountSendsThatAccountsToken() {
        WIREMOCK.stubFor(get(urlEqualTo(SESSIONS + "/" + KEYNOTE)).willReturn(json(200, record(KEYNOTE, "{}"))));

        ProcessInstance instance = start("at-get-wide", Map.of("sessionId", KEYNOTE));

        assertThat(historic(instance, "wideId")).isEqualTo(KEYNOTE);
        WIREMOCK.verify(
                1,
                getRequestedFor(urlEqualTo(SESSIONS + "/" + KEYNOTE))
                        .withHeader("Authorization", equalTo("Bearer " + TestAccounts.WIDE_TOKEN)));
    }
}
