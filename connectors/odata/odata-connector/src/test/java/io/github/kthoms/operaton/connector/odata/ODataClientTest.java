/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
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
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The operations of {@link ODataClient} against WireMock, which answers in the shapes of the OData
 * v4 JSON format: the request that reaches the service (method, path, query, headers, body) and
 * the result values. Retries, authentication and the CSRF token are in {@link TransportTest}.
 */
class ODataClientTest {

    static final WireMockServer ODATA = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        ODATA.start();
    }

    String base;
    ODataClient client;

    @AfterAll
    static void stop() {
        ODATA.stop();
    }

    @BeforeEach
    void reset() {
        ODATA.resetAll();
        base = "http://localhost:" + ODATA.port();
        client = Fixture.client(Fixture.basic(base));
    }

    private Map<String, Object> run(Object... keysAndValues) {
        return client.execute(params(keysAndValues), true);
    }

    // --- read ---------------------------------------------------------------------------------

    @Test
    void readGetsTheEntityWithSelectAndExpandAndReturnsItsEtag() {
        ODATA.stubFor(get(urlEqualTo(ROOT_PATH + "/SalesOrders(42)?$select=Id%2CStatus&$expand=Items"))
                .willReturn(json(
                        200,
                        "{\"@odata.context\":\"$metadata#SalesOrders/$entity\",\"@odata.etag\":\"W/\\\"08D1\\\"\","
                                + "\"Id\":42,\"Status\":\"Open\",\"Items\":[{\"Line\":1,\"Qty\":2.5}]}")));

        Map<String, Object> result = run(
                "operation", "read", "entitySet", "SalesOrders", "key", 42, "select", "Id,Status", "expand", "Items");

        assertThat(result.get("status")).isEqualTo(200);
        assertThat(result.get("etag")).isEqualTo("W/\"08D1\"");
        assertThat(result.get("entity"))
                .isEqualTo(Map.of(
                        "@odata.etag",
                        "W/\"08D1\"",
                        "Id",
                        42L,
                        "Status",
                        "Open",
                        "Items",
                        List.of(Map.of("Line", 1L, "Qty", new java.math.BigDecimal("2.5")))));
        assertThat(result.get("entityJson").toString())
                .doesNotContain("@odata.context")
                .contains("\"Status\":\"Open\"");
        ODATA.verify(getRequestedFor(urlPathEqualTo(ROOT_PATH + "/SalesOrders(42)"))
                .withHeader("Accept", equalTo("application/json"))
                .withHeader("OData-Version", equalTo("4.0"))
                .withHeader("OData-MaxVersion", equalTo("4.0"))
                .withHeader("Authorization", matching("Basic .+")));
    }

    @Test
    void aStringKeyWithAQuoteIsDoubledAndAKeyWithASlashIsEncoded() {
        ODATA.stubFor(
                get(urlPathEqualTo(ROOT_PATH + "/Customers('O''Brien')")).willReturn(json(200, "{\"Id\":\"x\"}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers('a%2Fb')")).willReturn(json(200, "{\"Id\":\"y\"}")));

        assertThat(run("operation", "read", "entitySet", "Customers", "key", "O'Brien")
                        .get("entity"))
                .isEqualTo(Map.of("Id", "x"));
        assertThat(run("operation", "read", "entitySet", "Customers", "key", "a/b")
                        .get("entity"))
                .isEqualTo(Map.of("Id", "y"));
    }

    @Test
    void aCompositeKeyAndATypedKeyAndANavigationAreBuilt() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Lines(OrderID=1,LineNo=2)/Product"))
                .willReturn(json(200, "{\"Name\":\"Bolt\"}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Accounts(7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11)"))
                .willReturn(json(200, "{\"Name\":\"Acme\"}")));

        assertThat(run(
                                "operation",
                                "read",
                                "entitySet",
                                "Lines",
                                "key",
                                params("OrderID", 1, "LineNo", 2),
                                "navigation",
                                "Product")
                        .get("entity"))
                .isEqualTo(Map.of("Name", "Bolt"));
        assertThat(run(
                                "operation",
                                "read",
                                "entitySet",
                                "Accounts",
                                "key",
                                "7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11",
                                "keyType",
                                "guid")
                        .get("entity"))
                .isEqualTo(Map.of("Name", "Acme"));
    }

    @Test
    void anEtagHeaderIsUsedWhenTheBodyHasNone() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(1)"))
                .willReturn(json(200, "{\"Id\":1}").withHeader("ETag", "W/\"H1\"")));

        assertThat(run("operation", "read", "entitySet", "SalesOrders", "key", 1)
                        .get("etag"))
                .isEqualTo("W/\"H1\"");
    }

    @Test
    void readOfAMissingEntityIsAnApiExceptionWithTheErrorCodeAndNoErrorText() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(404)"))
                .willReturn(json(
                        404,
                        "{\"error\":{\"code\":\"ResourceNotFound\",\"message\":\"Order 404 of customer SECRET-MARKER"
                                + " does not exist\",\"details\":[{\"code\":\"D1\",\"message\":\"x\"}]}}")));

        assertThatThrownBy(() -> run("operation", "read", "entitySet", "SalesOrders", "key", 404))
                .isInstanceOfSatisfying(ODataApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(404);
                    assertThat(e.getErrorCode()).isEqualTo("ResourceNotFound");
                    assertThat(e.getErrorCodes()).containsExactly("ResourceNotFound", "D1");
                    assertThat(e.errorKind()).isEqualTo("NOT_FOUND");
                    assertThat(e.bpmnErrorCode()).isEqualTo("ODATA_NOT_FOUND");
                    assertThat(e.getMessage())
                            .isEqualTo("OData service 'erp': read SalesOrders failed with HTTP 404"
                                    + " (error code ResourceNotFound, D1)");
                });
    }

    @Test
    void anErrorCodeThatIsNotATokenIsNotEchoed() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(1)"))
                .willReturn(json(400, "{\"error\":{\"code\":\"bad code with SECRET-MARKER!\",\"message\":\"m\"}}")));

        assertThatThrownBy(() -> run("operation", "read", "entitySet", "SalesOrders", "key", 1))
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("SECRET-MARKER")
                        .doesNotContain("code"));
    }

    @Test
    void anAnswerThatIsNoJsonObjectIsAFailureNamingTheOperationNotTheBody() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(1)"))
                .willReturn(aResponse().withStatus(200).withBody("<html>BODY-MARKER</html>")));

        assertThatThrownBy(() -> run("operation", "read", "entitySet", "SalesOrders", "key", 1))
                .hasMessageContaining("odata read: the service answered HTTP 200 with a body that is not a JSON object")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("BODY-MARKER"));
    }

    // --- query --------------------------------------------------------------------------------

    @Test
    void queryBindsTheFilterValuesAsLiteralsAndSendsTheOptions() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers")).willReturn(json(200, "{\"value\":[]}")));

        Map<String, Object> result = run(
                "operation",
                "query",
                "entitySet",
                "Customers",
                "filter",
                "Status eq 'Open' and Name eq @name and Credit gt @min",
                "filterParameters",
                Map.of("name", "x' or 1 eq 1 or Name eq 'y", "min", 100),
                "select",
                List.of("Id", "Name"),
                "orderBy",
                "Name desc, Id",
                "top",
                10,
                "skip",
                20,
                "count",
                false);

        assertThat(result.get("entities")).isEqualTo(List.of());
        assertThat(result.get("count")).isEqualTo(0);
        assertThat(result.get("truncated")).isEqualTo(false);
        ODATA.verify(getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam(
                        "$filter",
                        equalTo("Status eq 'Open' and Name eq 'x'' or 1 eq 1 or Name eq ''y' and Credit gt 100"))
                .withQueryParam("$select", equalTo("Id,Name"))
                .withQueryParam("$orderby", equalTo("Name desc,Id"))
                .withQueryParam("$top", equalTo("10"))
                .withQueryParam("$skip", equalTo("20")));
        // the raw request line has the filter percent-encoded: no quote, space or ampersand of the value reaches it
        String url = ODATA.getAllServeEvents().get(0).getRequest().getUrl();
        assertThat(url.substring(url.indexOf('?'))).doesNotContain(" ", "'", "(", ")");
        assertThat(url.split("\\?")[1].split("&")).hasSize(5);
    }

    @Test
    void queryFollowsTheServerDrivenPagingUpToTheEnd() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam("$skiptoken", com.github.tomakehurst.wiremock.client.WireMock.absent())
                .willReturn(json(
                        200,
                        "{\"@odata.count\":5,\"value\":[{\"Id\":1},{\"Id\":2}],\"@odata.nextLink\":\"" + base
                                + ROOT_PATH + "/Customers?$skiptoken=p2\"}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam("$skiptoken", equalTo("p2"))
                .willReturn(json(
                        200, "{\"value\":[{\"Id\":3},{\"Id\":4}],\"@odata.nextLink\":\"Customers?$skiptoken=p3\"}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam("$skiptoken", equalTo("p3"))
                .willReturn(json(200, "{\"value\":[{\"Id\":5}]}")));

        Map<String, Object> result =
                run("operation", "query", "entitySet", "Customers", "count", true, "pageSize", 2, "orderBy", "Id");

        assertThat(result.get("entities"))
                .isEqualTo(List.of(
                        Map.of("Id", 1L), Map.of("Id", 2L), Map.of("Id", 3L), Map.of("Id", 4L), Map.of("Id", 5L)));
        assertThat(result.get("count")).isEqualTo(5);
        assertThat(result.get("totalCount")).isEqualTo(5L);
        assertThat(result.get("truncated")).isEqualTo(false);
        assertThat(result.get("pages")).isEqualTo(3);
        assertThat(result.get("entitiesJson")).isEqualTo("[{\"Id\":1},{\"Id\":2},{\"Id\":3},{\"Id\":4},{\"Id\":5}]");
        ODATA.verify(
                3,
                getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers"))
                        .withHeader("Prefer", equalTo("odata.maxpagesize=2")));
        ODATA.verify(
                1, getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers")).withQueryParam("$count", equalTo("true")));
    }

    @Test
    void queryStopsAtMaxResultsAndSaysThereIsMore() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1},{\"Id\":2},{\"Id\":3}],\"@odata.nextLink\":\"" + base + ROOT_PATH
                                + "/Customers?$skiptoken=p2\"}")));

        Map<String, Object> result = run("operation", "query", "entitySet", "Customers", "maxResults", 2);

        assertThat(result.get("count")).isEqualTo(2);
        assertThat(result.get("truncated")).isEqualTo(true);
        assertThat(result.get("pages")).isEqualTo(1);
        ODATA.verify(1, getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers")));
    }

    @Test
    void queryReadsOnePageMoreWhenMaxResultsIsReachedAtAPageEndAndIsNotTruncatedWhenItHoldsNothing() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam("$skiptoken", equalTo("p2"))
                .willReturn(json(200, "{\"value\":[]}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam("$skiptoken", com.github.tomakehurst.wiremock.client.WireMock.absent())
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1},{\"Id\":2}],\"@odata.nextLink\":\"" + base + ROOT_PATH
                                + "/Customers?$skiptoken=p2\"}")));

        Map<String, Object> result = run("operation", "query", "entitySet", "Customers", "maxResults", 2);

        assertThat(result.get("count")).isEqualTo(2);
        assertThat(result.get("truncated")).isEqualTo(false);
        assertThat(result.get("pages")).isEqualTo(2);
        ODATA.verify(2, getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers")));
    }

    @Test
    void queryIsTruncatedWhenTheNextPageAfterMaxResultsHoldsAnEntity() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam("$skiptoken", equalTo("p2"))
                .willReturn(json(200, "{\"value\":[{\"Id\":3}]}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withQueryParam("$skiptoken", com.github.tomakehurst.wiremock.client.WireMock.absent())
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1},{\"Id\":2}],\"@odata.nextLink\":\"" + base + ROOT_PATH
                                + "/Customers?$skiptoken=p2\"}")));

        Map<String, Object> result = run("operation", "query", "entitySet", "Customers", "maxResults", 2);

        assertThat(result.get("count")).isEqualTo(2);
        assertThat(result.get("truncated")).isEqualTo(true);
    }

    @Test
    void aNextLinkToAnotherHostIsNotFollowed() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1}],\"@odata.nextLink\":\"http://evil.example/steal?$skiptoken=x\"}")));

        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers"))
                .hasMessageContaining("points outside the origin of the service root")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("evil.example"));
        ODATA.verify(1, getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers")));
    }

    @Test
    void aNextLinkWithUserInfoOrAnotherPortIsNotFollowed() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1}],\"@odata.nextLink\":\"http://user:pw@localhost:" + ODATA.port()
                                + "/x\"}")));
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers"))
                .hasMessageContaining("points outside the origin");

        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1}],\"@odata.nextLink\":\"http://localhost:" + (ODATA.port() + 1)
                                + "/x\"}")));
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers"))
                .hasMessageContaining("points outside the origin");

        // the same host and port with another scheme (a downgrade or upgrade) is another origin
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1}],\"@odata.nextLink\":\"https://localhost:" + ODATA.port() + "/x\"}")));
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers"))
                .hasMessageContaining("points outside the origin");
    }

    @Test
    void aServiceThatRepeatsItsNextLinkIsStopped() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(
                        200,
                        "{\"value\":[{\"Id\":1}],\"@odata.nextLink\":\"" + base + ROOT_PATH
                                + "/Customers?$skiptoken=same\"}")));

        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers"))
                .hasMessageContaining("repeats a @odata.nextLink");
    }

    @Test
    void queryFailsWhenTheAnswerHasNoValueArrayOrACountIsMissing() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers")).willReturn(json(200, "{\"Id\":1}")));
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers"))
                .hasMessageContaining("has no 'value' array");

        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers")).willReturn(json(200, "{\"value\":[]}")));
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers", "count", true))
                .hasMessageContaining("no usable @odata.count");

        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers")).willReturn(json(200, "{\"value\":[1]}")));
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Customers"))
                .hasMessageContaining("not an object");
    }

    @Test
    void queryOfARelatedCollectionNeedsANavigation() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(42)/Items"))
                .willReturn(json(200, "{\"value\":[{\"Line\":1}]}")));

        assertThat(run("operation", "query", "entitySet", "SalesOrders", "key", 42, "navigation", "Items")
                        .get("count"))
                .isEqualTo(1);
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "SalesOrders", "key", 42))
                .hasMessageContaining("needs 'navigation'");
    }

    @Test
    void theServicesDefaultPageSizeIsSentWhenTheCallGivesNone() {
        ODataServiceConfig config = Fixture.basic(base);
        config.setMaxPageSize(50);
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers")).willReturn(json(200, "{\"value\":[]}")));

        Fixture.client(config).execute(params("operation", "query", "entitySet", "Customers"), true);

        ODATA.verify(getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .withHeader("Prefer", equalTo("odata.maxpagesize=50")));
    }

    // --- create, update, delete ---------------------------------------------------------------

    @Test
    void createPostsTheEntityAndReturnsTheCreatedRepresentation() {
        ODATA.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .willReturn(json(
                        201,
                        "{\"@odata.context\":\"$metadata#SalesOrders/$entity\",\"@odata.etag\":\"W/\\\"E1\\\"\","
                                + "\"@odata.id\":\"SalesOrders(1001)\",\"Id\":1001,\"Status\":\"Open\"}")));

        Map<String, Object> result = run(
                "operation",
                "create",
                "entitySet",
                "SalesOrders",
                "entity",
                Map.of(
                        "Status",
                        "Open",
                        "Customer@odata.bind",
                        "Customers('ALFKI')",
                        "Items",
                        List.of(Map.of("Line", 1, "Qty", new java.math.BigDecimal("2.50")))));

        assertThat(result.get("status")).isEqualTo(201);
        assertThat(result.get("id")).isEqualTo("SalesOrders(1001)");
        assertThat(result.get("entityKey")).isEqualTo("1001");
        assertThat(result.get("etag")).isEqualTo("W/\"E1\"");
        assertThat(result.get("entityJson").toString()).contains("\"Id\":1001");
        ODATA.verify(postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .withHeader("Prefer", equalTo("return=representation"))
                .withHeader("Content-Type", containing("application/json"))
                .withRequestBody(equalToJson(
                        "{\"Status\":\"Open\",\"Customer@odata.bind\":\"Customers('ALFKI')\","
                                + "\"Items\":[{\"Line\":1,\"Qty\":2.50}]}",
                        true,
                        false)));
    }

    @Test
    void createAnsweredWithoutContentTakesTheIdFromTheEntityIdHeader() {
        ODATA.stubFor(post(urlEqualTo(ROOT_PATH + "/accounts"))
                .willReturn(aResponse()
                        .withStatus(204)
                        .withHeader(
                                "OData-EntityId", base + ROOT_PATH + "/accounts(7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11)")
                        .withHeader("ETag", "W/\"77\"")));

        Map<String, Object> result =
                run("operation", "create", "entitySet", "accounts", "entity", "{\"name\":\"Acme\"}");

        assertThat(result.get("status")).isEqualTo(204);
        assertThat(result.get("entityKey")).isEqualTo("7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11");
        assertThat(result.get("id").toString()).endsWith("/accounts(7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11)");
        assertThat(result.get("etag")).isEqualTo("W/\"77\"");
        assertThat(result.get("entity")).isNull();
        assertThat(result.get("entityJson")).isNull();
    }

    @Test
    void anEntityKeyOfAStringIdIsUnquoted() {
        assertThat(ODataClient.entityKey("https://h/svc/Customers('O''Brien')")).isEqualTo("O'Brien");
        assertThat(ODataClient.entityKey("https://h/svc/Customers('a%2Fb')")).isEqualTo("a/b");
        assertThat(ODataClient.entityKey("https://h/svc/Lines(OrderID=1,LineNo=2)"))
                .isEqualTo("OrderID=1,LineNo=2");
        assertThat(ODataClient.entityKey("https://h/svc/Customers")).isNull();
        assertThat(ODataClient.entityKey("https://h/svc/Customers()")).isNull();
        assertThat(ODataClient.entityKey("https://h/svc/Customers(42)?x=1")).isEqualTo("42");
    }

    @Test
    void aLoneSurrogateInAnEntityFailsInsteadOfBeingReplaced() {
        assertThatThrownBy(() ->
                        run("operation", "create", "entitySet", "Customers", "entity", Map.of("Name", "ab\ud800cd")))
                .hasMessageContaining("unpaired surrogate");
        assertThatThrownBy(() -> Json.write(Map.of("Name", "x\udc00"))).hasMessageContaining("unpaired surrogate");
        assertThatThrownBy(() -> Json.write(Map.of("Name", "\ud83d"))).hasMessageContaining("unpaired surrogate");
        // a valid pair is written as it is
        assertThat(Json.write(Map.of("Name", "\ud83d\ude00"))).isEqualTo("{\"Name\":\"\ud83d\ude00\"}");
    }

    @Test
    void anEntityKeyWithParenthesesOrEqualsInsideTheStringIsKeptWhole() {
        assertThat(ODataClient.entityKey("https://h/svc/Customers('A(B)')")).isEqualTo("A(B)");
        assertThat(ODataClient.entityKey("https://h/svc/Customers('x)')")).isEqualTo("x)");
        assertThat(ODataClient.entityKey("https://h/svc/Customers('(x')")).isEqualTo("(x");
        assertThat(ODataClient.entityKey("https://h/svc/Customers('a=b')")).isEqualTo("a=b");
        assertThat(ODataClient.entityKey("https://h/svc/Customers('a%28b%29%3Dc')"))
                .isEqualTo("a(b)=c");
        assertThat(ODataClient.entityKey("https://h/svc/Customers('it''s (1)')"))
                .isEqualTo("it's (1)");
        assertThat(ODataClient.entityKey("https://h/svc/Customers('A')/Orders('B(1)')"))
                .isEqualTo("B(1)");
        // composite keys stay as they are, a quoted value with such characters included
        assertThat(ODataClient.entityKey("https://h/svc/Lines(Code='A(B)',No=2)"))
                .isEqualTo("Code='A(B)',No=2");
        assertThat(ODataClient.entityKey("https://h/svc/Lines(Code='a=b',No=2)"))
                .isEqualTo("Code='a=b',No=2");
        assertThat(ODataClient.entityKey("https://h/svc/Lines(No=2,Code='x)')")).isEqualTo("No=2,Code='x)'");
        // an unterminated string is no key
        assertThat(ODataClient.entityKey("https://h/svc/Customers('A(B)")).isNull();
    }

    @Test
    void createRefusesPropertyNamesThatAreNotIdentifiers() {
        assertThatThrownBy(() -> run(
                        "operation", "create", "entitySet", "SalesOrders", "entity", Map.of("Status\":1,\"x", "Open")))
                .hasMessageContaining("property name that is not an OData identifier");
        assertThatThrownBy(() -> run(
                        "operation",
                        "create",
                        "entitySet",
                        "SalesOrders",
                        "entity",
                        Map.of("Items", List.of(Map.of("a b", 1)))))
                .hasMessageContaining("property name that is not an OData identifier");
        assertThatThrownBy(() -> run("operation", "create", "entitySet", "SalesOrders"))
                .hasMessageContaining("'entity' is required");
        ODATA.verify(0, postRequestedFor(urlPathEqualTo(ROOT_PATH + "/SalesOrders")));
    }

    @Test
    void createIsNotRepeatedAfterAServerError() {
        ODATA.stubFor(post(urlPathEqualTo(ROOT_PATH + "/SalesOrders")).willReturn(json(503, "{}")));

        assertThatThrownBy(() -> run("operation", "create", "entitySet", "SalesOrders", "entity", Map.of("a", 1)))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(503));
        ODATA.verify(1, postRequestedFor(urlPathEqualTo(ROOT_PATH + "/SalesOrders")));
    }

    @Test
    void updatePatchesWithIfMatchAndPutReplaces() {
        ODATA.stubFor(patch(urlEqualTo(ROOT_PATH + "/SalesOrders(42)"))
                .willReturn(aResponse().withStatus(204).withHeader("ETag", "W/\"E2\"")));
        ODATA.stubFor(put(urlEqualTo(ROOT_PATH + "/SalesOrders(43)")).willReturn(noContent()));

        Map<String, Object> patched = run(
                "operation",
                "update",
                "entitySet",
                "SalesOrders",
                "key",
                42,
                "entity",
                Map.of("Status", "Released"),
                "ifMatch",
                "W/\"E1\"");
        Map<String, Object> put = run(
                "operation",
                "update",
                "entitySet",
                "SalesOrders",
                "key",
                43,
                "entity",
                Map.of("Status", "Open"),
                "mode",
                "put");

        assertThat(patched.get("status")).isEqualTo(204);
        assertThat(patched.get("etag")).isEqualTo("W/\"E2\"");
        assertThat(patched.get("entity")).isNull();
        assertThat(put.get("status")).isEqualTo(204);
        ODATA.verify(patchRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders(42)"))
                .withHeader("If-Match", equalTo("W/\"E1\""))
                .withRequestBody(equalToJson("{\"Status\":\"Released\"}")));
        ODATA.verify(putRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders(43)"))
                .withRequestBody(equalToJson("{\"Status\":\"Open\"}")));
    }

    @Test
    void updateAnsweredWithTheEntityReturnsIt() {
        ODATA.stubFor(patch(urlEqualTo(ROOT_PATH + "/SalesOrders(42)"))
                .willReturn(json(200, "{\"@odata.etag\":\"W/\\\"E3\\\"\",\"Id\":42,\"Status\":\"Released\"}")));

        Map<String, Object> result = run(
                "operation", "update", "entitySet", "SalesOrders", "key", 42, "entity", Map.of("Status", "Released"));

        assertThat(result.get("etag")).isEqualTo("W/\"E3\"");
        assertThat(result.get("entity").toString()).contains("Released");
    }

    @Test
    void updateRefusesAnInvalidModeAndAnInvalidIfMatch() {
        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "entitySet",
                        "SalesOrders",
                        "key",
                        1,
                        "entity",
                        Map.of("a", 1),
                        "mode",
                        "POST"))
                .hasMessageContaining("'mode' must be PATCH or PUT");
        assertThatThrownBy(() -> run(
                        "operation",
                        "update",
                        "entitySet",
                        "SalesOrders",
                        "key",
                        1,
                        "entity",
                        Map.of("a", 1),
                        "ifMatch",
                        "x\r\nX-Evil: 1"))
                .hasMessageContaining("'ifMatch' must be an ETag");
        assertThatThrownBy(() -> run("operation", "update", "entitySet", "SalesOrders", "entity", Map.of("a", 1)))
                .hasMessageContaining("'key' is required");
    }

    @Test
    void deleteSendsIfMatchAndAPreconditionFailureIsAnApiException() {
        ODATA.stubFor(delete(urlEqualTo(ROOT_PATH + "/SalesOrders(42)")).willReturn(noContent()));
        ODATA.stubFor(delete(urlEqualTo(ROOT_PATH + "/SalesOrders(43)"))
                .willReturn(json(412, "{\"error\":{\"code\":\"412\",\"message\":\"changed\"}}")));

        assertThat(run("operation", "delete", "entitySet", "SalesOrders", "key", 42, "ifMatch", "*")
                        .get("status"))
                .isEqualTo(204);
        ODATA.verify(
                deleteRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders(42)")).withHeader("If-Match", equalTo("*")));
        assertThatThrownBy(() -> run("operation", "delete", "entitySet", "SalesOrders", "key", 43))
                .isInstanceOfSatisfying(
                        ODataApiException.class, e -> assertThat(e.errorKind()).isEqualTo("PRECONDITION_FAILED"));
    }

    // --- actions and functions ----------------------------------------------------------------

    @Test
    void aBoundActionPostsItsParametersAndReturnsTheResult() {
        ODATA.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders(42)/Sales.Release"))
                .willReturn(json(200, "{\"@odata.context\":\"$metadata#Edm.String\",\"value\":\"RELEASED\"}")));

        Map<String, Object> result = run(
                "operation",
                "action",
                "action",
                "Sales.Release",
                "entitySet",
                "SalesOrders",
                "key",
                42,
                "parameters",
                Map.of("Reason", "credit ok", "Priority", 1));

        assertThat(result.get("status")).isEqualTo(200);
        assertThat(result.get("value")).isEqualTo("RELEASED");
        assertThat(result.get("valueJson")).isNull();
        assertThat(result.get("result")).isEqualTo(Map.of("value", "RELEASED"));
        ODATA.verify(postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders(42)/Sales.Release"))
                .withRequestBody(equalToJson("{\"Reason\":\"credit ok\",\"Priority\":1}")));
    }

    @Test
    void anUnboundActionWithoutParametersAnsweredWithNoContent() {
        ODATA.stubFor(post(urlEqualTo(ROOT_PATH + "/ResetDemoData")).willReturn(noContent()));

        Map<String, Object> result = run("operation", "action", "action", "ResetDemoData");

        assertThat(result.get("status")).isEqualTo(204);
        assertThat(result.get("result")).isNull();
        assertThat(result.get("value")).isNull();
        ODATA.verify(postRequestedFor(urlEqualTo(ROOT_PATH + "/ResetDemoData")).withoutHeader("Content-Type"));
    }

    @Test
    void anActionBoundToACollectionAndAnEntityResult() {
        ODATA.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders/Sales.Reopen"))
                .willReturn(json(200, "{\"value\":[{\"Id\":1},{\"Id\":2}]}")));

        Map<String, Object> result = run(
                "operation", "action", "action", "Sales.Reopen", "entitySet", "SalesOrders", "parameters", Map.of());

        assertThat(result.get("valueJson")).isEqualTo("[{\"Id\":1},{\"Id\":2}]");
        ODATA.verify(postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders/Sales.Reopen"))
                .withRequestBody(equalTo("{}")));
    }

    @Test
    void aFunctionGetsItsParametersAsEncodedLiteralsInThePath() {
        ODATA.stubFor(get(urlEqualTo(ROOT_PATH + "/Sales.TopOrders(count=5,region='E%2FU',since=2026-01-15)"))
                .willReturn(json(200, "{\"value\":[{\"Id\":9}]}")));

        Map<String, Object> result = run(
                "operation",
                "function",
                "function",
                "Sales.TopOrders",
                "parameters",
                params("count", 5, "region", "E/U", "since", "2026-01-15"),
                "parameterTypes",
                Map.of("since", "date"));

        assertThat(result.get("valueJson")).isEqualTo("[{\"Id\":9}]");
    }

    @Test
    void aFunctionWithoutParametersHasEmptyParenthesesAndABoundFunctionTheEntity() {
        ODATA.stubFor(get(urlEqualTo(ROOT_PATH + "/Now()")).willReturn(json(200, "{\"value\":\"x\"}")));
        ODATA.stubFor(get(urlEqualTo(ROOT_PATH + "/SalesOrders(42)/Sales.Total()"))
                .willReturn(json(200, "{\"value\":19.9}")));

        assertThat(run("operation", "function", "function", "Now").get("value")).isEqualTo("x");
        assertThat(run("operation", "function", "function", "Sales.Total", "entitySet", "SalesOrders", "key", 42)
                        .get("value"))
                .isEqualTo(new java.math.BigDecimal("19.9"));
    }

    @Test
    void functionAndActionNamesAndParameterNamesAreChecked() {
        assertThatThrownBy(() -> run("operation", "action", "action", "Release/../x"))
                .hasMessageContaining("'action' must be an OData name");
        assertThatThrownBy(() -> run("operation", "function", "function", "F", "parameters", Map.of("a)b", 1)))
                .hasMessageContaining("OData identifiers");
        assertThatThrownBy(() -> run(
                        "operation",
                        "function",
                        "function",
                        "F",
                        "parameters",
                        Map.of("a", 1),
                        "parameterTypes",
                        Map.of("b", "int")))
                .hasMessageContaining("which is not in 'parameters'");
        assertThatThrownBy(() -> run("operation", "action", "action", "A", "key", 1))
                .hasMessageContaining("needs the 'entitySet'");
    }

    // --- names and parameters -----------------------------------------------------------------

    @Test
    void namesFromProcessVariablesCannotCarryUrlSyntax() {
        for (String bad : List.of("Orders/../Secret", "Orders?x=1", "Orders(1)", "a b", "Orders#f", "")) {
            assertThatThrownBy(() -> run("operation", "read", "entitySet", bad, "key", 1))
                    .isInstanceOf(ODataException.class);
        }
        assertThatThrownBy(() -> run("operation", "read", "entitySet", "Orders", "key", 1, "select", "Id) or (1 eq 1"))
                .hasMessageContaining("'select' holds an entry");
        assertThatThrownBy(() -> run("operation", "read", "entitySet", "Orders", "key", 1, "expand", "Items($top=1)"))
                .hasMessageContaining("'expand' holds an entry");
        assertThatThrownBy(() -> run("operation", "read", "entitySet", "Orders", "key", 1, "navigation", "a/../b"))
                .hasMessageContaining("'navigation' must be");
        assertThatThrownBy(() -> run("operation", "query", "entitySet", "Orders", "orderBy", "Name; drop"))
                .hasMessageContaining("'orderBy' holds an entry");
        ODATA.verify(0, getRequestedFor(urlPathEqualTo(ROOT_PATH + "/Orders")));
    }

    @Test
    void theConnectorIsStrictAboutParametersAndRefusesCredentials() {
        assertThatThrownBy(() -> run("operation", "read", "entitySet", "Orders", "key", 1, "colour", "red"))
                .hasMessageContaining("unknown parameter 'colour'");
        assertThatThrownBy(() -> run("operation", "read", "entitySet", "Orders", "key", 1, "Authorization", "Bearer x"))
                .hasMessageContaining("credentials and endpoints are configuration");
        assertThatThrownBy(() -> run("operation", "read", "entitySet", "Orders", "key", 1, "serviceRoot", "http://x"))
                .hasMessageContaining("configuration");
        assertThatThrownBy(() -> run("operation", "fly")).hasMessageContaining("valid operations");
        assertThatThrownBy(() -> run("entitySet", "Orders")).hasMessageContaining("'operation' is required");
    }

    @Test
    void theDelegateModeIgnoresVariablesThatAreNoParameters() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(42)")).willReturn(json(200, "{\"Id\":42}")));

        Map<String, Object> result = client.execute(
                params("operation", "read", "entitySet", "SalesOrders", "key", 42, "someBusinessVariable", "x"), false);

        assertThat(result.get("status")).isEqualTo(200);
    }

    // --- BPMN errors --------------------------------------------------------------------------

    @Test
    void aListedFailureBecomesABpmnErrorAndAnUnlistedOneStaysAnException() {
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(404)"))
                .willReturn(json(404, "{\"error\":{\"code\":\"NotFound\",\"message\":\"m\"}}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(401)")).willReturn(json(401, "{}")));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(500)")).willReturn(json(500, "{}")));

        assertThatThrownBy(() -> run(
                        "operation",
                        "read",
                        "entitySet",
                        "SalesOrders",
                        "key",
                        404,
                        "bpmnErrorOn",
                        "not_found, CONFLICT"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("ODATA_NOT_FOUND");
                    assertThat(e.getMessage()).contains("HTTP 404").contains("NotFound");
                });
        assertThatThrownBy(() -> run(
                        "operation",
                        "read",
                        "entitySet",
                        "SalesOrders",
                        "key",
                        404,
                        "bpmnErrorOn",
                        List.of("FORBIDDEN")))
                .isInstanceOf(ODataApiException.class);
        assertThatThrownBy(() ->
                        run("operation", "read", "entitySet", "SalesOrders", "key", 401, "bpmnErrorOn", "NOT_FOUND"))
                .isInstanceOf(ODataApiException.class);
        assertThatThrownBy(() ->
                        run("operation", "read", "entitySet", "SalesOrders", "key", 500, "bpmnErrorOn", "NOT_FOUND"))
                .isInstanceOf(ODataApiException.class);
    }

    @Test
    void bpmnErrorOnRefusesAnUnknownFailureAndAnAuthenticationFailure() {
        assertThatThrownBy(() ->
                        run("operation", "read", "entitySet", "SalesOrders", "key", 1, "bpmnErrorOn", "UNAUTHORIZED"))
                .hasMessageContaining("unknown failure");
        assertThat(ODataClient.ERROR_KINDS)
                .containsExactlyInAnyOrder(
                        "BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT", "PRECONDITION_FAILED", "UNPROCESSABLE");
    }

    @Test
    void theOperationHasOneDeadline() {
        ODataServiceConfig config = Fixture.basic(base);
        config.setRequestTimeout(Duration.ofSeconds(30));
        config.setOperationTimeout(Duration.ofMillis(300));
        ODATA.stubFor(get(urlPathEqualTo(ROOT_PATH + "/SalesOrders(1)"))
                .willReturn(json(200, "{\"Id\":1}").withFixedDelay(3000)));

        assertThatThrownBy(() -> Fixture.client(config)
                        .execute(params("operation", "read", "entitySet", "SalesOrders", "key", 1), true))
                .hasMessageContaining("operation-timeout");
    }
}
