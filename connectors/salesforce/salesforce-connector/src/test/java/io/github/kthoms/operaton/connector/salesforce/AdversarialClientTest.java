/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Hostile and broken answers of the token endpoint and the REST API, the {@code maxRecords}
 * boundary and concurrent use of one org, against WireMock.
 */
class AdversarialClientTest {

    static final WireMockServer SF = new WireMockServer(wireMockConfig().dynamicPort());
    static final String MARKER = "MARKER-secret-record-value";
    static final String ID = "00T5g00000AbCdEEAV";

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

    private static Map<String, Object> deleteCall() {
        return params("operation", "delete", "sObject", "Task", "recordId", ID);
    }

    private static Map<String, Object> queryCall(Object... more) {
        Map<String, Object> call = params("operation", "query", "soql", "SELECT Id FROM Lead");
        for (int i = 0; i < more.length; i += 2) {
            call.put((String) more[i], more[i + 1]);
        }
        return call;
    }

    private static String page(boolean done, String next, int from, int count) {
        StringBuilder records = new StringBuilder();
        for (int i = 0; i < count; i++) {
            records.append(i > 0 ? "," : "")
                    .append("{\"attributes\":{\"type\":\"Lead\"},\"Id\":\"00Q5g00000AAAA")
                    .append(String.format("%03d", from + i))
                    .append("\"}");
        }
        return "{\"totalSize\":100,\"done\":" + done + (next == null ? "" : ",\"nextRecordsUrl\":\"" + next + "\"")
                + ",\"records\":[" + records + "]}";
    }

    // --- token endpoint -----------------------------------------------------------------------

    @Test
    void aTokenAnswerThatIsNotJsonFailsWithoutEchoingIt() {
        SF.stubFor(post("/services/oauth2/token").willReturn(json(200, "<html>" + MARKER + "</html>")));

        assertThatThrownBy(() -> client().execute(deleteCall(), true))
                .isInstanceOf(SalesforceException.class)
                .hasMessageContaining("not a JSON object")
                .hasMessageNotContaining(MARKER);
        SF.verify(0, deleteRequestedFor(urlEqualTo(DATA + "/sobjects/Task/" + ID)));
    }

    @Test
    void aTokenAnswerWithoutAnAccessTokenFails() {
        SF.stubFor(post("/services/oauth2/token")
                .willReturn(json(200, "{\"instance_url\":\"" + base + "\",\"token_type\":\"Bearer\"}")));

        assertThatThrownBy(() -> client().execute(deleteCall(), true)).hasMessageContaining("without an access_token");
    }

    @Test
    void aBlankAccessTokenFails() {
        SF.stubFor(post("/services/oauth2/token")
                .willReturn(json(200, "{\"access_token\":\"  \",\"instance_url\":\"" + base + "\"}")));

        assertThatThrownBy(() -> client().execute(deleteCall(), true)).hasMessageContaining("without an access_token");
    }

    @Test
    void aNonStringAccessTokenFails() {
        SF.stubFor(post("/services/oauth2/token")
                .willReturn(json(200, "{\"access_token\":12345,\"instance_url\":\"" + base + "\"}")));

        assertThatThrownBy(() -> client().execute(deleteCall(), true)).hasMessageContaining("without an access_token");
    }

    @Test
    void aTokenAnswerWithoutInstanceUrlFailsUnlessTheOrgConfiguresOne() {
        SF.stubFor(post("/services/oauth2/token")
                .willReturn(
                        json(200, "{\"access_token\":\"" + Fixture.ACCESS_TOKEN + "\",\"token_type\":\"Bearer\"}")));
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID)).willReturn(noContent()));

        assertThatThrownBy(() -> client().execute(deleteCall(), true)).hasMessageContaining("without an instance_url");

        SalesforceOrgConfig configured = Fixture.clientCredentials(base);
        configured.setInstanceUrl(base);
        assertThat(Fixture.client(configured).execute(deleteCall(), true)).containsEntry("status", 204);
    }

    @Test
    void aTokenEndpointThatFailsTransientlyIsRetriedAndABlackoutIsBounded() {
        SF.resetAll();
        SF.stubFor(post("/services/oauth2/token")
                .inScenario("login")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503).withBody("<html>down</html>"))
                .willSetStateTo("up"));
        SF.stubFor(Fixture.tokenStub(base, Fixture.ACCESS_TOKEN)
                .inScenario("login")
                .whenScenarioStateIs("up"));
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID)).willReturn(noContent()));
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();

        SalesforceClient client = Fixture.client(Fixture.clientCredentials(base), sleeper, java.time.Clock.systemUTC());
        assertThat(client.execute(deleteCall(), true)).containsEntry("status", 204);
        assertThat(sleeper.waits()).hasSize(1);
        SF.verify(2, postRequestedFor(urlEqualTo("/services/oauth2/token")));

        SF.resetAll();
        SF.stubFor(post("/services/oauth2/token").willReturn(aResponse().withStatus(503)));
        Fixture.RecordingSleeper blackout = new Fixture.RecordingSleeper();
        assertThatThrownBy(() -> Fixture.client(Fixture.clientCredentials(base), blackout, java.time.Clock.systemUTC())
                        .execute(deleteCall(), true))
                .hasMessageContaining("Cannot obtain an access token")
                .hasMessageContaining("HTTP 503");
        SF.verify(4, postRequestedFor(urlEqualTo("/services/oauth2/token")));
    }

    @Test
    void aRetryAfterBeyondTheMaximumFailsAtOnceWithoutSleeping() {
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();

        assertThatThrownBy(() -> Fixture.client(Fixture.clientCredentials(base), sleeper, java.time.Clock.systemUTC())
                        .execute(deleteCall(), true))
                .isInstanceOf(SalesforceApiException.class)
                .hasMessageContaining("max-retry-wait");
        assertThat(sleeper.waits()).isEmpty();
    }

    // --- REST error answers -------------------------------------------------------------------

    @Test
    void a500WithAnHtmlBodyFailsOnceWithItsStatusAndNoBodyText() {
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withHeader("Content-Type", "text/html")
                        .withBody("<html><body>" + MARKER + "</body></html>")));

        assertThatThrownBy(() -> client().execute(deleteCall(), true))
                .isInstanceOfSatisfying(SalesforceApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(500);
                    assertThat(e.getErrors()).isEmpty();
                    assertThat(e.getErrorCode()).isNull();
                    assertThat(e.getMessage()).contains("HTTP 500").doesNotContain(MARKER);
                });
        SF.verify(1, deleteRequestedFor(urlEqualTo(DATA + "/sobjects/Task/" + ID)));
    }

    @Test
    void a502WithAnHtmlBodyIsRetriedWithinTheBoundAndThenFails() {
        SF.stubFor(get(urlEqualTo(DATA + "/sobjects/Lead/" + ID))
                .willReturn(aResponse().withStatus(502).withBody("<html>bad gateway " + MARKER + "</html>")));

        assertThatThrownBy(() -> client().execute(params("operation", "get", "sObject", "Lead", "recordId", ID), true))
                .hasMessageContaining("HTTP 502")
                .hasMessageContaining("still failing after 3 retries")
                .hasMessageNotContaining(MARKER);
        SF.verify(4, getRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/" + ID)));
    }

    @Test
    void anEmptyErrorArrayFailsWithoutACodeAndIsNeverAnBpmnError() {
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID)).willReturn(json(400, "[]")));
        Map<String, Object> call = deleteCall();
        call.put("bpmnErrorCodes", "NOT_FOUND");

        assertThatThrownBy(() -> client().execute(call, true))
                .isNotInstanceOf(BpmnError.class)
                .isInstanceOfSatisfying(SalesforceApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getErrors()).isEmpty();
                    assertThat(e.getErrorCode()).isNull();
                });
    }

    @Test
    void anErrorEntryWithAnUnsafeCodeIsNotEchoedOrMappedToABpmnError() {
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID))
                .willReturn(
                        json(400, "[{\"message\":\"x\",\"errorCode\":\"NOT FOUND " + MARKER + "\",\"fields\":[]}]")));
        Map<String, Object> call = deleteCall();
        call.put("bpmnErrorCodes", "NOT_FOUND");

        assertThatThrownBy(() -> client().execute(call, true))
                .isNotInstanceOf(BpmnError.class)
                .hasMessageNotContaining(MARKER);
    }

    @Test
    void aRedirectIsNotFollowed() {
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "https://evil.example/steal")));

        assertThatThrownBy(() -> client().execute(deleteCall(), true))
                .isInstanceOfSatisfying(
                        SalesforceApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(302));
    }

    @Test
    void aCreateAnsweredWithSuccessFalseFailsWithTheErrorCodes() {
        SF.stubFor(post(urlEqualTo(DATA + "/sobjects/Lead/"))
                .willReturn(json(
                        200,
                        "{\"id\":null,\"success\":false,\"errors\":[{\"message\":\"" + MARKER
                                + "\",\"errorCode\":\"REQUIRED_FIELD_MISSING\",\"fields\":[\"LastName\"]}]}")));

        assertThatThrownBy(() -> client().execute(
                                params("operation", "create", "sObject", "Lead", "record", Map.of("Company", "X")),
                                true))
                .isInstanceOfSatisfying(SalesforceApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("REQUIRED_FIELD_MISSING");
                    assertThat(e.getMessage()).doesNotContain(MARKER);
                });
    }

    @Test
    void anUpsertAnswered204WithoutABodyNamesTheApiVersionRequirement() {
        SF.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/F-1")).willReturn(noContent()));

        assertThatThrownBy(() -> client().execute(
                                params(
                                        "operation",
                                        "upsert",
                                        "sObject",
                                        "Lead",
                                        "externalIdField",
                                        "Web_Form_Id__c",
                                        "externalId",
                                        "F-1",
                                        "record",
                                        Map.of("LastName", "X")),
                                true))
                .hasMessageContaining("api-version 46.0");
    }

    // --- queries ------------------------------------------------------------------------------

    @Test
    void aQueryWithExactlyMaxRecordsAndNoMorePagesIsNotTruncated() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query")).willReturn(json(200, page(true, null, 0, 3))));

        Map<String, Object> result = client().execute(queryCall("maxRecords", 3), true);

        assertThat(result).containsEntry("recordCount", 3).containsEntry("truncated", false);
    }

    @Test
    void aQueryWithOneRecordBeyondMaxRecordsIsTruncatedAtTheBoundary() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query")).willReturn(json(200, page(true, null, 0, 4))));

        Map<String, Object> result = client().execute(queryCall("maxRecords", 3), true);

        assertThat(result).containsEntry("recordCount", 3).containsEntry("truncated", true);
    }

    @Test
    void aFullPageAtMaxRecordsWithAFurtherPageIsTruncatedWithoutFetchingIt() {
        String next = DATA + "/query/01gAAAA-2000";
        SF.stubFor(get(urlPathEqualTo(DATA + "/query")).willReturn(json(200, page(false, next, 0, 3))));
        SF.stubFor(get(urlEqualTo(next)).willReturn(json(200, page(true, null, 3, 3))));

        Map<String, Object> result = client().execute(queryCall("maxRecords", 3), true);

        assertThat(result).containsEntry("recordCount", 3).containsEntry("truncated", true);
        SF.verify(0, getRequestedFor(urlEqualTo(next)));
    }

    @Test
    void maxRecordsOutsideTheConfiguredBoundsIsRefusedBeforeAnyCall() {
        SalesforceOrgConfig config = Fixture.clientCredentials(base);
        config.setMaxQueryRecords(50);
        SalesforceClient client = Fixture.client(config);

        assertThatThrownBy(() -> client.execute(queryCall("maxRecords", 51), true))
                .hasMessageContaining("between 1 and 50");
        assertThatThrownBy(() -> client.execute(queryCall("maxRecords", 0), true))
                .hasMessageContaining("between 1 and 50");
        assertThatThrownBy(() -> client.execute(queryCall("maxRecords", "many"), true))
                .hasMessageContaining("whole number");
        SF.verify(0, postRequestedFor(urlEqualTo("/services/oauth2/token")));
    }

    @Test
    void anAbsoluteNextRecordsUrlOfAnotherHostIsRefusedEvenWithAMatchingPath() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(200, page(false, "https://evil.example" + DATA + "/query/01g-2", 0, 1))));

        assertThatThrownBy(() -> client().execute(queryCall(), true)).hasMessageContaining("no valid nextRecordsUrl");
    }

    @Test
    void aNextRecordsUrlWhoseLastSegmentIsADotSegmentIsRefusedBeforeAnyFurtherCall() {
        // "query/.." (and "query/.") would be normalised to another resource below /services/data/
        for (String segment : List.of("..", ".", ".hidden", "-1", "_x")) {
            SF.resetAll();
            Fixture.stubToken(SF);
            SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                    .willReturn(json(200, page(false, DATA + "/query/" + segment, 0, 1))));

            assertThatThrownBy(() -> client().execute(queryCall(), true))
                    .as(segment)
                    .hasMessageContaining("no valid nextRecordsUrl");
            SF.verify(1, getRequestedFor(urlPathMatching("/services/data/.*")));
        }
        SF.resetAll();
        Fixture.stubToken(SF);
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(200, page(false, DATA + "/query/01gD0000002HU6KIAW-2000", 0, 1))));
        SF.stubFor(
                get(urlEqualTo(DATA + "/query/01gD0000002HU6KIAW-2000")).willReturn(json(200, page(true, null, 1, 1))));
        assertThat(client().execute(queryCall(), true)).containsEntry("recordCount", 2);
    }

    @Test
    void aQueryThatSaysNotDoneWithoutNextRecordsUrlFails() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query")).willReturn(json(200, page(false, null, 0, 1))));

        assertThatThrownBy(() -> client().execute(queryCall(), true)).hasMessageContaining("no valid nextRecordsUrl");
    }

    @Test
    void aQueryAnswerWithoutRecordsOrWithANonObjectRecordFails() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query")).willReturn(json(200, "{\"totalSize\":0,\"done\":true}")));
        assertThatThrownBy(() -> client().execute(queryCall(), true)).hasMessageContaining("no 'records' array");

        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(200, "{\"totalSize\":1,\"done\":true,\"records\":[\"text\"]}")));
        assertThatThrownBy(() -> client().execute(queryCall(), true)).hasMessageContaining("not an object");
    }

    @Test
    void anEmptyQueryResultIsAnEmptyListWithCountZero() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(200, "{\"totalSize\":0,\"done\":true,\"records\":[]}")));

        Map<String, Object> result = client().execute(queryCall(), true);

        assertThat(result).containsEntry("recordCount", 0).containsEntry("truncated", false);
        assertThat(result.get("recordsJson")).isEqualTo("[]");
    }

    // --- concurrency --------------------------------------------------------------------------

    @Test
    void concurrentCallsOnAColdOrgShareOneTokenRequest() throws Exception {
        SF.resetAll();
        SF.stubFor(Fixture.tokenStub(base, Fixture.ACCESS_TOKEN)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withFixedDelay(300)
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN + "\",\"instance_url\":\"" + base
                                + "\",\"token_type\":\"Bearer\"}")));
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + ID)).willReturn(noContent()));
        SalesforceClient client = client();
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Map<String, Object>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Map<String, Object>> call = () -> {
                    go.await(10, TimeUnit.SECONDS);
                    return client.execute(deleteCall(), true);
                };
                futures.add(pool.submit(call));
            }
            go.countDown();
            for (Future<Map<String, Object>> future : futures) {
                assertThat(future.get(30, TimeUnit.SECONDS)).containsEntry("status", 204);
            }
        } finally {
            pool.shutdownNow();
        }
        SF.verify(1, postRequestedFor(urlEqualTo("/services/oauth2/token")));
    }
}
