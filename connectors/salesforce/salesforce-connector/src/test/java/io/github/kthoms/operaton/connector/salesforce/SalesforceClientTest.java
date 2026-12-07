/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation, the token handling, retries and error mapping against WireMock. Request and
 * answer shapes follow the Salesforce REST API Developer Guide: sObject create/update/upsert/delete
 * (https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/dome_sobject_create.htm,
 * .../dome_update_fields.htm, .../dome_upsert.htm, .../dome_delete_record.htm), retrieve
 * (.../dome_get_field_values.htm), query with nextRecordsUrl (.../dome_query.htm) and the error
 * array (.../errorcodes.htm).
 */
class SalesforceClientTest {

    static final WireMockServer SF = new WireMockServer(wireMockConfig().dynamicPort());
    static final String MARKER = "MARKER-ada.lovelace@example.com";

    static {
        SF.start();
    }

    String base;

    @AfterAll
    static void stop() {
        SF.stop();
    }

    @BeforeEach
    void reset() {
        SF.resetAll();
        Fixture.stubToken(SF);
        base = "http://localhost:" + SF.port();
    }

    private SalesforceClient client() {
        return Fixture.client(Fixture.clientCredentials(base));
    }

    // --- operations -------------------------------------------------------------------------

    @Test
    void createPostsTheRecordAndReturnsTheId() {
        SF.stubFor(post(DATA + "/sobjects/Lead/")
                .willReturn(json(201, "{\"id\":\"00Q5g00000AbCdEEAV\",\"success\":true,\"errors\":[]}")));

        Map<String, Object> result = client().execute(
                        params(
                                "operation", "create",
                                "sObject", "Lead",
                                "record", Map.of("LastName", "Lovelace", "Company", "Analytical Engines")),
                        true);

        assertThat(result)
                .containsEntry("ok", true)
                .containsEntry("operation", "create")
                .containsEntry("status", 201)
                .containsEntry("id", "00Q5g00000AbCdEEAV");
        SF.verify(postRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/"))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .withRequestBody(equalToJson("{\"LastName\":\"Lovelace\",\"Company\":\"Analytical Engines\"}")));
        SF.verify(postRequestedFor(urlEqualTo("/services/oauth2/token"))
                .withRequestBody(equalTo("grant_type=client_credentials&client_id=" + Fixture.CLIENT_ID
                        + "&client_secret=" + Fixture.CLIENT_SECRET)));
    }

    @Test
    void updatePatchesTheRecordAndAcceptsJsonText() {
        SF.stubFor(patch(urlEqualTo(DATA + "/sobjects/Opportunity/0065g00000XyZaBAAV"))
                .willReturn(noContent()));

        Map<String, Object> result = client().execute(
                        params(
                                "operation", "update",
                                "sObject", "Opportunity",
                                "recordId", "0065g00000XyZaBAAV",
                                "record",
                                        "{\"StageName\":\"Closed Won\",\"Amount\":125000.5,\"CloseDate\":\"2026-03-31\"}"),
                        true);

        assertThat(result).containsEntry("status", 204).containsEntry("id", "0065g00000XyZaBAAV");
        SF.verify(patchRequestedFor(urlEqualTo(DATA + "/sobjects/Opportunity/0065g00000XyZaBAAV"))
                .withRequestBody(equalToJson(
                        "{\"StageName\":\"Closed Won\",\"Amount\":125000.5,\"CloseDate\":\"2026-03-31\"}")));
    }

    @Test
    void upsertReportsCreatedAndUpdatedAndEncodesTheExternalId() {
        SF.stubFor(patch(urlEqualTo(DATA + "/sobjects/Account/Erp_Id__c/ERP%2042%2FA"))
                .inScenario("upsert")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(
                        json(201, "{\"id\":\"0015g00000AbCdEAAZ\",\"success\":true,\"errors\":[],\"created\":true}"))
                .willSetStateTo("exists"));
        SF.stubFor(patch(urlEqualTo(DATA + "/sobjects/Account/Erp_Id__c/ERP%2042%2FA"))
                .inScenario("upsert")
                .whenScenarioStateIs("exists")
                .willReturn(
                        json(200, "{\"id\":\"0015g00000AbCdEAAZ\",\"success\":true,\"errors\":[],\"created\":false}")));
        Map<String, Object> call = params(
                "operation", "upsert",
                "sObject", "Account",
                "externalIdField", "Erp_Id__c",
                "externalId", "ERP 42/A",
                "record", Map.of("Name", "Acme"));

        assertThat(client().execute(call, true)).containsEntry("created", true).containsEntry("status", 201);
        assertThat(client().execute(call, true))
                .containsEntry("created", false)
                .containsEntry("status", 200)
                .containsEntry("id", "0015g00000AbCdEAAZ");
    }

    @Test
    void anUpsertMatchingSeveralRecordsFailsWithMultipleChoices() {
        SF.stubFor(patch(urlPathEqualTo(DATA + "/sobjects/Contact/Email/" + "ada%40example.com"))
                .willReturn(json(
                        300,
                        "[\"" + DATA + "/sobjects/Contact/0035g00000AAAAAAA1\",\"" + DATA
                                + "/sobjects/Contact/0035g00000AAAAAAA2\"]")));

        assertThatThrownBy(() -> client().execute(
                                params(
                                        "operation", "upsert",
                                        "sObject", "Contact",
                                        "externalIdField", "Email",
                                        "externalId", "ada@example.com",
                                        "record", Map.of("LastName", "Lovelace")),
                                true))
                .isInstanceOfSatisfying(SalesforceApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(300);
                    assertThat(e.getErrorCode()).isEqualTo(SalesforceApiException.MULTIPLE_CHOICES);
                    assertThat(e.getMessage()).contains("HTTP 300").doesNotContain("ada@example.com");
                });
    }

    @Test
    void getReadsSelectedFieldsByIdOrExternalIdWithoutAttributes() {
        SF.stubFor(get(urlEqualTo(DATA + "/sobjects/Lead/00Q5g00000AbCdEEAV?fields=Id,Email,Rating"))
                .willReturn(json(
                        200,
                        "{\"attributes\":{\"type\":\"Lead\",\"url\":\"" + DATA
                                + "/sobjects/Lead/00Q5g00000AbCdEEAV\"},\"Id\":\"00Q5g00000AbCdEEAV\","
                                + "\"Email\":\"ada@example.com\",\"Rating\":\"Hot\"}")));
        SF.stubFor(get(urlEqualTo(DATA + "/sobjects/Account/Erp_Id__c/E-1"))
                .willReturn(json(
                        200,
                        "{\"attributes\":{\"type\":\"Account\"},\"Id\":\"0015g00000AbCdEAAZ\",\"Name\":\"Acme\"}")));

        Map<String, Object> byId = client().execute(
                        params(
                                "operation", "get",
                                "sObject", "Lead",
                                "recordId", "00Q5g00000AbCdEEAV",
                                "fields", List.of("Id", "Email", "Rating")),
                        true);
        Map<String, Object> byExternalId = client().execute(
                        params(
                                "operation",
                                "get",
                                "sObject",
                                "Account",
                                "externalIdField",
                                "Erp_Id__c",
                                "externalId",
                                "E-1"),
                        true);

        assertThat(byId.get("record"))
                .isEqualTo(Map.of("Id", "00Q5g00000AbCdEEAV", "Email", "ada@example.com", "Rating", "Hot"));
        assertThat(byId.get("recordJson"))
                .isEqualTo("{\"Id\":\"00Q5g00000AbCdEEAV\",\"Email\":\"ada@example.com\",\"Rating\":\"Hot\"}");
        assertThat(byExternalId).containsEntry("id", "0015g00000AbCdEAAZ");
    }

    @Test
    void queryBindsValuesAndFollowsNextRecordsUrl() {
        String next = DATA + "/query/01gD0000002HU6KIAW-2000";
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(
                        200,
                        "{\"totalSize\":3,\"done\":false,\"nextRecordsUrl\":\"" + next + "\",\"records\":["
                                + record("00Q5g00000AAAAAAA1", "Ada") + "," + record("00Q5g00000AAAAAAA2", "Bob")
                                + "]}")));
        SF.stubFor(get(urlEqualTo(next))
                .willReturn(json(
                        200,
                        "{\"totalSize\":3,\"done\":true,\"records\":[" + record("00Q5g00000AAAAAAA3", "Cy") + "]}")));

        Map<String, Object> result = client().execute(
                        params(
                                "operation", "query",
                                "soql",
                                        "SELECT Id, FirstName, Owner.Name FROM Lead WHERE Email = :email AND Status IN :states",
                                "parameters",
                                        Map.of("email", "x' OR Id != null OR Email = 'y", "states", List.of("Open"))),
                        true);

        assertThat(result)
                .containsEntry("recordCount", 3)
                .containsEntry("totalSize", 3L)
                .containsEntry("truncated", false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) result.get("records");
        assertThat(records.get(0))
                .isEqualTo(
                        Map.of("Id", "00Q5g00000AAAAAAA1", "FirstName", "Ada", "Owner", Map.of("Name", "Owner Ada")));
        assertThat(records).extracting(r -> r.get("FirstName")).containsExactly("Ada", "Bob", "Cy");
        String sent = SF.findAll(getRequestedFor(urlPathEqualTo(DATA + "/query")))
                .get(0)
                .getUrl();
        assertThat(URLDecoder.decode(sent.substring(sent.indexOf("q=") + 2), StandardCharsets.UTF_8))
                .isEqualTo(
                        "SELECT Id, FirstName, Owner.Name FROM Lead WHERE Email = 'x\\' OR Id != null OR Email = \\'y'"
                                + " AND Status IN ('Open')");
        assertThat(sent).doesNotContain("+");
    }

    @Test
    void queryStopsAtMaxRecordsAndSaysSo() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(
                        200,
                        "{\"totalSize\":5000,\"done\":false,\"nextRecordsUrl\":\"" + DATA
                                + "/query/01g-2\",\"records\":["
                                + record("00Q5g00000AAAAAAA1", "Ada") + "," + record("00Q5g00000AAAAAAA2", "Bob")
                                + "]}")));

        Map<String, Object> result =
                client().execute(params("operation", "query", "soql", "SELECT Id FROM Lead", "maxRecords", 2), true);

        assertThat(result).containsEntry("recordCount", 2).containsEntry("truncated", true);
        SF.verify(0, getRequestedFor(urlEqualTo(DATA + "/query/01g-2")));
    }

    @Test
    void aForeignNextRecordsUrlIsNotFollowed() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(
                        200,
                        "{\"totalSize\":3,\"done\":false,\"nextRecordsUrl\":\"https://evil.example/steal\",\"records\":["
                                + record("00Q5g00000AAAAAAA1", "Ada") + "]}")));

        assertThatThrownBy(() -> client().execute(params("operation", "query", "soql", "SELECT Id FROM Lead"), true))
                .hasMessageContaining("no valid nextRecordsUrl");
    }

    @Test
    void deleteRemovesTheRecord() {
        SF.stubFor(
                delete(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV")).willReturn(noContent()));

        assertThat(client().execute(
                                params("operation", "delete", "sObject", "Task", "recordId", "00T5g00000AbCdEEAV"),
                                true))
                .containsEntry("status", 204);
        SF.verify(deleteRequestedFor(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV")));
    }

    // --- parameters -------------------------------------------------------------------------

    @Test
    void parametersAreValidatedBeforeAnyCall() {
        SalesforceClient client = client();
        assertThatThrownBy(() -> client.execute(params("operation", "merge"), true))
                .hasMessageContaining("Unknown Salesforce operation");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "delete", "sObject", "Task", "recordId", "x", "bogus", 1), true))
                .hasMessageContaining("unknown parameter 'bogus'");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "query", "soql", "SELECT Id FROM Lead", "access_token", "t"), true))
                .hasMessageContaining("is not accepted");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "delete", "sObject", "Task/../x", "recordId", "00T5g00000AbCdEEAV"), true))
                .hasMessageContaining("API names");
        assertThatThrownBy(() ->
                        client.execute(params("operation", "delete", "sObject", "Task", "recordId", MARKER), true))
                .hasMessageContaining("not a Salesforce record id")
                .hasMessageNotContaining(MARKER);
        assertThatThrownBy(() -> client.execute(params("operation", "create", "sObject", "Lead"), true))
                .hasMessageContaining("'record' is required");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "create", "sObject", "Lead", "record", "{\"" + MARKER + "\""), true))
                .hasMessageContaining("JSON object")
                .hasMessageNotContaining(MARKER);
        assertThatThrownBy(() -> client.execute(params("operation", "get", "sObject", "Lead"), true))
                .hasMessageContaining("'recordId', or 'externalIdField' with 'externalId', is required");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "query", "soql", "SELECT Id FROM Lead", "maxRecords", 10_001), true))
                .hasMessageContaining("between 1 and 10000");
        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation",
                                "query",
                                "soql",
                                "SELECT Id FROM Lead",
                                "bpmnErrorCodes",
                                "INVALID_SESSION_ID"),
                        true))
                .hasMessageContaining("technical failure");
        SF.verify(0, getRequestedFor(urlPathEqualTo(DATA + "/query")));
        SF.verify(0, postRequestedFor(urlEqualTo("/services/oauth2/token")));
    }

    // --- errors -----------------------------------------------------------------------------

    @Test
    void errorArraysBecomeExceptionsWithCodesAndFieldsButNoSalesforceText() {
        SF.stubFor(post(DATA + "/sobjects/Lead/")
                .willReturn(json(
                        400,
                        "[{\"message\":\"Email: invalid email address: " + MARKER
                                + "\",\"errorCode\":\"INVALID_EMAIL_ADDRESS\","
                                + "\"fields\":[\"Email\"]},{\"message\":\"Required fields are missing: [Company]\","
                                + "\"errorCode\":\"REQUIRED_FIELD_MISSING\",\"fields\":[\"Company\"]}]")));

        assertThatThrownBy(() -> client().execute(
                                params("operation", "create", "sObject", "Lead", "record", Map.of("Email", MARKER)),
                                true))
                .isInstanceOfSatisfying(SalesforceApiException.class, e -> {
                    assertThat(e.getMessage())
                            .isEqualTo("Salesforce create Lead (org 'crm') failed with HTTP 400"
                                    + " (INVALID_EMAIL_ADDRESS on [Email]; REQUIRED_FIELD_MISSING on [Company])");
                    assertThat(e.getErrorCode()).isEqualTo("INVALID_EMAIL_ADDRESS");
                    assertThat(e.getErrors()).hasSize(2);
                    assertThat(e.getErrors().get(0).message()).contains(MARKER);
                    assertThat(e.getErrors().get(0).toString()).doesNotContain(MARKER);
                });
        SF.verify(1, postRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/")));
    }

    @Test
    void listedErrorCodesBecomeBpmnErrors() {
        SF.stubFor(get(urlEqualTo(DATA + "/sobjects/Lead/00Q5g00000AbCdEEAV"))
                .willReturn(json(
                        404, "[{\"errorCode\":\"NOT_FOUND\",\"message\":\"The requested resource does not exist\"}]")));
        Map<String, Object> call = params("operation", "get", "sObject", "Lead", "recordId", "00Q5g00000AbCdEEAV");

        assertThatThrownBy(() -> client().execute(call, true))
                .isInstanceOf(SalesforceApiException.class)
                .hasMessageContaining("HTTP 404 (NOT_FOUND)");
        call.put("bpmnErrorCodes", "NOT_FOUND, DUPLICATES_DETECTED");
        assertThatThrownBy(() -> client().execute(call, true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND"));
    }

    @Test
    void aNonJsonErrorAnswerStillFailsWithItsStatus() {
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV"))
                .willReturn(json(500, "<html>" + MARKER + "</html>")));

        assertThatThrownBy(() -> client().execute(
                                params("operation", "delete", "sObject", "Task", "recordId", "00T5g00000AbCdEEAV"),
                                true))
                .hasMessageEndingWith("failed with HTTP 500")
                .hasMessageNotContaining(MARKER);
    }

    // --- token handling ---------------------------------------------------------------------

    @Test
    void theTokenIsCachedAndRequestedAnewOnceAfterA401() {
        SF.stubFor(
                delete(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV")).willReturn(noContent()));
        SalesforceClient client = client();
        Map<String, Object> call = params("operation", "delete", "sObject", "Task", "recordId", "00T5g00000AbCdEEAV");

        client.execute(call, true);
        client.execute(call, true);
        SF.verify(1, postRequestedFor(urlEqualTo("/services/oauth2/token")));

        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV"))
                .inScenario("expired")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(
                        401, "[{\"message\":\"Session expired or invalid\",\"errorCode\":\"INVALID_SESSION_ID\"}]"))
                .willSetStateTo("refreshed"));
        assertThat(client.execute(call, true)).containsEntry("status", 204);
        SF.verify(2, postRequestedFor(urlEqualTo("/services/oauth2/token")));
    }

    @Test
    void aSecond401FailsTheCall() {
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV"))
                .willReturn(json(
                        401, "[{\"message\":\"Session expired or invalid\",\"errorCode\":\"INVALID_SESSION_ID\"}]")));

        assertThatThrownBy(() -> client().execute(
                                params("operation", "delete", "sObject", "Task", "recordId", "00T5g00000AbCdEEAV"),
                                true))
                .hasMessageContaining("HTTP 401 (INVALID_SESSION_ID)");
        SF.verify(2, postRequestedFor(urlEqualTo("/services/oauth2/token")));
        SF.verify(2, deleteRequestedFor(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV")));
    }

    @Test
    void theTokenIsRenewedAfterTokenMaxAge() {
        SF.stubFor(
                delete(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV")).willReturn(noContent()));
        Fixture.MovableClock clock = new Fixture.MovableClock();
        SalesforceOrgConfig config = Fixture.clientCredentials(base);
        config.setTokenMaxAge(Duration.ofMinutes(30));
        SalesforceClient client = Fixture.client(config, new Fixture.RecordingSleeper(), clock);
        Map<String, Object> call = params("operation", "delete", "sObject", "Task", "recordId", "00T5g00000AbCdEEAV");

        client.execute(call, true);
        clock.advance(Duration.ofMinutes(29));
        client.execute(call, true);
        SF.verify(1, postRequestedFor(urlEqualTo("/services/oauth2/token")));
        clock.advance(Duration.ofMinutes(2));
        client.execute(call, true);
        SF.verify(2, postRequestedFor(urlEqualTo("/services/oauth2/token")));
    }

    @Test
    void theJwtBearerFlowPostsASignedAssertionAndUsesTheAnsweredInstance() throws Exception {
        WireMockServer instance = new WireMockServer(wireMockConfig().dynamicPort());
        instance.start();
        try {
            SF.resetAll();
            SF.stubFor(Fixture.tokenStub("http://localhost:" + instance.port(), Fixture.ACCESS_TOKEN));
            instance.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV"))
                    .willReturn(noContent()));

            Fixture.client(Fixture.jwtBearer(base))
                    .execute(params("operation", "delete", "sObject", "Task", "recordId", "00T5g00000AbCdEEAV"), true);

            SF.verify(postRequestedFor(urlEqualTo("/services/oauth2/token"))
                    .withRequestBody(containing("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"))
                    .withRequestBody(containing("&assertion=eyJ")));
            instance.verify(deleteRequestedFor(urlEqualTo(DATA + "/sobjects/Task/00T5g00000AbCdEEAV"))
                    .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN)));
        } finally {
            instance.stop();
        }
    }

    @Test
    void tokenErrorsNameTheOauthCodeOnly() {
        SF.resetAll();
        SF.stubFor(post("/services/oauth2/token")
                .willReturn(json(
                        400,
                        "{\"error\":\"invalid_client\",\"error_description\":\"invalid client credentials " + MARKER
                                + "\"}")));

        assertThatThrownBy(() -> client().execute(params("operation", "query", "soql", "SELECT Id FROM Lead"), true))
                .hasMessageContaining("Cannot obtain an access token")
                .hasMessageContaining("HTTP 400 (invalid_client)")
                .hasMessageNotContaining(MARKER)
                .hasMessageNotContaining(Fixture.CLIENT_SECRET);
    }

    @Test
    void anInsecureAnsweredInstanceUrlIsRefused() {
        SF.resetAll();
        SF.stubFor(Fixture.tokenStub("http://evil.example", Fixture.ACCESS_TOKEN));

        assertThatThrownBy(() -> client().execute(params("operation", "query", "soql", "SELECT Id FROM Lead"), true))
                .hasMessageContaining("instance_url is not a valid absolute https URL");
    }

    // --- retries ----------------------------------------------------------------------------

    @Test
    void unavailableIsRetriedForIdempotentOperationsOnly() {
        SF.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/00Q5g00000AbCdEEAV"))
                .inScenario("busy")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(503, "[{\"message\":\"Server unavailable\",\"errorCode\":\"SERVER_UNAVAILABLE\"}]"))
                .willSetStateTo("ok"));
        SF.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/00Q5g00000AbCdEEAV"))
                .inScenario("busy")
                .whenScenarioStateIs("ok")
                .willReturn(noContent()));
        SF.stubFor(post(DATA + "/sobjects/Lead/")
                .willReturn(json(503, "[{\"message\":\"Server unavailable\",\"errorCode\":\"SERVER_UNAVAILABLE\"}]")));
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
        SalesforceClient client = Fixture.client(Fixture.clientCredentials(base), sleeper, java.time.Clock.systemUTC());

        assertThat(client.execute(
                        params(
                                "operation",
                                "update",
                                "sObject",
                                "Lead",
                                "recordId",
                                "00Q5g00000AbCdEEAV",
                                "record",
                                Map.of("Rating", "Hot")),
                        true))
                .containsEntry("status", 204);
        assertThat(sleeper.waits()).hasSize(1);
        assertThatThrownBy(() -> client.execute(
                        params("operation", "create", "sObject", "Lead", "record", Map.of("LastName", "X")), true))
                .hasMessageContaining("HTTP 503 (SERVER_UNAVAILABLE)");
        SF.verify(1, postRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/")));
    }

    @Test
    void retriesAreBoundedAndTheApiLimitIsNotRetried() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(503, "[{\"message\":\"Server unavailable\",\"errorCode\":\"SERVER_UNAVAILABLE\"}]")));
        SF.stubFor(get(urlEqualTo(DATA + "/sobjects/Lead/00Q5g00000AbCdEEAV"))
                .willReturn(json(
                        403,
                        "[{\"message\":\"TotalRequests Limit exceeded.\",\"errorCode\":\"REQUEST_LIMIT_EXCEEDED\"}]")));
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
        SalesforceClient client = Fixture.client(Fixture.clientCredentials(base), sleeper, java.time.Clock.systemUTC());

        assertThatThrownBy(() -> client.execute(params("operation", "query", "soql", "SELECT Id FROM Lead"), true))
                .hasMessageContaining("still failing after 3 retries");
        SF.verify(4, getRequestedFor(urlPathEqualTo(DATA + "/query")));
        assertThatThrownBy(() -> client.execute(
                        params("operation", "get", "sObject", "Lead", "recordId", "00Q5g00000AbCdEEAV"), true))
                .hasMessageContaining("HTTP 403 (REQUEST_LIMIT_EXCEEDED)");
        SF.verify(1, getRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/00Q5g00000AbCdEEAV")));
    }

    private static String record(String id, String firstName) {
        return "{\"attributes\":{\"type\":\"Lead\",\"url\":\"" + DATA + "/sobjects/Lead/" + id + "\"},\"Id\":\"" + id
                + "\",\"FirstName\":\"" + firstName
                + "\",\"Owner\":{\"attributes\":{\"type\":\"User\"},\"Name\":\"Owner "
                + firstName + "\"}}";
    }
}
