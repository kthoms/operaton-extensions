/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static io.github.kthoms.operaton.connector.odata.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Adversarial cases next to {@link TransportTest} and {@link ODataClientTest}: the retry rule of
 * each changing method, a failed precondition on update, an HTTP 401 without OAuth, the OAuth
 * refresh together with the CSRF token, answers that are not what the OData JSON format says, and
 * the boundary of {@code maxResults}.
 */
class AdversarialTransportTest {

    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVER.start();
    }

    private static final String ORDER = ROOT_PATH + "/SalesOrders(1)";

    String base;
    Fixture.RecordingSleeper sleeper;

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
        base = "http://localhost:" + SERVER.port();
        sleeper = new Fixture.RecordingSleeper();
    }

    private ODataClient basic() {
        return Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC());
    }

    /** The first call of {@code method} on {@code url} answers 503, the second the given success. */
    private void failOnceThenSucceed(String method, String url, int successStatus) {
        MappingBuilder first = request(method, url)
                .inScenario(method)
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("second")
                .willReturn(json(503, "{}"));
        MappingBuilder second = request(method, url)
                .inScenario(method)
                .whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(successStatus));
        SERVER.stubFor(first);
        SERVER.stubFor(second);
    }

    private static MappingBuilder request(String method, String url) {
        return switch (method) {
            case "PATCH" -> patch(urlEqualTo(url));
            case "PUT" -> put(urlEqualTo(url));
            case "DELETE" -> delete(urlEqualTo(url));
            default -> throw new IllegalArgumentException(method);
        };
    }

    // --- retry rule per changing method -------------------------------------------------------

    @Test
    void anUpdateWithIfMatchIsNotRepeatedAfter502503Or504() {
        for (int status : new int[] {502, 503, 504}) {
            SERVER.resetAll();
            SERVER.stubFor(patch(urlEqualTo(ORDER)).willReturn(json(status, "{}")));

            assertThatThrownBy(() -> basic().execute(
                                    params(
                                            "operation",
                                            "update",
                                            "entitySet",
                                            "SalesOrders",
                                            "key",
                                            1,
                                            "entity",
                                            Map.of("Status", "Released"),
                                            "ifMatch",
                                            "W/\"E1\""),
                                    true))
                    .isInstanceOfSatisfying(
                            ODataApiException.class,
                            e -> assertThat(e.getHttpStatus()).isEqualTo(status));
            SERVER.verify(1, patchRequestedFor(urlEqualTo(ORDER)));
        }
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void anUpdateWithoutIfMatchAndADeleteAreRepeatedAfter503WithTheSameBody() {
        failOnceThenSucceed("PATCH", ORDER, 204);
        basic().execute(
                        params(
                                "operation",
                                "update",
                                "entitySet",
                                "SalesOrders",
                                "key",
                                1,
                                "entity",
                                Map.of("Status", "Released")),
                        true);
        SERVER.verify(2, patchRequestedFor(urlEqualTo(ORDER)).withRequestBody(equalTo("{\"Status\":\"Released\"}")));

        SERVER.resetAll();
        failOnceThenSucceed("PUT", ORDER, 204);
        basic().execute(
                        params(
                                "operation",
                                "update",
                                "entitySet",
                                "SalesOrders",
                                "key",
                                1,
                                "entity",
                                Map.of("Status", "Open"),
                                "mode",
                                "PUT"),
                        true);
        SERVER.verify(2, putRequestedFor(urlEqualTo(ORDER)).withRequestBody(equalTo("{\"Status\":\"Open\"}")));

        SERVER.resetAll();
        failOnceThenSucceed("DELETE", ORDER, 204);
        Map<String, Object> deleted =
                basic().execute(params("operation", "delete", "entitySet", "SalesOrders", "key", 1), true);
        SERVER.verify(2, deleteRequestedFor(urlEqualTo(ORDER)));
        assertThat(deleted.get("status")).isEqualTo(204);
        assertThat(deleted.get("alreadyDeleted")).isEqualTo(false);
        assertThat(sleeper.waits()).hasSize(3);
    }

    @Test
    void aDeleteWithIfMatchIsNotRepeatedAfter502503Or504() {
        for (int status : new int[] {502, 503, 504}) {
            SERVER.resetAll();
            SERVER.stubFor(delete(urlEqualTo(ORDER)).willReturn(json(status, "{}")));

            assertThatThrownBy(() -> basic().execute(
                                    params(
                                            "operation",
                                            "delete",
                                            "entitySet",
                                            "SalesOrders",
                                            "key",
                                            1,
                                            "ifMatch",
                                            "W/\"1\""),
                                    true))
                    .isInstanceOfSatisfying(
                            ODataApiException.class,
                            e -> assertThat(e.getHttpStatus()).isEqualTo(status));
            SERVER.verify(1, deleteRequestedFor(urlEqualTo(ORDER)));
        }
    }

    @Test
    void aDeleteThatFindsTheEntityGoneAfterAServerErrorIsAlreadyDeleted() {
        failOnceThenSucceed("DELETE", ORDER, 404);

        Map<String, Object> result =
                basic().execute(params("operation", "delete", "entitySet", "SalesOrders", "key", 1), true);

        assertThat(result.get("status")).isEqualTo(404);
        assertThat(result.get("alreadyDeleted")).isEqualTo(true);
        SERVER.verify(2, deleteRequestedFor(urlEqualTo(ORDER)));
    }

    @Test
    void aDeleteAnsweredWith404OnTheFirstAttemptOrAfterA429StaysNotFound() {
        SERVER.stubFor(delete(urlEqualTo(ORDER)).willReturn(json(404, "{}")));
        assertThatThrownBy(() -> basic().execute(
                                params(
                                        "operation",
                                        "delete",
                                        "entitySet",
                                        "SalesOrders",
                                        "key",
                                        1,
                                        "bpmnErrorOn",
                                        "NOT_FOUND"),
                                true))
                .isInstanceOf(BpmnError.class);
        assertThatThrownBy(() ->
                        basic().execute(params("operation", "delete", "entitySet", "SalesOrders", "key", 1), true))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(404));
        SERVER.verify(2, deleteRequestedFor(urlEqualTo(ORDER)));

        // a 429 means the request was not processed: a 404 after it is a real 404
        SERVER.resetAll();
        SERVER.stubFor(delete(urlEqualTo(ORDER))
                .inScenario("429")
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("second")
                .willReturn(json(429, "{}")));
        SERVER.stubFor(delete(urlEqualTo(ORDER))
                .inScenario("429")
                .whenScenarioStateIs("second")
                .willReturn(json(404, "{}")));
        assertThatThrownBy(() ->
                        basic().execute(params("operation", "delete", "entitySet", "SalesOrders", "key", 1), true))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(404));
    }

    @Test
    void anActionIsNeverRepeatedAfter502503Or504() {
        for (int status : new int[] {502, 503, 504}) {
            SERVER.resetAll();
            SERVER.stubFor(post(urlEqualTo(ORDER + "/Sales.Release")).willReturn(json(status, "{}")));

            assertThatThrownBy(() -> basic().execute(
                                    params(
                                            "operation",
                                            "action",
                                            "action",
                                            "Sales.Release",
                                            "entitySet",
                                            "SalesOrders",
                                            "key",
                                            1),
                                    true))
                    .isInstanceOfSatisfying(
                            ODataApiException.class,
                            e -> assertThat(e.getHttpStatus()).isEqualTo(status));
            SERVER.verify(1, postRequestedFor(urlEqualTo(ORDER + "/Sales.Release")));
        }
        assertThat(sleeper.waits()).isEmpty();
    }

    // --- failed precondition on update --------------------------------------------------------

    @Test
    void anUpdateWithAStaleEtagFailsWith412OnceAndIsABpmnErrorOnlyWhenListed() {
        SERVER.stubFor(patch(urlEqualTo(ORDER))
                .willReturn(json(
                        412, "{\"error\":{\"code\":\"PreconditionFailed\",\"message\":\"Customer Acme changed\"}}")));
        Map<String, Object> call = params(
                "operation",
                "update",
                "entitySet",
                "SalesOrders",
                "key",
                1,
                "entity",
                Map.of("Status", "X"),
                "ifMatch",
                "W/\"old\"");

        assertThatThrownBy(() -> basic().execute(call, true)).isInstanceOfSatisfying(ODataApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(412);
            assertThat(e.errorKind()).isEqualTo("PRECONDITION_FAILED");
            assertThat(e.getMessage()).contains("PreconditionFailed").doesNotContain("Acme");
        });
        SERVER.verify(1, patchRequestedFor(urlEqualTo(ORDER)));

        Map<String, Object> listed = new java.util.LinkedHashMap<>(call);
        listed.put("bpmnErrorOn", "PRECONDITION_FAILED");
        assertThatThrownBy(() -> basic().execute(listed, true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("ODATA_PRECONDITION_FAILED"));
    }

    // --- authentication failures --------------------------------------------------------------

    @Test
    void anHttp401WithBasicAuthenticationIsNotRepeatedAndNeverABpmnError() {
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(401, "{\"error\":{\"code\":\"Unauthorized\"}}")));

        assertThatThrownBy(() -> basic().execute(
                                params(
                                        "operation",
                                        "read",
                                        "entitySet",
                                        "SalesOrders",
                                        "key",
                                        1,
                                        "bpmnErrorOn",
                                        "FORBIDDEN,NOT_FOUND,BAD_REQUEST"),
                                true))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(401));
        SERVER.verify(1, getRequestedFor(urlEqualTo(ORDER)));
    }

    @Test
    void anOauthRefreshAfter401OfAChangeKeepsTheCsrfTokenAndSendsTheNewBearer() {
        SERVER.stubFor(post("/oauth/token")
                .inScenario("tok")
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("t2")
                .willReturn(json(200, "{\"access_token\":\"tok-1\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
        SERVER.stubFor(post("/oauth/token")
                .inScenario("tok")
                .whenScenarioStateIs("t2")
                .willReturn(json(200, "{\"access_token\":\"tok-2\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .withHeader("X-CSRF-Token", equalTo("Fetch"))
                .willReturn(json(200, "{}").withHeader("x-csrf-token", "csrf-1")));
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .withHeader("Authorization", equalTo("Bearer tok-1"))
                .willReturn(json(401, "{}")));
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .withHeader("Authorization", equalTo("Bearer tok-2"))
                .withHeader("X-CSRF-Token", equalTo("csrf-1"))
                .willReturn(json(201, "{\"Id\":7}")));
        ODataServiceConfig config = Fixture.oauth(base);
        config.setCsrfProtection(true);

        Map<String, Object> result = Fixture.client(config, sleeper, Clock.systemUTC())
                .execute(params("operation", "create", "entitySet", "SalesOrders", "entity", Map.of("a", 1)), true);

        assertThat(result.get("status")).isEqualTo(201);
        SERVER.verify(2, postRequestedFor(urlEqualTo("/oauth/token")));
        SERVER.verify(1, getRequestedFor(urlEqualTo(ROOT_PATH)));
        SERVER.verify(2, postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders")));
    }

    @Test
    void aCsrfRefreshIsOnlyDoneOnceAndAFurther403IsAnApiException() {
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH)).willReturn(json(200, "{}").withHeader("x-csrf-token", "c")));
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .willReturn(json(403, "{}").withHeader("x-csrf-token", "Required")));
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);

        assertThatThrownBy(() -> Fixture.client(config, sleeper, Clock.systemUTC())
                        .execute(
                                params("operation", "create", "entitySet", "SalesOrders", "entity", Map.of("a", 1)),
                                true))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(403));
        SERVER.verify(2, postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders")));
        SERVER.verify(2, getRequestedFor(urlEqualTo(ROOT_PATH)));
    }

    // --- answers that are not OData JSON ------------------------------------------------------

    @Test
    void aSuccessAnswerThatIsNoJsonObjectFailsEveryOperationNamingNeitherBodyNorKey() {
        String garbage = "<html>SECRET-ENTITY-VALUE {\"unclosed\":";
        SERVER.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(1)"))
                .willReturn(aResponse().withStatus(200).withBody(garbage)));
        SERVER.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders"))
                .willReturn(aResponse().withStatus(200).withBody(garbage)));
        SERVER.stubFor(post(urlPathEqualTo(ROOT_PATH + "/SalesOrders"))
                .willReturn(aResponse().withStatus(201).withBody(garbage)));
        SERVER.stubFor(patch(urlPathEqualTo(ROOT_PATH + "/SalesOrders(1)"))
                .willReturn(aResponse().withStatus(200).withBody(garbage)));
        SERVER.stubFor(post(urlPathEqualTo(ROOT_PATH + "/SalesOrders(1)/Sales.Release"))
                .willReturn(aResponse().withStatus(200).withBody(garbage)));
        SERVER.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Sales.Top()"))
                .willReturn(aResponse().withStatus(200).withBody("[1,2]")));

        for (Map<String, Object> call : java.util.List.of(
                params("operation", "read", "entitySet", "SalesOrders", "key", 1),
                params("operation", "query", "entitySet", "SalesOrders"),
                params("operation", "create", "entitySet", "SalesOrders", "entity", Map.of("a", 1)),
                params("operation", "update", "entitySet", "SalesOrders", "key", 1, "entity", Map.of("a", 1)),
                params("operation", "action", "action", "Sales.Release", "entitySet", "SalesOrders", "key", 1),
                params("operation", "function", "function", "Sales.Top"))) {
            assertThatThrownBy(() -> basic().execute(call, true))
                    .isInstanceOf(ODataException.class)
                    .hasMessageContaining("not a JSON object")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET-ENTITY-VALUE"));
        }
    }

    @Test
    void errorAnswersOfEveryShapeBecomeAnApiExceptionWithTheStatusAndOnlyMachineCodes() {
        String[] bodies = {
            "",
            "[]",
            "null",
            "<html>Bad gateway</html>",
            "{\"error\":\"text\"}",
            "{\"error\":{}}",
            "{\"error\":{\"details\":\"x\"}}",
            "{\"error\":{\"code\":{\"a\":1},\"details\":[1,\"x\",{}]}}",
            "{\"error\":{\"code\":\"has space and \\u0000 control\"}}"
        };
        for (String body : bodies) {
            SERVER.resetAll();
            SERVER.stubFor(get(urlEqualTo(ORDER))
                    .willReturn(aResponse().withStatus(422).withBody(body)));

            assertThatThrownBy(() ->
                            basic().execute(params("operation", "read", "entitySet", "SalesOrders", "key", 1), true))
                    .as(body)
                    .isInstanceOfSatisfying(ODataApiException.class, e -> {
                        assertThat(e.getHttpStatus()).isEqualTo(422);
                        assertThat(e.getErrorCodes()).isEmpty();
                        assertThat(e.getMessage())
                                .endsWith("failed with HTTP 422")
                                .doesNotContain("control");
                    });
        }
    }

    @Test
    void onlyTheFirstFourErrorCodesAreNamedInTheMessage() {
        SERVER.stubFor(get(urlEqualTo(ORDER))
                .willReturn(json(
                        400,
                        "{\"error\":{\"code\":\"C0\",\"details\":[{\"code\":\"C1\"},{\"code\":\"C2\"},{\"code\":\"C3\"},"
                                + "{\"code\":\"C4\"},{\"code\":\"C5\"}]}}")));

        assertThatThrownBy(
                        () -> basic().execute(params("operation", "read", "entitySet", "SalesOrders", "key", 1), true))
                .isInstanceOfSatisfying(ODataApiException.class, e -> {
                    assertThat(e.getErrorCodes()).containsExactly("C0", "C1", "C2", "C3", "C4", "C5");
                    assertThat(e.getMessage()).contains("C0, C1, C2, C3").doesNotContain("C4");
                });
    }

    // --- maxResults boundary ------------------------------------------------------------------

    @Test
    void maxResultsEqualToTheNumberOfEntitiesWithoutNextLinkIsNotTruncated() {
        SERVER.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders"))
                .willReturn(json(200, "{\"value\":[{\"Id\":1},{\"Id\":2},{\"Id\":3}]}")));

        Map<String, Object> exact =
                basic().execute(params("operation", "query", "entitySet", "SalesOrders", "maxResults", 3), true);
        Map<String, Object> below =
                basic().execute(params("operation", "query", "entitySet", "SalesOrders", "maxResults", 2), true);

        assertThat(exact.get("count")).isEqualTo(3);
        assertThat(exact.get("truncated")).isEqualTo(false);
        assertThat(below.get("count")).isEqualTo(2);
        assertThat(below.get("truncated")).isEqualTo(true);
        assertThat(exact.get("pages")).isEqualTo(1);
    }

    @Test
    void maxResultsAboveTheServiceLimitAndBelowOneAreRefusedBeforeAnyRequest() {
        ODataServiceConfig config = Fixture.basic(base);
        config.setMaxResults(5);
        for (Object bad : new Object[] {6, 0, -1, "x"}) {
            assertThatThrownBy(() -> Fixture.client(config, sleeper, Clock.systemUTC())
                            .execute(params("operation", "query", "entitySet", "SalesOrders", "maxResults", bad), true))
                    .isInstanceOf(ODataException.class);
        }
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }
}
