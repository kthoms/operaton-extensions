/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.contact;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.error;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The connector from BPMN on the embedded engine against WireMock: the request that reaches
 * HubSpot and the variables the output mapping sets.
 */
class EngineConnectorTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("hs-connector");
    }

    @Test
    void createPostsTheMappedPropertiesAndSetsIdAndStatus() {
        WIREMOCK.stubFor(
                post(urlEqualTo("/crm/v3/objects/contacts")).willReturn(json(201, contact("101", "ada@example.com"))));

        ProcessInstance instance = start("hs-create", Map.of("email", "ada@example.com", "firstname", "Ada"));

        assertThat(historic(instance, "contactId")).isEqualTo("101");
        assertThat(historic(instance, "contactStatus")).isEqualTo(201);
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts"))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.TOKEN))
                        .withRequestBody(equalToJson(
                                "{\"properties\":{\"email\":\"ada@example.com\",\"firstname\":\"Ada\"}}",
                                false,
                                false)));
    }

    @Test
    void upsertTwiceCreatesOnceAndTheRepeatUpdatesTheSameRecord() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .inScenario("upsert")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, upsertAnswer("101", true)))
                .willSetStateTo("exists"));
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .inScenario("upsert")
                .whenScenarioStateIs("exists")
                .willReturn(json(200, upsertAnswer("101", false))));

        ProcessInstance first = start("hs-upsert", Map.of("email", "ada@example.com", "firstname", "Ada"));
        ProcessInstance second = start("hs-upsert", Map.of("email", "ada@example.com", "firstname", "Ada"));

        assertThat(historic(first, "contactId")).isEqualTo("101");
        assertThat(historic(first, "contactCreated")).isEqualTo(true);
        assertThat(historic(second, "contactId")).isEqualTo("101");
        assertThat(historic(second, "contactCreated")).isEqualTo(false);
        WIREMOCK.verify(
                2,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                        .withRequestBody(
                                equalToJson("{\"inputs\":[{\"idProperty\":\"email\",\"id\":\"ada@example.com\","
                                        + "\"properties\":{\"firstname\":\"Ada\"}}]}")));
    }

    private static String upsertAnswer(String id, boolean created) {
        return "{\"status\":\"COMPLETE\",\"results\":[{\"id\":\"" + id
                + "\",\"properties\":{},\"createdAt\":\"2026-01-15T10:00:00.000Z\","
                + "\"updatedAt\":\"2026-01-15T10:00:00.000Z\",\"archived\":false,\"new\":" + created + "}]}";
    }

    @Test
    void getMapsPropertiesIntoVariablesAndAsAJsonVariable() {
        WIREMOCK.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/101?properties=email,firstname"))
                .willReturn(json(200, contact("101", "ada@example.com"))));

        ProcessInstance instance = start("hs-get", Map.of("contactId", "101"));

        assertThat(historic(instance, "contactEmail")).isEqualTo("ada@example.com");
        assertThat(historic(instance, "contactJson").toString())
                .isEqualTo("{\"createdate\":\"2026-01-15T10:00:00.000Z\",\"email\":\"ada@example.com\","
                        + "\"hs_object_id\":\"101\",\"lastmodifieddate\":\"2026-01-15T10:00:00.000Z\"}");
    }

    @Test
    void searchWithAFilterFromJsonTextSetsTheCountAndAJsonVariable() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .willReturn(json(200, "{\"total\":1,\"results\":[" + contact("101", "ada@example.com") + "]}")));

        ProcessInstance instance = start("hs-search", Map.of("email", "ada@example.com"));

        assertThat(historic(instance, "found")).isEqualTo(1);
        assertThat(historic(instance, "foundJson").toString()).startsWith("[{\"id\":\"101\",\"properties\":{");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                .withRequestBody(equalToJson("{\"filterGroups\":[{\"filters\":[{\"propertyName\":\"email\","
                        + "\"operator\":\"EQ\",\"value\":\"ada@example.com\"}]}],\"limit\":10}")));
    }

    @Test
    void associatePutsTheDefaultAssociation() {
        WIREMOCK.stubFor(put(urlEqualTo("/crm/v4/objects/contacts/101/associations/default/companies/202"))
                .willReturn(json(200, "{\"fromObjectId\":101,\"toObjectId\":202}")));

        ProcessInstance instance = start("hs-associate", Map.of("contactId", "101", "companyId", "202"));

        assertThat(historic(instance, "associateStatus")).isEqualTo(200);
        WIREMOCK.verify(
                1, putRequestedFor(urlEqualTo("/crm/v4/objects/contacts/101/associations/default/companies/202")));
    }

    @Test
    void aConflictListedInBpmnErrorCodesIsCaughtByTheBoundaryEvent() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(409, error("CONFLICT", "Contact already exists. Existing ID: 901", null))));

        ProcessInstance instance = start("hs-conflict", Map.of("email", "ada@example.com"));

        assertThat(endedActivities(instance))
                .contains("conflict-hs-conflict", "endConflict-hs-conflict")
                .doesNotContain("end-hs-conflict");
    }

    @Test
    void aConflictWithoutTheListFailsTheTaskAndLeavesNoInstance() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(409, error("CONFLICT", "Contact already exists. Existing ID: 901", null))));

        assertThatThrownBy(() -> start("hs-create", Map.of("email", "ada@example.com", "firstname", "Ada")))
                .hasStackTraceContaining("failed with HTTP 409 (CONFLICT;")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("901"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aRateLimitedCallIsRetriedAfterRetryAfterWithinTheTask() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "0")
                        .withBody(error("RATE_LIMITS", "secondly limit", null)))
                .willSetStateTo("open"));
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(json(201, contact("101", "ada@example.com"))));

        ProcessInstance instance = start("hs-create", Map.of("email", "ada@example.com", "firstname", "Ada"));

        assertThat(historic(instance, "contactId")).isEqualTo("101");
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    @Test
    void aPersistentRateLimitFailsTheTaskSoTheEngineCanRetryItLater() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "86400")
                        .withBody(error("RATE_LIMITS", "daily limit", null))));

        assertThatThrownBy(() -> start("hs-create", Map.of("email", "ada@example.com", "firstname", "Ada")))
                .hasStackTraceContaining("failed with HTTP 429 (RATE_LIMITS")
                .hasStackTraceContaining("more than max-retry-wait");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    @Test
    void updatePatchesTheRecordAndSetsIdAndStatus() {
        WIREMOCK.stubFor(
                patch(urlEqualTo("/crm/v3/objects/contacts/101")).willReturn(json(200, contact("101", "a@b.io"))));

        ProcessInstance instance = start("hs-update", Map.of("contactId", "101", "jobtitle", "Analyst"));

        assertThat(historic(instance, "updatedId")).isEqualTo("101");
        assertThat(historic(instance, "updatedStatus")).isEqualTo(200);
        WIREMOCK.verify(
                1,
                patchRequestedFor(urlEqualTo("/crm/v3/objects/contacts/101"))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.TOKEN))
                        .withRequestBody(equalToJson("{\"properties\":{\"jobtitle\":\"Analyst\"}}")));
    }

    @Test
    void aMissingRecordListedInBpmnErrorCodesIsCaughtByTheBoundaryEvent() {
        WIREMOCK.stubFor(patch(urlEqualTo("/crm/v3/objects/contacts/999"))
                .willReturn(json(404, error("OBJECT_NOT_FOUND", "resource not found", null))));

        ProcessInstance instance = start("hs-update-missing", Map.of("contactId", "999", "jobtitle", "Analyst"));

        assertThat(endedActivities(instance))
                .contains("notfound-hs-update-missing", "endNotFound-hs-update-missing")
                .doesNotContain("end-hs-update-missing");
        WIREMOCK.verify(1, patchRequestedFor(urlEqualTo("/crm/v3/objects/contacts/999")));
    }

    @Test
    void aCallThatNamesTheSecondAccountSendsThatAccountsToken() {
        WIREMOCK.stubFor(
                get(urlEqualTo("/crm/v3/objects/contacts/101")).willReturn(json(200, contact("101", "a@b.io"))));

        ProcessInstance instance = start("hs-get-wide", Map.of("contactId", "101"));

        assertThat(historic(instance, "wideId")).isEqualTo("101");
        WIREMOCK.verify(
                1,
                getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/101"))
                        .withHeader("Authorization", equalTo("Bearer " + TestAccounts.WIDE_TOKEN)));
        WIREMOCK.verify(
                0,
                getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/101"))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.TOKEN)));
    }
}
