/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The HTTP behaviour of the connector's client against WireMock: the request that reaches the
 * endpoint (GraphQL over HTTP), authentication, the status handling, retries of HTTP 429, deadlines,
 * size and depth limits, and that no message contains a secret, a query or data.
 */
class TransportTest {

    private static final WireMockServer SERVER =
            new WireMockServer(wireMockConfig().dynamicPort());
    private static final String TOKEN = "s3cr3t-bearer-token";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-15T10:00:00Z"), ZoneOffset.UTC);

    private final List<Duration> sleeps = new ArrayList<>();
    private final List<GraphqlClient> clients = new ArrayList<>();

    @BeforeAll
    static void start() {
        SERVER.start();
    }

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
        sleeps.clear();
    }

    @AfterEach
    void closeClients() {
        clients.forEach(GraphqlClient::close);
    }

    private GraphqlClient client(Consumer<GraphqlEndpointConfig> change) {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl("http://localhost:" + SERVER.port() + "/graphql");
        config.setAuthentication("bearer");
        config.setToken(TOKEN);
        config.setRetryDelay(Duration.ofMillis(100));
        change.accept(config);
        config.validate("test");
        GraphqlClient client = new GraphqlClient("test", config.copy(), sleeps::add, CLOCK);
        clients.add(client);
        return client;
    }

    private GraphqlClient client() {
        return client(c -> {});
    }

    private static Map<String, Object> call(String query) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("query", query);
        return parameters;
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/graphql-response+json")
                .withBody(body);
    }

    private static void stubAnswer(int status, String body) {
        SERVER.stubFor(post(urlEqualTo("/graphql")).willReturn(json(status, body)));
    }

    // --- the request -----------------------------------------------------------------------------

    @Test
    void theRequestIsAJsonPostWithQueryVariablesAndOperationNameAndTheConfiguredHeaders() {
        stubAnswer(200, "{\"data\":{\"customer\":{\"name\":\"Acme\"}}}");
        Map<String, Object> parameters = call("query Find($id: ID!) { customer(id: $id) { name } }");
        parameters.put("variables", Map.of("id", "C-1"));
        parameters.put("operationName", "Find");

        client(c -> c.setHeaders(Map.of("X-Tenant", "acme"))).execute(parameters, true);

        SERVER.verify(
                1,
                postRequestedFor(urlEqualTo("/graphql"))
                        .withHeader("Content-Type", containing("application/json"))
                        .withHeader("Accept", containing("application/graphql-response+json"))
                        .withHeader("Accept", containing("application/json"))
                        .withHeader("Authorization", equalTo("Bearer " + TOKEN))
                        .withHeader("X-Tenant", equalTo("acme"))
                        .withRequestBody(equalToJson(
                                "{\"query\":\"query Find($id: ID!) { customer(id: $id) { name } }\","
                                        + "\"variables\":{\"id\":\"C-1\"},\"operationName\":\"Find\"}",
                                false,
                                false)));
    }

    @Test
    void variablesAndOperationNameAreLeftOutWhenNotGiven() {
        stubAnswer(200, "{\"data\":{\"ping\":\"pong\"}}");

        client().execute(call("{ ping }"), true);

        SERVER.verify(postRequestedFor(urlEqualTo("/graphql"))
                .withRequestBody(equalToJson("{\"query\":\"{ ping }\"}", false, false)));
    }

    @Test
    void basicAuthenticationSendsTheEncodedCredentials() {
        stubAnswer(200, "{\"data\":{}}");

        client(c -> {
                    c.setAuthentication("basic");
                    c.setToken(null);
                    c.setUsername("integration");
                    c.setPassword("p4ss:word");
                })
                .execute(call("{ ping }"), true);

        String expected = Base64.getEncoder().encodeToString("integration:p4ss:word".getBytes(StandardCharsets.UTF_8));
        SERVER.verify(
                postRequestedFor(urlEqualTo("/graphql")).withHeader("Authorization", equalTo("Basic " + expected)));
    }

    @Test
    void noAuthenticationSendsNoAuthorizationHeader() {
        stubAnswer(200, "{\"data\":{}}");

        client(c -> {
                    c.setAuthentication("none");
                    c.setToken(null);
                })
                .execute(call("{ ping }"), true);

        assertThat(SERVER.getAllServeEvents().get(0).getRequest().containsHeader("Authorization"))
                .isFalse();
    }

    @Test
    void aVariableValueIsAJsonValueNeverPartOfTheQueryText() {
        stubAnswer(200, "{\"data\":{}}");
        String hostile = "x\") { id } } mutation Evil { deleteEverything }  \\ \u0000 \n";
        Map<String, Object> parameters = call("query($name: String!) { find(name: $name) { id } }");
        parameters.put(
                "variables",
                Map.of("name", hostile, "nested", Map.of("list", List.of(1, "two", true, Map.of("k", "v")))));

        client().execute(parameters, true);

        Map<String, Object> body =
                Json.readObject(SERVER.getAllServeEvents().get(0).getRequest().getBodyAsString());
        assertThat(body.get("query")).isEqualTo("query($name: String!) { find(name: $name) { id } }");
        @SuppressWarnings("unchecked")
        Map<String, Object> variables = (Map<String, Object>) body.get("variables");
        assertThat(variables.get("name")).isEqualTo(hostile);
        assertThat(variables.get("nested")).isEqualTo(Map.of("list", List.of(1L, "two", true, Map.of("k", "v"))));
    }

    @Test
    void variablesCanBeAJsonObjectText() {
        stubAnswer(200, "{\"data\":{}}");
        Map<String, Object> parameters = call("query($id: ID!) { c(id: $id) { id } }");
        parameters.put("variables", "{\"id\":\"C-1\",\"limit\":12345678901234567890}");

        client().execute(parameters, true);

        SERVER.verify(postRequestedFor(urlEqualTo("/graphql"))
                .withRequestBody(containing("\"variables\":{\"id\":\"C-1\",\"limit\":12345678901234567890}")));
    }

    @Test
    void variablesThatAreNeitherAMapNorJsonObjectTextAreRefusedWithoutEchoingThem() {
        Map<String, Object> parameters = call("{ x }");
        parameters.put("variables", "not json TOP-SECRET");
        assertThatThrownBy(() -> client().execute(parameters, true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("parameter 'variables' must be a map or a JSON object text")
                .hasMessageNotContaining("TOP-SECRET");
        parameters.put("variables", List.of(1, 2));
        assertThatThrownBy(() -> client().execute(parameters, true))
                .hasMessageContaining("parameter 'variables' must be a map");
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    // --- the answer ------------------------------------------------------------------------------

    @Test
    void aSuccessfulAnswerYieldsStatusDataJsonAndNoErrors() {
        stubAnswer(
                200,
                "{\"data\":{\"customer\":{\"name\":\"Acme\",\"credit\":12345678901234567890.123456789,\"n\":null}}}");

        Map<String, Object> result = client().execute(call("{ customer { name } }"), true);

        assertThat(result.get("status")).isEqualTo(200);
        assertThat(result.get("hasErrors")).isEqualTo(false);
        assertThat(result.get("errors")).isEqualTo(List.of());
        assertThat(result.get("errorsJson")).isEqualTo("[]");
        assertThat(((Map<?, ?>) result.get("data")).containsKey("customer")).isTrue();
        // a number keeps every digit
        assertThat(result.get("dataJson"))
                .isEqualTo("{\"customer\":{\"name\":\"Acme\",\"credit\":12345678901234567890.123456789,\"n\":null}}");
        assertThat(result.get("result")).isNull();
        assertThat(result.get("resultJson")).isNull();
        assertThat(result.get("mapped")).isEqualTo(Map.of());
        assertThat(result.get("mappedJson")).isEqualTo(Map.of());
    }

    @Test
    void theResultPointerAndTheMappingsReadTheData() {
        stubAnswer(
                200,
                "{\"data\":{\"customer\":{\"name\":\"Acme\",\"orders\":[{\"id\":7},{\"id\":8}],\"a/b\":true,\"note\":null}}}");
        Map<String, Object> parameters = call("{ customer { name } }");
        parameters.put("resultPointer", "/customer/orders/1/id");
        Map<String, Object> mappings = new LinkedHashMap<>();
        mappings.put("name", "/customer/name");
        mappings.put("orders", "/customer/orders");
        mappings.put("slash", "/customer/a~1b");
        mappings.put("note", "/customer/note");
        mappings.put("whole", "");
        parameters.put("mappings", mappings);

        Map<String, Object> result = client().execute(parameters, true);

        assertThat(result.get("result")).isEqualTo(8L);
        assertThat(result.get("resultJson")).isEqualTo("8");
        @SuppressWarnings("unchecked")
        Map<String, Object> mapped = (Map<String, Object>) result.get("mapped");
        assertThat(mapped.keySet()).containsExactly("name", "orders", "slash", "note", "whole");
        assertThat(mapped.get("name")).isEqualTo("Acme");
        assertThat(mapped.get("orders")).isEqualTo(List.of(Map.of("id", 7L), Map.of("id", 8L)));
        assertThat(mapped.get("slash")).isEqualTo(true);
        assertThat(mapped.get("note")).isNull();
        assertThat(mapped.get("whole")).isEqualTo(result.get("data"));
        @SuppressWarnings("unchecked")
        Map<String, Object> mappedJson = (Map<String, Object>) result.get("mappedJson");
        assertThat(mappedJson.get("name")).isEqualTo("Acme");
        assertThat(mappedJson.get("orders")).isEqualTo("[{\"id\":7},{\"id\":8}]");
        assertThat(mappedJson.get("slash")).isEqualTo(true);
        assertThat(mappedJson.get("note")).isNull();
    }

    @Test
    void theBpmnErrorMessageIsCutToTheStringVariableLimitAndNeverCarriesTheErrorList() {
        stubAnswer(
                200,
                "{\"errors\":[{\"message\":\"" + "m".repeat(5000) + "\",\"extensions\":{\"echo\":\"TOP-SECRET\"}},"
                        + "{\"message\":\"second\"}]}");

        assertThatThrownBy(() -> client().execute(call("{ a }"), true)).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getMessage())
                    .startsWith("2 GraphQL error(s); first: mmm")
                    .hasSize(2000);
            assertThat(e.getMessage()).doesNotContain("TOP-SECRET");
        });
    }

    @Test
    void aSyntaxErrorInAPointerFailsBeforeAnythingIsSent() {
        Map<String, Object> pointer = call("mutation { a }");
        pointer.put("resultPointer", "customer");
        assertThatThrownBy(() -> client().execute(pointer, true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("'resultPointer'");

        Map<String, Object> mapping = call("mutation { a }");
        mapping.put("mappings", Map.of("first", "no-slash"));
        assertThatThrownBy(() -> client().execute(mapping, true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("mapping 'first'");

        SERVER.verify(0, postRequestedFor(urlEqualTo("/graphql")));
    }

    @Test
    void aPointerThatDoesNotResolveFailsTheCallInsteadOfYieldingNull() {
        stubAnswer(200, "{\"data\":{\"customer\":{\"name\":\"TOP-SECRET-NAME\"}}}");
        Map<String, Object> parameters = call("{ customer { name } }");
        parameters.put("resultPointer", "/customer/nmae");
        assertThatThrownBy(() -> client().execute(parameters, true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("'resultPointer'")
                .hasMessageContaining("'/customer/nmae'")
                .hasMessageNotContaining("TOP-SECRET-NAME");

        Map<String, Object> mapping = call("{ customer { name } }");
        mapping.put("mappings", Map.of("first", "/customer/orders/0"));
        assertThatThrownBy(() -> client().execute(mapping, true))
                .hasMessageContaining("mapping 'first'")
                .hasMessageContaining("'/customer/orders/0'");
    }

    @Test
    void pointerAndMappingParametersAreValidatedBeforeTheCall() {
        Map<String, Object> parameters = call("{ x }");
        parameters.put("resultPointer", "customer");
        assertThatThrownBy(() -> client().execute(parameters, true)).hasMessageContaining("not a JSON pointer");
        parameters.put("resultPointer", "/ok");
        parameters.put("mappings", Map.of("bad name", "/x"));
        assertThatThrownBy(() -> client().execute(parameters, true)).hasMessageContaining("a 'mappings' name must be");
        parameters.put("mappings", Map.of("n", 5));
        assertThatThrownBy(() -> client().execute(parameters, true))
                .hasMessageContaining("mapping 'n' must be a JSON pointer text, was Integer");
        parameters.put("mappings", Map.of("n", "nope"));
        assertThatThrownBy(() -> client().execute(parameters, true)).hasMessageContaining("mapping 'n'");
        parameters.put("mappings", "{\"n\": \"/x\"");
        assertThatThrownBy(() -> client().execute(parameters, true))
                .hasMessageContaining("parameter 'mappings' must be a map or a JSON object text");
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void mappingsCanBeAJsonObjectText() {
        stubAnswer(200, "{\"data\":{\"a\":{\"b\":1}}}");
        Map<String, Object> parameters = call("{ a { b } }");
        parameters.put("mappings", "{\"b\":\"/a/b\"}");

        Map<String, Object> result = client().execute(parameters, true);

        assertThat(((Map<?, ?>) result.get("mapped")).get("b")).isEqualTo(1L);
    }

    // --- GraphQL errors ----------------------------------------------------------------------------

    private static final String PARTIAL =
            "{\"data\":{\"customers\":[{\"name\":\"Acme\",\"email\":null}]},\"errors\":[{\"message\":\"mail service"
                    + " unavailable\",\"path\":[\"customers\",0,\"email\"],\"extensions\":{\"code\":\"UNAVAILABLE\"}}]}";

    @Test
    void errorsWithPartialDataBecomeABpmnErrorByDefaultAndTheMessageIsASummaryNotTheErrorList() {
        stubAnswer(200, PARTIAL);

        assertThatThrownBy(() -> client().execute(call("{ customers { name email } }"), true))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_ERRORS");
                    assertThat(e.getMessage()).isEqualTo("1 GraphQL error(s); first: mail service unavailable");
                });
    }

    @Test
    void anEmptyBpmnErrorOnReturnsPartialDataTogetherWithTheErrorList() {
        stubAnswer(200, PARTIAL);
        Map<String, Object> parameters = call("{ customers { name email } }");
        parameters.put("bpmnErrorOn", List.of());

        Map<String, Object> result = client().execute(parameters, true);

        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat(result.get("status")).isEqualTo(200);
        assertThat(((Map<?, ?>) result.get("data")).get("customers")).isNotNull();
        assertThat(result.get("errors"))
                .isEqualTo(List.of(Map.of(
                        "message",
                        "mail service unavailable",
                        "path",
                        List.of("customers", 0L, "email"),
                        "extensions",
                        Map.of("code", "UNAVAILABLE"))));
        assertThat((String) result.get("errorsJson")).contains("\"UNAVAILABLE\"");
    }

    @Test
    void anAnswerWithErrorsAndNullDataHasNothingToPointInto() {
        stubAnswer(200, "{\"data\":null,\"errors\":[{\"message\":\"boom\"}]}");
        Map<String, Object> parameters = call("{ x }");
        parameters.put("bpmnErrorOn", "");
        parameters.put("resultPointer", "/x");
        parameters.put("mappings", Map.of("y", "/y"));

        Map<String, Object> result = client().execute(parameters, true);

        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat(result.get("data")).isNull();
        assertThat(result.get("dataJson")).isNull();
        assertThat(result.get("result")).isNull();
        assertThat(result.get("resultJson")).isNull();
        assertThat(((Map<?, ?>) result.get("mapped")).get("y")).isNull();
        assertThat(((Map<?, ?>) result.get("mapped")).containsKey("y")).isTrue();
    }

    @Test
    void errorsWithoutADataMemberAreAGraphqlAnswerToo() {
        stubAnswer(200, "{\"errors\":[{\"message\":\"bad\"}]}");
        Map<String, Object> parameters = call("{ x }");
        parameters.put("bpmnErrorOn", List.of());

        Map<String, Object> result = client().execute(parameters, true);

        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat(result.get("data")).isNull();
    }

    @Test
    void anAnswerWithEmptyOrNullErrorsHasNoErrors() {
        stubAnswer(200, "{\"data\":{\"x\":1},\"errors\":[]}");
        assertThat(client().execute(call("{ x }"), true).get("hasErrors")).isEqualTo(false);
        stubAnswer(200, "{\"data\":{\"x\":1},\"errors\":null}");
        assertThat(client().execute(call("{ x }"), true).get("hasErrors")).isEqualTo(false);
    }

    @Test
    void errorsOnAFailureStatusAreStillTheGraphqlErrors() {
        // GraphQL over HTTP: a request that fails validation is answered with HTTP 400 and an errors list
        stubAnswer(400, "{\"errors\":[{\"message\":\"Cannot query field 'nmae' on type 'Customer'.\"}]}");

        assertThatThrownBy(() -> client().execute(call("{ customer { nmae } }"), true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_ERRORS"));

        Map<String, Object> parameters = call("{ customer { nmae } }");
        parameters.put("bpmnErrorOn", List.of());
        Map<String, Object> result = client().execute(parameters, true);
        assertThat(result.get("status")).isEqualTo(400);
        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat(result.get("data")).isNull();
    }

    @Test
    void aLongErrorListIsSummarisedByCountAndFirstMessage() {
        StringBuilder errors = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            errors.append(i > 0 ? "," : "")
                    .append("{\"message\":\"failure number ")
                    .append(i)
                    .append("\"}");
        }
        stubAnswer(200, "{\"data\":null,\"errors\":[" + errors + "]}");

        assertThatThrownBy(() -> client(c -> c.setStringVariableLimit(300)).execute(call("{ x }"), true))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_ERRORS");
                    assertThat(e.getMessage()).hasSizeLessThanOrEqualTo(300);
                    assertThat(e.getMessage()).isEqualTo("40 GraphQL error(s); first: failure number 0");
                });
    }

    // --- HTTP failures -----------------------------------------------------------------------------

    @Test
    void aServerErrorWithoutAnErrorListFailsWithTheStatusAndNeverTheBody() {
        stubAnswer(500, "{\"trace\":\"java.lang.NullPointerException at TOP-SECRET-STACK\"}");

        assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                .isInstanceOfSatisfying(GraphqlApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(500);
                    assertThat(e.errorKind()).isNull();
                    assertThat(e.getMessage()).isEqualTo("GraphQL endpoint 'test' answered HTTP 500");
                });
        // not retried: a 5xx may have applied a mutation
        SERVER.verify(1, postRequestedFor(urlEqualTo("/graphql")));
        assertThat(sleeps).isEmpty();
    }

    @Test
    void onlyStatus2xx400And422AreGraphqlAnswersAnErrorListOnAnyOtherStatusIsAFailureOfTheEndpoint() {
        String errors = "{\"errors\":[{\"message\":\"unauthorized\"}]}";
        for (int status : new int[] {401, 403, 404, 500, 502, 503}) {
            stubAnswer(status, errors);
            // not a BPMN error GRAPHQL_ERRORS, although the body has an error list: the endpoint failed
            assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                    .as("HTTP " + status)
                    .isInstanceOfSatisfying(
                            GraphqlApiException.class,
                            e -> assertThat(e.getHttpStatus()).isEqualTo(status));
        }
        // 422 is a GraphQL answer, as some servers send it for invalid requests
        stubAnswer(422, errors);
        assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_ERRORS"));
        // a listed HTTP kind wins over the body of the answer
        stubAnswer(403, errors);
        Map<String, Object> parameters = call("{ ping }");
        parameters.put("bpmnErrorOn", "FORBIDDEN");
        assertThatThrownBy(() -> client().execute(parameters, true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_FORBIDDEN"));
    }

    @Test
    void a400WithoutAnErrorListIsAFailureOfTheEndpoint() {
        stubAnswer(400, "{\"message\":\"Bad Request\"}");
        assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                .isInstanceOfSatisfying(GraphqlApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(400);
                    assertThat(e.bpmnErrorCode()).isEqualTo("GRAPHQL_BAD_REQUEST");
                });
    }

    @Test
    void aHtmlErrorPageFromAGatewayFailsWithTheStatus() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse()
                        .withStatus(502)
                        .withHeader("Content-Type", "text/html")
                        .withBody("<html>Bad gateway</html>")));

        assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                .isInstanceOfSatisfying(
                        GraphqlApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(502));
    }

    @Test
    void theListedHttpFailuresBecomeBpmnErrorsAndOthersStayExceptions() {
        record Case(int status, String kind) {}
        for (Case c : List.of(
                new Case(400, "BAD_REQUEST"),
                new Case(403, "FORBIDDEN"),
                new Case(404, "NOT_FOUND"),
                new Case(422, "UNPROCESSABLE"))) {
            stubAnswer(c.status(), "{}");
            Map<String, Object> parameters = call("{ ping }");
            parameters.put("bpmnErrorOn", c.kind().toLowerCase());
            assertThatThrownBy(() -> client().execute(parameters, true)).isInstanceOfSatisfying(BpmnError.class, e -> {
                assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_" + c.kind());
                assertThat(e.getMessage()).contains("HTTP " + c.status());
            });
            // unlisted: an exception for the incident, whatever other kinds are listed
            parameters.put("bpmnErrorOn", "ERRORS");
            assertThatThrownBy(() -> client().execute(parameters, true))
                    .isInstanceOfSatisfying(
                            GraphqlApiException.class,
                            e -> assertThat(e.getHttpStatus()).isEqualTo(c.status()));
        }
    }

    @Test
    void authenticationAndThrottlingFailuresNeverBecomeBpmnErrors() {
        stubAnswer(401, "{}");
        assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                .isInstanceOfSatisfying(GraphqlApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(401);
                    assertThat(e.bpmnErrorCode()).isNull();
                });
        Map<String, Object> parameters = call("{ ping }");
        parameters.put("bpmnErrorOn", "UNAUTHORIZED");
        assertThatThrownBy(() -> client().execute(parameters, true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("'bpmnErrorOn' lists an unknown failure")
                .hasMessageContaining("BAD_REQUEST, ERRORS, FORBIDDEN, NOT_FOUND, UNPROCESSABLE");
    }

    @Test
    void bpmnErrorOnTakesAListATextOrAJsonArrayInAnyCase() {
        stubAnswer(404, "{}");
        for (Object listed : new Object[] {"errors, Not_Found", List.of("ERRORS", "NOT_FOUND"), "[\"NOT_FOUND\"]"}) {
            Map<String, Object> parameters = call("{ ping }");
            parameters.put("bpmnErrorOn", listed);
            assertThatThrownBy(() -> client().execute(parameters, true))
                    .isInstanceOfSatisfying(
                            BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_NOT_FOUND"));
        }
    }

    @Test
    void aRedirectIsAFailureAndNeverFollowed() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse()
                        .withStatus(302)
                        .withHeader("Location", "http://localhost:" + SERVER.port() + "/elsewhere")));
        SERVER.stubFor(get(urlEqualTo("/elsewhere")).willReturn(aResponse().withStatus(200)));
        SERVER.stubFor(post(urlEqualTo("/elsewhere")).willReturn(json(200, "{\"data\":{}}")));

        assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                .isInstanceOfSatisfying(
                        GraphqlApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(302));
        SERVER.verify(0, postRequestedFor(urlEqualTo("/elsewhere")));
    }

    // --- answers that are not GraphQL responses -------------------------------------------------------

    @Test
    void aSuccessStatusWithABodyThatIsNotAGraphqlResponseFailsLoudly() {
        record Case(String body, String message) {}
        for (Case c : List.of(
                new Case("<html>TOP-SECRET</html>", "with a body that is not valid JSON"),
                new Case("", "with a body that is not valid JSON"),
                new Case("[1,2]", "with JSON that is not an object"),
                new Case("\"TOP-SECRET\"", "with JSON that is not an object"),
                new Case("{\"hello\":\"TOP-SECRET\"}", "has neither 'data' nor 'errors'"),
                new Case("{\"data\":[1]}", "'data' is neither null nor an object"),
                new Case("{\"data\":\"TOP-SECRET\"}", "'data' is neither null nor an object"),
                new Case("{\"data\":{},\"errors\":\"TOP-SECRET\"}", "'errors' is not a list"),
                new Case(
                        "{\"data\":{},\"errors\":[\"TOP-SECRET\"]}",
                        "an entry of the answer's 'errors' is not an object"))) {
            stubAnswer(200, c.body());
            assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                    .as(c.body())
                    .isInstanceOf(GraphqlException.class)
                    .isNotInstanceOf(GraphqlApiException.class)
                    .hasMessageContaining(c.message())
                    .hasMessageContaining("GraphQL endpoint 'test'")
                    .hasMessageNotContaining("TOP-SECRET");
        }
    }

    @Test
    void a204AnswerIsNotAGraphqlResponse() {
        SERVER.stubFor(post(urlEqualTo("/graphql")).willReturn(aResponse().withStatus(204)));

        assertThatThrownBy(() -> client().execute(call("{ ping }"), true))
                .hasMessageContaining("answered HTTP 204")
                .hasMessageContaining("not valid JSON");
    }

    @Test
    void anAnswerOneByteOverTheCapFailsAndOneAtTheCapIsRead() {
        String prefix = "{\"data\":{\"x\":\"";
        String suffix = "\"}}";
        int cap = GraphqlHttp.MAX_BODY_BYTES;
        stubAnswer(200, prefix + "a".repeat(cap + 1 - prefix.length() - suffix.length()) + suffix);

        assertThatThrownBy(() ->
                        client(c -> c.setRequestTimeout(Duration.ofSeconds(60))).execute(call("{ x }"), true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("more than " + cap + " bytes");

        stubAnswer(200, prefix + "a".repeat(cap - prefix.length() - suffix.length()) + suffix);
        Map<String, Object> result =
                client(c -> c.setRequestTimeout(Duration.ofSeconds(60))).execute(call("{ x }"), true);
        assertThat(((String) ((Map<?, ?>) ((Map<?, ?>) result.get("data"))).get("x")))
                .hasSize(cap - prefix.length() - suffix.length());
    }

    @Test
    void theNestingDepthIsLimitedWithAnExceptionNotAStackOverflow() {
        stubAnswer(200, "{\"data\":{\"a\":" + "[".repeat(63) + "]".repeat(63) + "}}");
        assertThat(client().execute(call("{ a }"), true).get("status")).isEqualTo(200);

        stubAnswer(200, "{\"data\":{\"a\":" + "[".repeat(64) + "]".repeat(64) + "}}");
        assertThatThrownBy(() -> client().execute(call("{ a }"), true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("nesting deeper than 64");

        stubAnswer(200, "{\"data\":{\"a\":" + "[".repeat(100_000) + "}}");
        assertThatThrownBy(() -> client().execute(call("{ a }"), true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    // --- 429 -----------------------------------------------------------------------------------------

    private static void stubThrottledThenOk(int throttled, String retryAfter) {
        for (int i = 1; i <= throttled; i++) {
            ResponseDefinitionBuilder response = aResponse().withStatus(429);
            if (retryAfter != null) {
                response.withHeader("Retry-After", retryAfter);
            }
            SERVER.stubFor(post(urlEqualTo("/graphql"))
                    .inScenario("throttle")
                    .whenScenarioStateIs(i == 1 ? "Started" : "throttled-" + (i - 1))
                    .willReturn(response)
                    .willSetStateTo("throttled-" + i));
        }
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .inScenario("throttle")
                .whenScenarioStateIs("throttled-" + throttled)
                .willReturn(json(200, "{\"data\":{\"ok\":true}}")));
    }

    @Test
    void anHttp429IsRetriedAfterTheWaitTheEndpointAskedForEvenForAMutation() {
        stubThrottledThenOk(1, "2");

        Map<String, Object> result = client().execute(call("mutation { pay }"), true);

        assertThat(((Map<?, ?>) result.get("data")).get("ok")).isEqualTo(true);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        SERVER.verify(2, postRequestedFor(urlEqualTo("/graphql")));
    }

    @Test
    void withoutRetryAfterTheWaitDoublesFromTheRetryDelayUpToTheMaximum() {
        stubThrottledThenOk(4, null);

        client(c -> {
                    c.setMaxRetryWait(Duration.ofMillis(350));
                    c.setMaxRetries(5);
                })
                .execute(call("{ ok }"), true);

        assertThat(sleeps)
                .containsExactly(
                        Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(350), Duration.ofMillis(350));
    }

    @Test
    void retryAfterAsAnHttpDateIsHonoured() {
        stubThrottledThenOk(1, "Thu, 15 Jan 2026 10:00:07 GMT");

        client().execute(call("{ ok }"), true);

        assertThat(sleeps).containsExactly(Duration.ofSeconds(7));
    }

    @Test
    void anUnparseableRetryAfterFallsBackToTheBackoff() {
        stubThrottledThenOk(1, "soon");

        client().execute(call("{ ok }"), true);

        assertThat(sleeps).containsExactly(Duration.ofMillis(100));
    }

    @Test
    void whenTheRetriesAreUsedUpTheCallFailsWithTheStatusAndTheRetryCount() {
        stubAnswer(429, "{}");

        assertThatThrownBy(() -> client(c -> c.setMaxRetries(2)).execute(call("{ ok }"), true))
                .isInstanceOfSatisfying(GraphqlApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.bpmnErrorCode()).isNull();
                    assertThat(e.getMessage()).contains("still failing after 2 retries");
                });
        SERVER.verify(3, postRequestedFor(urlEqualTo("/graphql")));
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void zeroRetriesFailsAtOnce() {
        stubAnswer(429, "{}");

        assertThatThrownBy(() -> client(c -> c.setMaxRetries(0)).execute(call("{ ok }"), true))
                .hasMessageContaining("still failing after 0 retries");
        SERVER.verify(1, postRequestedFor(urlEqualTo("/graphql")));
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aRetryAfterLongerThanMaxRetryWaitFailsAtOnceWithoutSleeping() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "31")));

        assertThatThrownBy(() -> client().execute(call("{ ok }"), true))
                .isInstanceOfSatisfying(GraphqlApiException.class, e -> {
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(31));
                    assertThat(e.getMessage()).contains("asks to wait PT31S").contains("max-retry-wait PT30S");
                });
        assertThat(sleeps).isEmpty();
        SERVER.verify(1, postRequestedFor(urlEqualTo("/graphql")));
    }

    @Test
    void aWaitThatDoesNotFitTheMaxCallDurationFailsAtOnce() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "5")));

        assertThatThrownBy(() -> client(c -> {
                            c.setRequestTimeout(Duration.ofSeconds(1));
                            c.setMaxCallDuration(Duration.ofSeconds(2));
                        })
                        .execute(call("{ ok }"), true))
                .hasMessageContaining("does not fit into the max-call-duration PT2S");
        assertThat(sleeps).isEmpty();
    }

    // --- deadlines -----------------------------------------------------------------------------------

    @Test
    void aServerThatStallsTheAnswerHeadersFailsWithinTheRequestTimeout() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(json(200, "{\"data\":{}}").withFixedDelay(5_000)));

        long start = System.nanoTime();
        assertThatThrownBy(() ->
                        client(c -> c.setRequestTimeout(Duration.ofMillis(500))).execute(call("{ ok }"), true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("did not complete within request-timeout PT0.5S");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aServerThatStallsTheBodyFailsWithinTheRequestTimeoutToo() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(json(200, "{\"data\":{\"x\":\"" + "a".repeat(2000) + "\"}}")
                        .withChunkedDribbleDelay(4, 20_000)));

        long start = System.nanoTime();
        assertThatThrownBy(() ->
                        client(c -> c.setRequestTimeout(Duration.ofSeconds(1))).execute(call("{ ok }"), true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("request-timeout PT1S")
                .hasMessageContaining("answer headers and body included");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
    }

    @Test
    void theMaxCallDurationBoundsTheWholeCallAcrossRetries() {
        // every attempt answers 429 after 400 ms; the 1.2 s call deadline expires before the retries are used up
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(429).withFixedDelay(400)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client(c -> {
                            c.setRequestTimeout(Duration.ofSeconds(1));
                            c.setMaxCallDuration(Duration.ofMillis(1200));
                            c.setMaxRetries(10);
                            c.setRetryDelay(Duration.ofMillis(1));
                        })
                        .execute(call("{ ok }"), true))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("max-call-duration");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void anUnreachableEndpointFailsWithTheCauseTypeAndHintsAtConfiguration() {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl("http://localhost:1/graphql");
        config.setAuthentication("none");
        config.validate("test");
        GraphqlClient client = new GraphqlClient("test", config, sleeps::add, CLOCK);
        try {
            assertThatThrownBy(() -> client.execute(call("{ ok }"), true))
                    .isInstanceOf(GraphqlException.class)
                    .hasMessageContaining("Cannot call GraphQL endpoint 'test'")
                    .hasMessageContaining("check the url, the network and the timeouts");
        } finally {
            client.close();
        }
    }

    @Test
    void aClosedClientFailsLoudly() {
        GraphqlClient client = client();
        client.close();
        client.close();
        assertThatThrownBy(() -> client.execute(call("{ ok }"), true)).hasMessageContaining("the endpoint is closed");
    }

    // --- secrets -----------------------------------------------------------------------------------

    @Test
    void noFailureMessageContainsACredentialTheQueryOrTheAnswer() {
        List<Throwable> failures = new ArrayList<>();
        for (int status : new int[] {401, 403, 404, 429, 500, 503}) {
            stubAnswer(status, "{\"leak\":\"TOP-SECRET-ANSWER " + TOKEN + "\"}");
            Map<String, Object> parameters = call("query { TOP-SECRET-FIELD }");
            parameters.put("variables", Map.of("ssn", "TOP-SECRET-VARIABLE"));
            parameters.put("bpmnErrorOn", "FORBIDDEN,NOT_FOUND");
            try {
                client(c -> {
                            c.setMaxRetries(0);
                            c.setHeaders(Map.of("X-Api-Key", "key-secret-789"));
                        })
                        .execute(parameters, true);
            } catch (RuntimeException e) {
                failures.add(e);
            }
        }
        assertThat(failures).hasSize(6);
        for (Throwable failure : failures) {
            for (Throwable t = failure; t != null; t = t.getCause()) {
                assertThat(String.valueOf(t.getMessage()))
                        .doesNotContain(TOKEN)
                        .doesNotContain("key-secret-789")
                        .doesNotContain("TOP-SECRET");
            }
        }
    }

    // --- the parameters ------------------------------------------------------------------------------

    @Test
    void credentialsAndEndpointsAreNeverCallInputInTheConnectorOrTheDelegate() {
        for (String name : new String[] {
            "token",
            "Token",
            "password",
            "username",
            "secret",
            "url",
            "Authorization",
            "headers",
            "apiKey",
            "api_key",
            "endpointUrl",
            "bearer",
            "clientSecret"
        }) {
            for (boolean strict : new boolean[] {true, false}) {
                Map<String, Object> parameters = call("{ ping }");
                parameters.put(name, "hunter2-value");
                assertThatThrownBy(() -> client().execute(parameters, strict))
                        .isInstanceOf(GraphqlException.class)
                        .hasMessageContaining("parameter '" + name + "' is not accepted")
                        .hasMessageContaining("configuration")
                        .hasMessageNotContaining("hunter2-value");
            }
        }
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void theConnectorRejectsUnknownParametersTheDelegateIgnoresThem() {
        stubAnswer(200, "{\"data\":{}}");
        Map<String, Object> parameters = call("{ ping }");
        parameters.put("pointer", "/x");

        assertThatThrownBy(() -> client().execute(parameters, true))
                .hasMessageContaining("unknown parameter 'pointer'")
                .hasMessageContaining(
                        "bpmnErrorOn, endpoint, mappings, operationName, query, resultPointer, variables");
        assertThat(client().execute(parameters, false).get("status")).isEqualTo(200);
    }

    @Test
    void queryAndOperationNameAreValidatedBeforeTheCall() {
        assertThatThrownBy(() -> client().execute(Map.of(), true))
                .hasMessageContaining("parameter 'query' is required");
        assertThatThrownBy(() -> client().execute(call("  "), true))
                .hasMessageContaining("parameter 'query' is required");
        Map<String, Object> notText = new LinkedHashMap<>();
        notText.put("query", Map.of("a", "b"));
        assertThatThrownBy(() -> client().execute(notText, true))
                .hasMessageContaining("parameter 'query' must be text, was");
        for (String name : new String[] {"a b", "1abc", "a-b", "a\"b", "x".repeat(129)}) {
            Map<String, Object> parameters = call("{ ping }");
            parameters.put("operationName", name);
            assertThatThrownBy(() -> client().execute(parameters, true))
                    .hasMessageContaining("'operationName' is not a GraphQL name");
        }
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }
}
