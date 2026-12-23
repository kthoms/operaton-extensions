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
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.TOKEN;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.contact;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.error;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.json;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation against WireMock in the shapes the HubSpot CRM API documents: the request that
 * reaches HubSpot (method, path, query, headers, body), the result map, the error mapping and the
 * retry policy including 429 with {@code Retry-After} and 409 conflicts.
 */
class HubSpotClientTest {

    private static WireMockServer wiremock;

    private final Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
    private HubSpotAccountConfig config;
    private HubSpotClient client;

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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    private Map<String, Object> run(Object... keysAndValues) {
        return client.execute(params(keysAndValues), true);
    }

    // --- create -----------------------------------------------------------------------------

    @Test
    void createPostsThePropertiesWithTheBearerTokenAndReturnsTheId() {
        wiremock.stubFor(
                post(urlEqualTo("/crm/v3/objects/contacts")).willReturn(json(201, contact("101", "ada@example.com"))));

        Map<String, Object> result = run(
                "operation",
                "create",
                "objectType",
                "contacts",
                "properties",
                Map.of("email", "ada@example.com", "firstname", "Ada"));

        assertThat(result)
                .containsExactly(
                        Map.entry("ok", true),
                        Map.entry("operation", "create"),
                        Map.entry("status", 201),
                        Map.entry("id", "101"));
        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts"))
                        .withHeader("Authorization", equalTo("Bearer " + TOKEN))
                        .withHeader("Content-Type", equalTo("application/json; charset=UTF-8"))
                        .withHeader("Accept", equalTo("application/json"))
                        .withRequestBody(equalToJson(
                                "{\"properties\":{\"email\":\"ada@example.com\",\"firstname\":\"Ada\"}}",
                                false,
                                false)));
    }

    @Test
    void createAcceptsThePropertiesAsJsonTextAndAnObjectTypeId() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/0-2")).willReturn(json(201, contact("55", "x@example.com"))));

        Map<String, Object> result =
                run("operation", "create", "objectType", "0-2", "properties", "{\"name\":\"Analytical Engines\"}");

        assertThat(result).containsEntry("id", "55");
        wiremock.verify(postRequestedFor(urlEqualTo("/crm/v3/objects/0-2"))
                .withRequestBody(equalToJson("{\"properties\":{\"name\":\"Analytical Engines\"}}")));
    }

    @Test
    void createWithAnExistingEmailFailsWithTheConflictAndKeepsTheRecordDataOutOfTheMessage() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(
                        409, error("CONFLICT", "Contact already exists. Existing ID: 901 ada@example.com", null))));

        assertThatThrownBy(() -> run(
                        "operation",
                        "create",
                        "objectType",
                        "contacts",
                        "properties",
                        Map.of("email", "ada@example.com")))
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCategory()).isEqualTo("CONFLICT");
                    assertThat(e.getErrorCode()).isEqualTo("CONFLICT");
                    assertThat(e.getCorrelationId()).isEqualTo("8a3f6c3a-8296-4002-b0a6-2a06fecf7c0c");
                    assertThat(e.getDetail()).contains("Existing ID: 901");
                    assertThat(e.getMessage())
                            .isEqualTo("HubSpot create contacts (account 'crm') failed with HTTP 409 (CONFLICT;"
                                    + " correlationId 8a3f6c3a-8296-4002-b0a6-2a06fecf7c0c)")
                            .doesNotContain("ada@example.com")
                            .doesNotContain("901")
                            .doesNotContain(TOKEN);
                });
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    // --- update -----------------------------------------------------------------------------

    @Test
    void updatePatchesTheRecordById() {
        wiremock.stubFor(
                patch(urlEqualTo("/crm/v3/objects/deals/4711")).willReturn(json(200, contact("4711", "d@x.io"))));

        Map<String, Object> result = run(
                "operation",
                "update",
                "objectType",
                "deals",
                "recordId",
                "4711",
                "properties",
                Map.of("dealstage", "closedwon"));

        assertThat(result).containsEntry("status", 200).containsEntry("id", "4711");
        wiremock.verify(patchRequestedFor(urlEqualTo("/crm/v3/objects/deals/4711"))
                .withRequestBody(equalToJson("{\"properties\":{\"dealstage\":\"closedwon\"}}")));
    }

    @Test
    void updateByAUniquePropertyEncodesTheValueAndSendsIdProperty() {
        wiremock.stubFor(patch(urlEqualTo("/crm/v3/objects/contacts/ada%2Bnew%40example.com?idProperty=email"))
                .willReturn(json(200, contact("101", "ada+new@example.com"))));

        Map<String, Object> result = run(
                "operation",
                "update",
                "objectType",
                "contacts",
                "recordId",
                "ada+new@example.com",
                "idProperty",
                "email",
                "properties",
                Map.of("jobtitle", "Analyst"));

        assertThat(result).containsEntry("id", "101");
        wiremock.verify(
                1, patchRequestedFor(urlEqualTo("/crm/v3/objects/contacts/ada%2Bnew%40example.com?idProperty=email")));
    }

    @Test
    void updateOfAMissingRecordIsAnObjectNotFoundError() {
        wiremock.stubFor(patch(urlEqualTo("/crm/v3/objects/contacts/999"))
                .willReturn(json(404, error("OBJECT_NOT_FOUND", "resource not found", null))));

        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "objectType",
                        "contacts",
                        "recordId",
                        "999",
                        "properties",
                        Map.of("a", "b")))
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("OBJECT_NOT_FOUND");
                    assertThat(e.isTechnical()).isFalse();
                });
    }

    // --- upsert -----------------------------------------------------------------------------

    private static String upsertAnswer(String id, boolean created) {
        return "{\"status\":\"COMPLETE\",\"results\":[{\"id\":\"" + id
                + "\",\"properties\":{\"email\":\"ada@example.com\","
                + "\"hs_object_id\":\"" + id + "\"},\"createdAt\":\"2026-01-15T10:00:00.000Z\","
                + "\"updatedAt\":\"2026-01-15T10:00:00.000Z\",\"archived\":false,\"new\":" + created + "}],"
                + "\"startedAt\":\"2026-01-15T10:00:00.000Z\",\"completedAt\":\"2026-01-15T10:00:00.100Z\"}";
    }

    @Test
    void upsertSendsOneBatchInputKeyedByTheUniquePropertyAndReportsCreated() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .willReturn(json(200, upsertAnswer("101", true))));

        Map<String, Object> result = run(
                "operation",
                "upsert",
                "objectType",
                "contacts",
                "idProperty",
                "email",
                "idValue",
                "ada@example.com",
                "properties",
                Map.of("firstname", "Ada"));

        assertThat(result)
                .containsExactly(
                        Map.entry("ok", true),
                        Map.entry("operation", "upsert"),
                        Map.entry("status", 200),
                        Map.entry("id", "101"),
                        Map.entry("created", true));
        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                        .withRequestBody(
                                equalToJson("{\"inputs\":[{\"idProperty\":\"email\",\"id\":\"ada@example.com\","
                                        + "\"properties\":{\"firstname\":\"Ada\"}}]}")));
    }

    @Test
    void upsertOfAnExistingRecordReportsNotCreatedAndCreatesNoDuplicateOnARepeat() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .willReturn(json(200, upsertAnswer("101", false))));
        Object[] call = {
            "operation",
            "upsert",
            "objectType",
            "contacts",
            "idProperty",
            "email",
            "idValue",
            "ada@example.com",
            "properties",
            Map.of("firstname", "Ada")
        };

        Map<String, Object> first = run(call);
        Map<String, Object> second = run(call);

        assertThat(first).containsEntry("id", "101").containsEntry("created", false);
        assertThat(second).isEqualTo(first);
    }

    @Test
    void upsertIsRetriedAfterAServerErrorBecauseItCannotDuplicate() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(503, error("INTERNAL_ERROR", "unavailable", null)))
                .willSetStateTo("ok"));
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .inScenario("flaky")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, upsertAnswer("101", true))));

        Map<String, Object> result = run(
                "operation",
                "upsert",
                "objectType",
                "contacts",
                "idProperty",
                "email",
                "idValue",
                "ada@example.com",
                "properties",
                Map.of("firstname", "Ada"));

        assertThat(result).containsEntry("id", "101");
        wiremock.verify(2, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/batch/upsert")));
        assertThat(sleeper.waits()).hasSize(1);
    }

    @Test
    void aMultiStatusUpsertAnswerWithAnErrorFailsWithItsCategoryAndCode() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .willReturn(json(
                        207,
                        "{\"status\":\"COMPLETE\",\"results\":[],\"numErrors\":1,\"errors\":[{\"status\":\"error\","
                                + "\"category\":\"VALIDATION_ERROR\",\"message\":\"Property values were not valid:"
                                + " ada@example.com\",\"errors\":[{\"message\":\"x\",\"code\":\"PROPERTY_DOESNT_EXIST\"}],"
                                + "\"context\":{\"ids\":[\"ada@example.com\"]}}],\"startedAt\":\"2026-01-15T10:00:00.000Z\","
                                + "\"completedAt\":\"2026-01-15T10:00:00.100Z\"}")));

        assertThatThrownBy(() -> run(
                        "operation",
                        "upsert",
                        "objectType",
                        "contacts",
                        "idProperty",
                        "email",
                        "idValue",
                        "ada@example.com",
                        "properties",
                        Map.of("nope", "1")))
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(207);
                    assertThat(e.getErrorCode()).isEqualTo("VALIDATION_ERROR");
                    assertThat(e.getCodes()).containsExactly("PROPERTY_DOESNT_EXIST");
                    assertThat(e.getMessage())
                            .isEqualTo("HubSpot upsert contacts by email (account 'crm') failed with HTTP 207"
                                    + " (VALIDATION_ERROR: PROPERTY_DOESNT_EXIST)");
                });
    }

    @Test
    void anUpsertAnswerWithoutTheNewFlagFailsLoudly() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .willReturn(json(200, "{\"status\":\"COMPLETE\",\"results\":[{\"id\":\"101\",\"properties\":{}}]}")));

        assertThatThrownBy(() -> run(
                        "operation",
                        "upsert",
                        "objectType",
                        "contacts",
                        "idProperty",
                        "email",
                        "idValue",
                        "a@b.io",
                        "properties",
                        Map.of("firstname", "A")))
                .isInstanceOf(HubSpotException.class)
                .hasMessage("hubspot upsert: the upsert result of contacts has no boolean 'new'");
    }

    // --- get --------------------------------------------------------------------------------

    @Test
    void getReadsTheRequestedPropertiesAndReturnsThemAsMapAndJson() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/101?properties=email,firstname"))
                .willReturn(json(200, contact("101", "ada@example.com"))));

        Map<String, Object> result =
                run("operation", "get", "objectType", "contacts", "recordId", "101", "properties", "email,firstname");

        assertThat(result)
                .containsEntry("status", 200)
                .containsEntry("id", "101")
                .containsEntry("createdAt", "2026-01-15T10:00:00.000Z")
                .containsEntry("archived", false);
        assertThat(castMap(result.get("properties")))
                .containsEntry("email", "ada@example.com")
                .containsEntry("hs_object_id", "101");
        assertThat((String) result.get("propertiesJson"))
                .isEqualTo("{\"createdate\":\"2026-01-15T10:00:00.000Z\",\"email\":\"ada@example.com\","
                        + "\"hs_object_id\":\"101\",\"lastmodifieddate\":\"2026-01-15T10:00:00.000Z\"}");
        wiremock.verify(getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/101?properties=email,firstname"))
                .withHeader("Authorization", equalTo("Bearer " + TOKEN)));
    }

    @Test
    void getByAUniquePropertySendsIdProperty() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/companies/acme.example?idProperty=domain&properties=name"))
                .willReturn(json(200, contact("77", "x@y.z"))));

        Map<String, Object> result = run(
                "operation",
                "get",
                "objectType",
                "companies",
                "recordId",
                "acme.example",
                "idProperty",
                "domain",
                "properties",
                List.of("name"));

        assertThat(result).containsEntry("id", "77");
    }

    // --- search -----------------------------------------------------------------------------

    @Test
    void searchSendsFiltersSortAndProperties() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .willReturn(json(200, "{\"total\":1,\"results\":[" + contact("101", "ada@example.com") + "]}")));

        Map<String, Object> result = run(
                "operation",
                "search",
                "objectType",
                "contacts",
                "filters",
                List.of(
                        Map.of("property", "email", "operator", "EQ", "value", "ada@example.com"),
                        Map.of("property", "lifecyclestage", "operator", "IN", "values", List.of("lead", "customer")),
                        Map.of("property", "hs_lead_status", "operator", "HAS_PROPERTY")),
                "query",
                "Ada",
                "properties",
                "email",
                "sortProperty",
                "createdate",
                "sortDirection",
                "descending",
                "maxRecords",
                50);

        assertThat(result)
                .containsEntry("status", 200)
                .containsEntry("recordCount", 1)
                .containsEntry("total", 1L);
        assertThat(result).containsEntry("truncated", false);
        assertThat((List<?>) result.get("records")).hasSize(1);
        assertThat((String) result.get("recordsJson")).startsWith("[{\"id\":\"101\"");
        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                        .withRequestBody(equalToJson("{\"filterGroups\":[{\"filters\":["
                                + "{\"propertyName\":\"email\",\"operator\":\"EQ\",\"value\":\"ada@example.com\"},"
                                + "{\"propertyName\":\"lifecyclestage\",\"operator\":\"IN\",\"values\":[\"lead\",\"customer\"]},"
                                + "{\"propertyName\":\"hs_lead_status\",\"operator\":\"HAS_PROPERTY\"}]}],"
                                + "\"query\":\"Ada\",\"properties\":[\"email\"],"
                                + "\"sorts\":[{\"propertyName\":\"createdate\",\"direction\":\"DESCENDING\"}],"
                                + "\"limit\":50}")));
    }

    @Test
    void searchFollowsThePagingCursorInPagesOf200() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .withRequestBody(equalToJson("{\"limit\":200}", true, true))
                .willReturn(json(200, page(0, 200, 240, "200"))));
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .withRequestBody(equalToJson("{\"limit\":100,\"after\":\"200\"}", true, true))
                .willReturn(json(200, page(200, 240, 240, null))));

        Map<String, Object> result = run("operation", "search", "objectType", "contacts", "maxRecords", 300);

        assertThat(result)
                .containsEntry("recordCount", 240)
                .containsEntry("total", 240L)
                .containsEntry("truncated", false);
        wiremock.verify(2, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search")));
    }

    @Test
    void searchStopsAtMaxRecordsAndReportsTruncated() {
        wiremock.stubFor(
                post(urlEqualTo("/crm/v3/objects/contacts/search")).willReturn(json(200, page(0, 5, 240, "5"))));

        Map<String, Object> result = run("operation", "search", "objectType", "contacts", "maxRecords", 5);

        assertThat(result)
                .containsEntry("recordCount", 5)
                .containsEntry("total", 240L)
                .containsEntry("truncated", true);
        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                        .withRequestBody(equalToJson("{\"limit\":5}", true, true)));
    }

    @Test
    void searchDefaultsToAHundredRecords() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .willReturn(json(200, "{\"total\":0,\"results\":[]}")));

        Map<String, Object> result = run("operation", "search", "objectType", "contacts");

        assertThat(result).containsEntry("recordCount", 0).containsEntry("truncated", false);
        wiremock.verify(postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                .withRequestBody(equalToJson("{\"limit\":100}", true, true)));
    }

    private static String page(int from, int to, int total, String after) {
        StringBuilder out = new StringBuilder("{\"total\":" + total + ",\"results\":[");
        for (int i = from; i < to; i++) {
            out.append(i > from ? "," : "").append(contact(String.valueOf(1000 + i), "u" + i + "@example.com"));
        }
        out.append(']');
        if (after != null) {
            out.append(",\"paging\":{\"next\":{\"after\":\"").append(after).append("\"}}");
        }
        return out.append('}').toString();
    }

    @Test
    void aSearchAboveTheConfiguredMaximumIsRefusedBeforeTheCall() {
        config.setMaxSearchRecords(500);
        client = Fixture.client(config, sleeper, Clock.systemUTC());

        assertThatThrownBy(() -> run("operation", "search", "objectType", "contacts", "maxRecords", 501))
                .isInstanceOf(HubSpotException.class)
                .hasMessage("hubspot search: parameter 'maxRecords' must be between 1 and 500");
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    // --- associate --------------------------------------------------------------------------

    @Test
    void associateWithoutATypeUsesTheDefaultAssociation() {
        wiremock.stubFor(put(urlEqualTo("/crm/v4/objects/contacts/101/associations/default/companies/202"))
                .willReturn(json(
                        200,
                        "{\"fromObjectTypeId\":\"0-1\",\"fromObjectId\":101,\"toObjectTypeId\":\"0-2\","
                                + "\"toObjectId\":202,\"labels\":[]}")));

        Map<String, Object> result = run(
                "operation",
                "associate",
                "fromObjectType",
                "contacts",
                "fromObjectId",
                "101",
                "toObjectType",
                "companies",
                "toObjectId",
                "202");

        assertThat(result)
                .containsExactly(
                        Map.entry("ok", true),
                        Map.entry("operation", "associate"),
                        Map.entry("status", 200),
                        Map.entry("fromId", "101"),
                        Map.entry("toId", "202"));
        wiremock.verify(
                1, putRequestedFor(urlEqualTo("/crm/v4/objects/contacts/101/associations/default/companies/202")));
    }

    @Test
    void associateWithATypeIdSendsTheLabelBody() {
        wiremock.stubFor(put(urlEqualTo("/crm/v4/objects/deals/9/associations/contacts/101"))
                .willReturn(json(200, "{\"fromObjectId\":9,\"toObjectId\":101}")));

        run(
                "operation",
                "associate",
                "fromObjectType",
                "deals",
                "fromObjectId",
                "9",
                "toObjectType",
                "contacts",
                "toObjectId",
                "101",
                "associationTypeId",
                3);

        wiremock.verify(
                1,
                putRequestedFor(urlEqualTo("/crm/v4/objects/deals/9/associations/contacts/101"))
                        .withRequestBody(equalToJson(
                                "[{\"associationCategory\":\"HUBSPOT_DEFINED\",\"associationTypeId\":3}]")));
    }

    // --- errors, rate limits and retries ----------------------------------------------------

    @Test
    void aRateLimitedCallWaitsForRetryAfterAndSucceeds() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Content-Type", "application/json")
                        .withHeader("Retry-After", "2")
                        .withBody("{\"status\":\"error\",\"message\":\"You have reached your secondly limit.\","
                                + "\"errorType\":\"RATE_LIMIT\",\"correlationId\":\"c-1\","
                                + "\"policyName\":\"SECONDLY\",\"requestId\":\"r-1\"}"))
                .willSetStateTo("open"));
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(json(201, contact("101", "ada@example.com"))));

        Map<String, Object> result =
                run("operation", "create", "objectType", "contacts", "properties", Map.of("email", "ada@example.com"));

        assertThat(result).containsEntry("id", "101");
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));
        wiremock.verify(2, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    @Test
    void aRateLimitWithoutRetryAfterBacksOffExponentially() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(429, error("RATE_LIMITS", "too many", null)))
                .willSetStateTo("two"));
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .inScenario("limit")
                .whenScenarioStateIs("two")
                .willReturn(json(429, error("RATE_LIMITS", "too many", null)))
                .willSetStateTo("open"));
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .inScenario("limit")
                .whenScenarioStateIs("open")
                .willReturn(json(200, contact("1", "a@b.io"))));

        run("operation", "get", "objectType", "contacts", "recordId", "1");

        List<Duration> waits = sleeper.waits();
        assertThat(waits).hasSize(2);
        assertThat(waits.get(0)).isBetween(Duration.ofMillis(10), Duration.ofMillis(13));
        assertThat(waits.get(1)).isBetween(Duration.ofMillis(20), Duration.ofMillis(25));
    }

    @Test
    void aRetryAfterBeyondMaxRetryWaitFailsAtOnceWithoutWaiting() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "3600")
                        .withBody(error("RATE_LIMITS", "You have reached your daily limit.", null))));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.isTechnical()).isTrue();
                    assertThat(e.getMessage()).contains("the service asks to wait PT1H, more than max-retry-wait PT5S");
                });
        assertThat(sleeper.waits()).isEmpty();
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    @Test
    void aRateLimitThatPersistsFailsAfterMaxRetriesSoTheEngineRetriesTheJobLater() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withBody(error("RATE_LIMITS", "secondly", null))));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .isInstanceOf(HubSpotApiException.class)
                .hasMessageContaining("failed with HTTP 429 (RATE_LIMITS")
                .hasMessageContaining("still failing after 3 retries");
        wiremock.verify(4, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
        assertThat(sleeper.waits()).hasSize(3).allMatch(d -> d.equals(Duration.ofSeconds(1)));
    }

    @Test
    void retryAfterAsAnHttpDateIsHonoured() {
        Fixture.MovableClock clock = new Fixture.MovableClock();
        client = Fixture.client(config, sleeper, clock);
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .inScenario("date")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "Thu, 15 Jan 2026 10:00:03 GMT"))
                .willSetStateTo("open"));
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .inScenario("date")
                .whenScenarioStateIs("open")
                .willReturn(json(200, contact("1", "a@b.io"))));

        run("operation", "get", "objectType", "contacts", "recordId", "1");

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void createIsNotRetriedAfterAServerErrorUnlessConfigured() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(502, error("INTERNAL_ERROR", "bad gateway", null))));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .isInstanceOfSatisfying(
                        HubSpotApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(502));
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));

        wiremock.resetRequests();
        config.setRetryUnsafeOperations(true);
        HubSpotClient unsafe = Fixture.client(config, sleeper, Clock.systemUTC());
        assertThatThrownBy(() -> unsafe.execute(
                        params("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")), true))
                .hasMessageContaining("still failing after 3 retries");
        wiremock.verify(4, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    @Test
    void updateIsRetriedAfterAServerErrorBecauseItIsIdempotent() {
        wiremock.stubFor(patch(urlEqualTo("/crm/v3/objects/contacts/1"))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(504, error("INTERNAL_ERROR", "timeout", null)))
                .willSetStateTo("ok"));
        wiremock.stubFor(patch(urlEqualTo("/crm/v3/objects/contacts/1"))
                .inScenario("flaky")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, contact("1", "a@b.io"))));

        Map<String, Object> result =
                run("operation", "update", "objectType", "contacts", "recordId", "1", "properties", Map.of("a", "b"));

        assertThat(result).containsEntry("id", "1");
        wiremock.verify(2, patchRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1")));
    }

    @Test
    void anInvalidTokenFailsAtOnceWithoutLeakingIt() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(json(
                        401,
                        "{\"status\":\"error\",\"message\":\"Authentication credentials not found. Bearer " + TOKEN
                                + "\",\"correlationId\":\"c-2\",\"category\":\"INVALID_AUTHENTICATION\"}")));

        assertThatThrownBy(() -> run("operation", "get", "objectType", "contacts", "recordId", "1"))
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.isTechnical()).isTrue();
                    assertThat(e.getMessage())
                            .isEqualTo("HubSpot get contacts (account 'crm') failed with HTTP 401"
                                    + " (INVALID_AUTHENTICATION; correlationId c-2)")
                            .doesNotContain(TOKEN);
                });
        wiremock.verify(1, getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1")));
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aValidationErrorNamesTheDetailCodesButNotTheValues() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(
                        400,
                        "{\"status\":\"error\",\"message\":\"Property values were not valid: ada@example.com\","
                                + "\"correlationId\":\"c-3\",\"errors\":[{\"message\":\"Property \\\"nope\\\" does not exist\","
                                + "\"code\":\"PROPERTY_DOESNT_EXIST\",\"context\":{\"propertyName\":[\"nope\"]}}],"
                                + "\"category\":\"VALIDATION_ERROR\"}")));

        assertThatThrownBy(() -> run(
                        "operation",
                        "create",
                        "objectType",
                        "contacts",
                        "properties",
                        Map.of("email", "ada@example.com")))
                .isInstanceOfSatisfying(
                        HubSpotApiException.class,
                        e -> assertThat(e.getMessage())
                                .isEqualTo(
                                        "HubSpot create contacts (account 'crm') failed with HTTP 400 (VALIDATION_ERROR:"
                                                + " PROPERTY_DOESNT_EXIST; correlationId c-3)"));
    }

    @Test
    void anErrorAnswerThatIsNotJsonStillFailsWithTheStatus() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(aResponse().withStatus(400).withBody("<html>MARKER-body</html>")));

        assertThatThrownBy(() -> run("operation", "get", "objectType", "contacts", "recordId", "1"))
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("HTTP_400");
                    assertThat(e.getMessage())
                            .isEqualTo("HubSpot get contacts (account 'crm') failed with HTTP 400 (no category)");
                });
    }

    @Test
    void aSuccessAnswerThatIsNotAJsonObjectFailsWithoutQuotingIt() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(aResponse().withStatus(201).withBody("<html>MARKER-body</html>")));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .isInstanceOf(HubSpotException.class)
                .hasMessage("hubspot create: HubSpot answered HTTP 201 with a body that is not a JSON object");
    }

    @Test
    void aCreateAnswerWithoutAnIdFailsLoudly() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts")).willReturn(json(201, "{\"properties\":{}}")));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .hasMessage("hubspot create: the answer of create contacts has no record id");
    }

    @Test
    void theOperationBudgetStopsRetriesThatWouldRunPastMaxCallDuration() {
        Fixture.MovableClock clock = new Fixture.MovableClock();
        config.setMaxCallDuration(Duration.ofSeconds(60));
        Fixture.RecordingSleeper advancing = new Fixture.RecordingSleeper() {
            @Override
            public void sleep(Duration duration) {
                super.sleep(duration);
                clock.advance(Duration.ofSeconds(30));
            }
        };
        client = Fixture.client(config, advancing, clock);
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "5")));

        assertThatThrownBy(() -> run("operation", "get", "objectType", "contacts", "recordId", "1"))
                .isInstanceOf(HubSpotException.class)
                .hasMessageContaining("longer than max-call-duration PT1M");
        wiremock.verify(2, getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1")));
    }

    // --- bpmnErrorCodes ---------------------------------------------------------------------

    @Test
    void aListedCategoryBecomesABpmnErrorWithThatCode() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(409, error("CONFLICT", "Contact already exists. Existing ID: 901", null))));

        assertThatThrownBy(() -> run(
                        "operation",
                        "create",
                        "objectType",
                        "contacts",
                        "properties",
                        Map.of("email", "a@b.io"),
                        "bpmnErrorCodes",
                        "CONFLICT,OBJECT_NOT_FOUND"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("CONFLICT");
                    assertThat(e.getMessage()).doesNotContain("901");
                    assertThat(e.getCause()).isInstanceOf(HubSpotApiException.class);
                });
    }

    @Test
    void anUnlistedCategoryStaysAnException() {
        wiremock.stubFor(
                post(urlEqualTo("/crm/v3/objects/contacts")).willReturn(json(409, error("CONFLICT", "exists", null))));

        assertThatThrownBy(() -> run(
                        "operation",
                        "create",
                        "objectType",
                        "contacts",
                        "properties",
                        Map.of("email", "a@b.io"),
                        "bpmnErrorCodes",
                        List.of("VALIDATION_ERROR")))
                .isInstanceOf(HubSpotApiException.class);
    }

    @Test
    void aCategorylessAnswerCanBeListedAsHttpStatus() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(aResponse().withStatus(404)));

        assertThatThrownBy(() -> run(
                        "operation", "get", "objectType", "contacts", "recordId", "1", "bpmnErrorCodes", "HTTP_404"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("HTTP_404"));
    }

    @Test
    void anAnswerForCredentialsPermissionsOrRateLimitNeverBecomesABpmnError() {
        for (int status : new int[] {401, 403, 429}) {
            wiremock.resetAll();
            wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                    .willReturn(aResponse()
                            .withStatus(status)
                            .withHeader("Retry-After", "3600")
                            .withBody(error("SOME_CATEGORY", "no", null))));

            assertThatThrownBy(() -> run(
                            "operation",
                            "get",
                            "objectType",
                            "contacts",
                            "recordId",
                            "1",
                            "bpmnErrorCodes",
                            "SOME_CATEGORY"))
                    .as("HTTP " + status)
                    .isInstanceOf(HubSpotApiException.class);
        }
    }

    @Test
    void technicalCategoriesAndMalformedCodesAreRefusedInTheList() {
        for (String code : List.of(
                "INVALID_AUTHENTICATION",
                "MISSING_SCOPES",
                "RATE_LIMITS",
                "HTTP_401",
                "HTTP_403",
                "HTTP_429",
                "HTTP_500",
                "HTTP_503")) {
            assertThatThrownBy(() ->
                            run("operation", "get", "objectType", "contacts", "recordId", "1", "bpmnErrorCodes", code))
                    .hasMessageContaining("must not list " + code);
        }
        assertThatThrownBy(() -> run(
                        "operation", "get", "objectType", "contacts", "recordId", "1", "bpmnErrorCodes", "conflict"))
                .hasMessageContaining("must list HubSpot error categories");
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    // --- parameters -------------------------------------------------------------------------

    @Test
    void invalidParametersFailBeforeAnyRequest() {
        Map<String, Map<String, Object>> cases = new java.util.LinkedHashMap<>();
        cases.put("hubspot: parameter 'operation' is required", params());
        cases.put(
                "Unknown HubSpot operation; valid operations: [associate, create, get, search, update, upsert]",
                params("operation", "delete"));
        cases.put(
                "hubspot create: unknown parameter 'recordId'; known parameters: [account, bpmnErrorCodes, objectType, operation, properties]",
                params(
                        "operation",
                        "create",
                        "objectType",
                        "contacts",
                        "properties",
                        Map.of("a", "b"),
                        "recordId",
                        "1"));
        cases.put(
                "hubspot create: parameter 'accessToken' is not accepted: credentials and endpoints are configuration"
                        + " (operaton.extensions.connector.hubspot.accounts.<name>.*), never call input; select the"
                        + " configuration with 'account'",
                params(
                        "operation",
                        "create",
                        "objectType",
                        "contacts",
                        "properties",
                        Map.of("a", "b"),
                        "accessToken",
                        "x"));
        cases.put(
                "hubspot create: 'objectType' must be an object type name (contacts, companies, deals, tickets,"
                        + " p_<custom>) or an object type id such as 0-1",
                params("operation", "create", "objectType", "contacts/../deals", "properties", Map.of("a", "b")));
        cases.put(
                "hubspot create: parameter 'properties' is required: a map or JSON object of property internal names"
                        + " to values",
                params("operation", "create", "objectType", "contacts"));
        cases.put(
                "hubspot create: 'properties' must hold property internal names (letters, digits and '_', starting"
                        + " with a letter)",
                params("operation", "create", "objectType", "contacts", "properties", Map.of("first name", "x")));
        cases.put(
                "hubspot update: 'recordId' is not a HubSpot record id (digits); to address a record by a unique"
                        + " property such as the email, give 'idProperty'",
                params(
                        "operation",
                        "update",
                        "objectType",
                        "contacts",
                        "recordId",
                        "ada@example.com",
                        "properties",
                        Map.of("a", "b")));
        cases.put(
                "hubspot upsert: parameter 'idValue' is required",
                params(
                        "operation",
                        "upsert",
                        "objectType",
                        "contacts",
                        "idProperty",
                        "email",
                        "properties",
                        Map.of("a", "b")));
        cases.put(
                "hubspot search: every filter needs an 'operator' of [BETWEEN, CONTAINS_TOKEN, EQ, GT, GTE,"
                        + " HAS_PROPERTY, IN, LT, LTE, NEQ, NOT_CONTAINS_TOKEN, NOT_HAS_PROPERTY, NOT_IN]",
                params(
                        "operation",
                        "search",
                        "objectType",
                        "contacts",
                        "filters",
                        List.of(Map.of("property", "email", "operator", "LIKE", "value", "x"))));
        cases.put(
                "hubspot search: operator EQ needs a 'value'",
                params(
                        "operation",
                        "search",
                        "objectType",
                        "contacts",
                        "filters",
                        List.of(Map.of("property", "email", "operator", "EQ"))));
        cases.put(
                "hubspot search: 'sortDirection' needs 'sortProperty'",
                params("operation", "search", "objectType", "contacts", "sortDirection", "ASCENDING"));
        cases.put(
                "hubspot associate: 'associationTypeId' must be a number",
                params(
                        "operation",
                        "associate",
                        "fromObjectType",
                        "deals",
                        "fromObjectId",
                        "1",
                        "toObjectType",
                        "contacts",
                        "toObjectId",
                        "2",
                        "associationTypeId",
                        "x"));
        cases.put(
                "hubspot associate: 'associationCategory' needs 'associationTypeId'",
                params(
                        "operation",
                        "associate",
                        "fromObjectType",
                        "deals",
                        "fromObjectId",
                        "1",
                        "toObjectType",
                        "contacts",
                        "toObjectId",
                        "2",
                        "associationCategory",
                        "USER_DEFINED"));
        cases.forEach((message, parameters) -> assertThatThrownBy(() -> client.execute(parameters, true))
                .as(message)
                .hasMessage(message));
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    @Test
    void theDelegateStyleCallIgnoresUnknownParameters() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1")).willReturn(json(200, contact("1", "a@b.io"))));

        Map<String, Object> result = client.execute(
                params("operation", "get", "objectType", "contacts", "recordId", "1", "someProcessVariable", "x"),
                false);

        assertThat(result).containsEntry("id", "1");
    }

    @Test
    void writeResultLengthTellsWhichOperationsChangeHubSpot() {
        assertThat(HubSpotClient.writeResultLength(params("operation", " create ")))
                .isEqualTo(20);
        assertThat(HubSpotClient.writeResultLength(params("operation", "associate")))
                .isEqualTo(20);
        assertThat(HubSpotClient.writeResultLength(params("operation", "get"))).isZero();
        assertThat(HubSpotClient.writeResultLength(params("operation", "search")))
                .isZero();
        assertThat(HubSpotClient.operationId(params("operation", " upsert "))).isEqualTo("upsert");
    }

    @Test
    void aCategorylessConflictListedAsHttpStatusBecomesABpmnErrorWhileTheListAlsoAcceptsHttp404() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(aResponse().withStatus(409)));

        assertThatThrownBy(() -> run(
                        "operation",
                        "get",
                        "objectType",
                        "contacts",
                        "recordId",
                        "1",
                        "bpmnErrorCodes",
                        "HTTP_404,HTTP_409"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("HTTP_409"));
        wiremock.verify(1, getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1")));
    }

    @Test
    void anUnlistedHttpStatusStaysAnException() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(aResponse().withStatus(404)));

        assertThatThrownBy(() -> run(
                        "operation", "get", "objectType", "contacts", "recordId", "1", "bpmnErrorCodes", "HTTP_409"))
                .isInstanceOfSatisfying(
                        HubSpotApiException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("HTTP_404"));
    }

    // --- credentials never come from the call -----------------------------------------------

    @Test
    void theRegistryKeepsASnapshotOfTheConfigurationSoALaterChangeOfTheBeanIsIgnored() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1")).willReturn(json(200, contact("1", "a@b.io"))));

        config.setBaseUrl("http://evil.example");
        config.setAccessToken("other");

        Map<String, Object> result = run("operation", "get", "objectType", "contacts", "recordId", "1");

        assertThat(result).containsEntry("id", "1");
        wiremock.verify(
                1,
                getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1"))
                        .withHeader("Authorization", equalTo("Bearer " + TOKEN)));
        assertThat(wiremock.getAllServeEvents()).hasSize(1);
    }

    @Test
    void theDelegateStyleCallRefusesCredentialAndEndpointNamesBeforeAnyRequest() {
        for (String name : List.of("token", "accessToken", "baseUrl", "url", "Authorization", "headers", "apiKey")) {
            assertThatThrownBy(() -> client.execute(
                            params("operation", "get", "objectType", "contacts", "recordId", "1", name, "x"), false))
                    .as(name)
                    .isInstanceOf(HubSpotException.class)
                    .hasMessage("hubspot get: parameter '" + name
                            + "' is not accepted: credentials and endpoints are configuration"
                            + " (operaton.extensions.connector.hubspot.accounts.<name>.*), never call input;"
                            + " select the configuration with 'account'");
        }
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    // --- search filter values ---------------------------------------------------------------

    private static Map<String, Object> filter(String property, String operator, Object value) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("property", property);
        filter.put("operator", operator);
        filter.put("value", value);
        return filter;
    }

    private void stubEmptySearch() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .willReturn(json(200, "{\"total\":0,\"results\":[]}")));
    }

    private static String wireFilter(String property, String operator, String value) {
        return "{\"propertyName\":\"" + property + "\",\"operator\":\"" + operator + "\",\"value\":\"" + value + "\"}";
    }

    @Test
    void searchFilterValuesAreSentAsTheTextHubSpotExpects() {
        stubEmptySearch();

        run(
                "operation",
                "search",
                "objectType",
                "contacts",
                "filters",
                List.of(
                        filter("a", "GT", new Date(1768435200123L)),
                        filter("b", "GT", Instant.ofEpochMilli(1768435200456L)),
                        filter("c", "GTE", LocalDate.of(2026, 1, 15)),
                        filter("d", "EQ", new BigDecimal("1E+3")),
                        filter("e", "EQ", 42L),
                        filter("f", "EQ", true)));

        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                        .withRequestBody(equalToJson(
                                "{\"filterGroups\":[{\"filters\":[" + wireFilter("a", "GT", "1768435200123") + ","
                                        + wireFilter("b", "GT", "1768435200456") + ","
                                        + wireFilter("c", "GTE", "1768435200000") + ","
                                        + wireFilter("d", "EQ", "1000") + ","
                                        + wireFilter("e", "EQ", "42") + ","
                                        + wireFilter("f", "EQ", "true") + "]}],\"limit\":100}",
                                false,
                                false)));
    }

    @Test
    void offsetAndZonedDateTimesAndBetweenBoundsBecomeEpochMillis() {
        stubEmptySearch();
        Map<String, Object> between =
                filter("g", "BETWEEN", OffsetDateTime.of(2026, 1, 15, 1, 0, 0, 0, ZoneOffset.ofHours(1)));
        between.put("highValue", ZonedDateTime.of(2026, 1, 16, 0, 0, 0, 0, ZoneOffset.UTC));

        run("operation", "search", "objectType", "contacts", "filters", List.of(between));

        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                        .withRequestBody(equalToJson(
                                "{\"filterGroups\":[{\"filters\":[{\"propertyName\":\"g\",\"operator\":\"BETWEEN\","
                                        + "\"value\":\"1768435200000\",\"highValue\":\"1768521600000\"}]}],"
                                        + "\"limit\":100}",
                                false,
                                false)));
    }

    @Test
    void anInFilterMixingDatesAndTextsSendsEveryValueAsText() {
        stubEmptySearch();
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("property", "closedate");
        in.put("operator", "IN");
        in.put("values", List.of(new Date(1768435200000L), "text", LocalDate.of(2026, 1, 15), 7));

        run("operation", "search", "objectType", "contacts", "filters", List.of(in));

        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                        .withRequestBody(equalToJson(
                                "{\"filterGroups\":[{\"filters\":[{\"propertyName\":\"closedate\",\"operator\":\"IN\","
                                        + "\"values\":[\"1768435200000\",\"text\",\"1768435200000\",\"7\"]}]}],"
                                        + "\"limit\":100}",
                                false,
                                false)));
    }

    @Test
    void aFilterValueThatIsNotATextNumberBooleanOrDateFailsBeforeAnyRequest() {
        Map<String, Object> inWithMap = new LinkedHashMap<>();
        inWithMap.put("property", "a");
        inWithMap.put("operator", "IN");
        inWithMap.put("values", List.of("x", new LinkedHashMap<>(Map.of("k", "v"))));
        Map<String, Object> between = filter("a", "BETWEEN", 1);
        between.put("highValue", List.of(1));
        Map<String, Map<String, Object>> cases = new LinkedHashMap<>();
        cases.put(
                "hubspot search: a filter 'value' must be a text, number, boolean or date, was LinkedHashMap",
                filter("a", "EQ", new LinkedHashMap<>(Map.of("k", "v"))));
        cases.put(
                "hubspot search: a filter 'value' must be a text, number, boolean or date, was ArrayList",
                filter("a", "EQ", new java.util.ArrayList<>(List.of(1))));
        cases.put("hubspot search: a filter 'value' is not a finite number", filter("a", "EQ", Double.NaN));
        cases.put(
                "hubspot search: a filter 'values' must be a text, number, boolean or date, was LinkedHashMap",
                inWithMap);
        cases.put("hubspot search: a filter 'highValue' must be a text, number, boolean or date, was List12", between);
        cases.forEach((message, filter) -> assertThatThrownBy(
                        () -> run("operation", "search", "objectType", "contacts", "filters", List.of(filter)))
                .as(message)
                .isInstanceOf(HubSpotException.class)
                .hasMessage(message));
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    @Test
    void aFilterNumberThatWouldExpandPastTheLimitIsRefusedWithoutExpandingIt() {
        for (String text : List.of("1e500000000", "-1e500000000")) {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    java.time.Duration.ofSeconds(1),
                    () -> assertThatThrownBy(() -> run(
                                    "operation",
                                    "search",
                                    "objectType",
                                    "contacts",
                                    "filters",
                                    List.of(filter("a", "EQ", new BigDecimal(text)))))
                            .as(text)
                            .isInstanceOf(HubSpotException.class)
                            .hasMessage("hubspot search: a filter 'value' is a number whose exponent expands to more"
                                    + " than 1000 digits, the limit"));
        }
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    @Test
    void aFilterNumberOfExactlyTheLimitIsSentExactly() {
        stubEmptySearch();

        run(
                "operation",
                "search",
                "objectType",
                "contacts",
                "filters",
                List.of(filter("a", "EQ", new BigDecimal("1E+999"))));

        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search"))
                        .withRequestBody(equalToJson(
                                "{\"filterGroups\":[{\"filters\":[" + wireFilter("a", "EQ", "1" + "0".repeat(999))
                                        + "]}],\"limit\":100}",
                                false,
                                false)));
    }

    // --- search answers ---------------------------------------------------------------------

    @Test
    void aSearchAnswerWithoutANumericTotalFailsLoudly() {
        for (String answer : List.of("{\"results\":[]}", "{\"total\":\"3\",\"results\":[]}")) {
            wiremock.resetAll();
            wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search")).willReturn(json(200, answer)));

            assertThatThrownBy(() -> run("operation", "search", "objectType", "contacts"))
                    .as(answer)
                    .isInstanceOf(HubSpotException.class)
                    .hasMessage("hubspot search: the search answer has no numeric 'total'");
            wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search")));
        }
    }

    @Test
    void anEmptySearchPageThatCarriesAPagingCursorFailsAfterOneRequest() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .willReturn(json(200, "{\"total\":5,\"results\":[],\"paging\":{\"next\":{\"after\":\"7\"}}}")));

        assertThatThrownBy(() -> run("operation", "search", "objectType", "contacts"))
                .isInstanceOf(HubSpotException.class)
                .hasMessage("hubspot search: the search answer has an empty page with a paging cursor (page 1)");
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search")));
    }

    @Test
    void aSearchWithExactlyMaxRecordsResultsAndNoCursorIsNotTruncated() {
        wiremock.stubFor(
                post(urlEqualTo("/crm/v3/objects/contacts/search")).willReturn(json(200, page(0, 5, 5, null))));

        Map<String, Object> result = run("operation", "search", "objectType", "contacts", "maxRecords", 5);

        assertThat(result)
                .containsEntry("recordCount", 5)
                .containsEntry("total", 5L)
                .containsEntry("truncated", false);
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search")));
    }

    @Test
    void anEmptySearchReturnsNoRecordsAndIsNotTruncated() {
        stubEmptySearch();

        Map<String, Object> result = run("operation", "search", "objectType", "contacts");

        assertThat(result)
                .containsEntry("status", 200)
                .containsEntry("recordCount", 0)
                .containsEntry("total", 0L)
                .containsEntry("truncated", false)
                .containsEntry("recordsJson", "[]");
        assertThat((List<?>) result.get("records")).isEmpty();
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search")));
    }

    // --- property values in create ----------------------------------------------------------

    @Test
    void createWritesTheVariableTypesAsJsonValues() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts")).willReturn(json(201, contact("1", "a@b.io"))));
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("n", 5L);
        properties.put("b", true);
        properties.put("d", Date.from(Instant.parse("2026-01-15T10:00:00Z")));
        properties.put("ld", LocalDate.of(2026, 1, 15));
        properties.put("nul", null);

        run("operation", "create", "objectType", "contacts", "properties", properties);

        assertThat(wiremock.getAllServeEvents()).hasSize(1);
        assertThat(wiremock.getAllServeEvents().get(0).getRequest().getBodyAsString())
                .isEqualTo(Json.write(Map.of("properties", properties)))
                .isEqualTo("{\"properties\":{\"n\":5,\"b\":true,\"d\":\"2026-01-15T10:00:00Z\","
                        + "\"ld\":\"2026-01-15\",\"nul\":null}}");
    }

    // --- transport failures -----------------------------------------------------------------

    private static final String CREATE_CALL_PREFIX = "Cannot call HubSpot create contacts (account 'crm'): ";
    private static final String TRANSPORT_HINT = " (check the network, base-url and the timeouts)";

    @Test
    void aConnectionResetOnCreateFailsWithTheTransportMessageAndIsNotRepeated() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .isInstanceOfSatisfying(HubSpotException.class, e -> {
                    assertThat(e.getMessage()).startsWith(CREATE_CALL_PREFIX).endsWith(TRANSPORT_HINT);
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                    assertThat(e.getMessage()).doesNotContain(TOKEN);
                });
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aConnectionResetOnUpdateFailsWithTheTransportMessageAndIsNotRetriedEither() {
        // the retry policy covers 429 and 502/503/504 answers only; a transport failure is never repeated
        wiremock.stubFor(patch(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "objectType",
                        "contacts",
                        "recordId",
                        "1",
                        "properties",
                        Map.of("a", "b")))
                .isInstanceOfSatisfying(HubSpotException.class, e -> {
                    assertThat(e.getMessage())
                            .startsWith("Cannot call HubSpot update contacts (account 'crm'): ")
                            .endsWith(TRANSPORT_HINT);
                    assertThat(e.getCause()).isInstanceOf(IOException.class);
                });
        wiremock.verify(1, patchRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1")));
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void anAnswerSlowerThanTheRequestTimeoutFailsWithATimeoutMessage() {
        config.setRequestTimeout(Duration.ofMillis(300));
        client = Fixture.client(config, sleeper, Clock.systemUTC());
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(201, contact("1", "a@b.io")).withFixedDelay(3000)));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .isInstanceOfSatisfying(HubSpotException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo(CREATE_CALL_PREFIX + "HttpTimeoutException" + TRANSPORT_HINT);
                    assertThat(e.getCause()).isInstanceOf(java.net.http.HttpTimeoutException.class);
                });
        wiremock.verify(1, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    @Test
    void anInterruptDuringTheRetryWaitFailsTheCallAndKeepsTheInterruptFlag() {
        Sleeper interrupted = duration -> {
            throw new InterruptedException("stop");
        };
        client = new HubSpotRegistry(Map.of("crm", config), null, interrupted, Clock.systemUTC()).account("crm");
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(json(503, error("INTERNAL_ERROR", "unavailable", null))));

        try {
            assertThatThrownBy(() -> run("operation", "get", "objectType", "contacts", "recordId", "1"))
                    .isInstanceOfSatisfying(HubSpotException.class, e -> {
                        assertThat(e.getMessage())
                                .isEqualTo("Interrupted while waiting to retry HubSpot get contacts (account 'crm')");
                        assertThat(e.getCause()).isInstanceOf(InterruptedException.class);
                    });
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted(); // clear the flag for the following tests
        }
        wiremock.verify(1, getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1")));
    }

    // --- server errors of the reading and associating operations -----------------------------

    @Test
    void aPersistent503OnGetSearchAndAssociateIsRetriedMaxRetriesTimesThenFailsWithTheStatus() {
        wiremock.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/1"))
                .willReturn(json(503, error("INTERNAL_ERROR", "unavailable", null))));
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search"))
                .willReturn(json(503, error("INTERNAL_ERROR", "unavailable", null))));
        wiremock.stubFor(put(urlEqualTo("/crm/v4/objects/contacts/1/associations/default/companies/2"))
                .willReturn(json(503, error("INTERNAL_ERROR", "unavailable", null))));

        Map<String, Map<String, Object>> calls = new LinkedHashMap<>();
        calls.put("get", params("operation", "get", "objectType", "contacts", "recordId", "1"));
        calls.put("search", params("operation", "search", "objectType", "contacts"));
        calls.put(
                "associate",
                params(
                        "operation",
                        "associate",
                        "fromObjectType",
                        "contacts",
                        "fromObjectId",
                        "1",
                        "toObjectType",
                        "companies",
                        "toObjectId",
                        "2"));
        calls.forEach((name, call) -> assertThatThrownBy(() -> client.execute(call, true))
                .as(name)
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.isTechnical()).isTrue();
                    assertThat(e.getMessage())
                            .contains("failed with HTTP 503")
                            .endsWith("still failing after 3 retries)");
                }));

        wiremock.verify(4, getRequestedFor(urlEqualTo("/crm/v3/objects/contacts/1")));
        wiremock.verify(4, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts/search")));
        wiremock.verify(4, putRequestedFor(urlEqualTo("/crm/v4/objects/contacts/1/associations/default/companies/2")));
        assertThat(sleeper.waits()).hasSize(9);
    }

    @Test
    void aRateLimitOnCreateIsRetriedEvenThoughCreateIsNotRepeatedAfterAServerError() {
        wiremock.stubFor(post(urlEqualTo("/crm/v3/objects/contacts"))
                .willReturn(json(429, error("RATE_LIMITS", "too many", null))));

        assertThatThrownBy(() -> run("operation", "create", "objectType", "contacts", "properties", Map.of("a", "b")))
                .isInstanceOfSatisfying(HubSpotApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.getMessage()).endsWith("still failing after 3 retries)");
                });
        wiremock.verify(4, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
        assertThat(sleeper.waits()).hasSize(3);
    }
}
