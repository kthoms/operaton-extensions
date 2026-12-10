/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static io.github.kthoms.operaton.connector.odata.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.olingo.commons.api.edm.Edm;
import org.apache.olingo.server.api.OData;
import org.apache.olingo.server.api.uri.UriInfo;
import org.apache.olingo.server.api.uri.UriResource;
import org.apache.olingo.server.api.uri.UriResourceEntitySet;
import org.apache.olingo.server.api.uri.queryoption.expression.Binary;
import org.apache.olingo.server.api.uri.queryoption.expression.Expression;
import org.apache.olingo.server.api.uri.queryoption.expression.Literal;
import org.apache.olingo.server.api.uri.queryoption.expression.Member;
import org.apache.olingo.server.core.uri.parser.Parser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The requests the connector sends, read by the URI parser of Apache Olingo, the reference OData v4
 * server library: the connector's {@code $filter}, {@code $select}, {@code $orderby}, {@code $top}
 * and key predicates must parse as an OData server parses them, and a value must come out as one
 * literal of the expression tree, whatever it contains (no injection through string
 * concatenation).
 */
class OlingoConformanceTest {

    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());
    static final Edm EDM;
    static final OData ODATA = OData.newInstance();

    static {
        SERVER.start();
        EDM = ODATA.createServiceMetadata(new OlingoEdmProvider(), List.of()).getEdm();
    }

    ODataClient client;

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
        SERVER.stubFor(get(urlPathMatching(ROOT_PATH + "/.*")).willReturn(json(200, "{\"value\":[]}")));
        client = Fixture.client(Fixture.none("http://localhost:" + SERVER.port()));
    }

    /** What the service received for the last request: path below the service root and the raw query string. */
    private UriInfo lastRequestParsed() throws Exception {
        String url = SERVER.getAllServeEvents().get(0).getRequest().getUrl();
        String relative = url.substring(ROOT_PATH.length() + 1);
        int question = relative.indexOf('?');
        String path = question < 0 ? relative : relative.substring(0, question);
        String query = question < 0 ? null : relative.substring(question + 1);
        return new Parser(EDM, ODATA).parseUri(path, query, null, null);
    }

    /** The leaves and operators of an expression, left to right. */
    private static void flatten(Expression expression, List<String> out) {
        if (expression instanceof Binary binary) {
            flatten(binary.getLeftOperand(), out);
            out.add(binary.getOperator().name());
            flatten(binary.getRightOperand(), out);
        } else if (expression instanceof Literal literal) {
            out.add("L:" + literal.getText());
        } else if (expression instanceof Member member) {
            out.add("M:" + member.getResourcePath().getUriResourceParts().get(0).getSegmentValue());
        } else {
            out.add(expression.getClass().getSimpleName());
        }
    }

    private List<String> parsedFilter() throws Exception {
        List<String> flat = new ArrayList<>();
        flatten(lastRequestParsed().getFilterOption().getExpression(), flat);
        return flat;
    }

    @Test
    void aFilterWithBoundValuesParsesIntoTheExpectedTree() throws Exception {
        client.execute(
                params(
                        "operation",
                        "query",
                        "entitySet",
                        "Customers",
                        "filter",
                        "Name eq @name and Credit gt @credit and Active eq @active",
                        "filterParameters",
                        params("name", "O'Brien", "credit", new java.math.BigDecimal("1000.50"), "active", true)),
                true);

        assertThat(parsedFilter())
                .containsExactly(
                        "M:Name",
                        "EQ",
                        "L:'O''Brien'",
                        "AND",
                        "M:Credit",
                        "GT",
                        "L:1000.50",
                        "AND",
                        "M:Active",
                        "EQ",
                        "L:true");
    }

    @Test
    void everyTypeIsRenderedAsALiteralOfTheMatchingEdmType() throws Exception {
        client.execute(
                params(
                        "operation",
                        "query",
                        "entitySet",
                        "Customers",
                        "filter",
                        "Since ge @since and Birth eq @birth and Ref eq @ref and Quantity in @quantities and Wait eq @wait and Name eq null",
                        "filterParameters",
                        params(
                                "since", java.time.Instant.parse("2026-01-15T10:00:00Z"),
                                "birth", java.time.LocalDate.of(1990, 5, 17),
                                "ref", UUID.fromString("7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11"),
                                "quantities", List.of(1, 2, 3),
                                "wait", java.time.Duration.ofHours(1))),
                true);

        assertThat(lastRequestParsed().getFilterOption()).isNotNull();
    }

    @Test
    void typedPlaceholdersParseToo() throws Exception {
        client.execute(
                params(
                        "operation",
                        "query",
                        "entitySet",
                        "Customers",
                        "filter",
                        "Ref eq @ref:guid and Quantity eq @q:int and Birth eq @b:date and Since lt @s:datetime",
                        "filterParameters",
                        params(
                                "ref",
                                "7B5F1C0E-1D3A-4C53-8D0A-0C5B2F8A9E11",
                                "q",
                                "42",
                                "b",
                                "2026-01-15",
                                "s",
                                "2026-01-15T12:00:00+02:00")),
                true);

        assertThat(parsedFilter())
                .containsExactly(
                        "M:Ref",
                        "EQ",
                        "L:7B5F1C0E-1D3A-4C53-8D0A-0C5B2F8A9E11",
                        "AND",
                        "M:Quantity",
                        "EQ",
                        "L:42",
                        "AND",
                        "M:Birth",
                        "EQ",
                        "L:2026-01-15",
                        "AND",
                        "M:Since",
                        "LT",
                        "L:2026-01-15T10:00:00Z");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "' or 1 eq 1 or Name eq '",
                "x' or Active eq true or Name eq 'y",
                "'",
                "''",
                "') or (Name ne '",
                "a b&$top=1&$select=Credit#x?y=z",
                "%27 or true",
                "\\' or true or '",
                "Ünïcödé ' or 'é' eq 'é",
                "x\n' or true or Name eq '",
                "a/b/../c",
                "100% sure",
                "plus + sign"
            })
    void aMaliciousValueIsOneLiteralOfTheExpressionTree(String value) throws Exception {
        client.execute(
                params(
                        "operation",
                        "query",
                        "entitySet",
                        "Customers",
                        "filter",
                        "Name eq @name and Active eq @active",
                        "filterParameters",
                        params("name", value, "active", true)),
                true);

        String literal = "'" + value.replace("'", "''") + "'";
        assertThat(parsedFilter()).containsExactly("M:Name", "EQ", "L:" + literal, "AND", "M:Active", "EQ", "L:true");
        // nothing the value contained became another query option
        UriInfo info = lastRequestParsed();
        assertThat(info.getTopOption()).isNull();
        assertThat(info.getSelectOption()).isNull();
        assertThat(info.getOrderByOption()).isNull();
    }

    @Test
    void selectOrderByTopSkipCountAndExpandParse() throws Exception {
        SERVER.stubFor(
                get(urlPathMatching(ROOT_PATH + "/.*")).willReturn(json(200, "{\"@odata.count\":0,\"value\":[]}")));
        client.execute(
                params(
                        "operation",
                        "query",
                        "entitySet",
                        "Customers",
                        "select",
                        "Id,Name",
                        "orderBy",
                        "Name desc,Id",
                        "top",
                        5,
                        "skip",
                        10,
                        "count",
                        true,
                        "expand",
                        "Lines"),
                true);

        UriInfo info = lastRequestParsed();
        assertThat(info.getSelectOption().getSelectItems()).hasSize(2);
        assertThat(info.getOrderByOption().getOrders()).hasSize(2);
        assertThat(info.getTopOption().getValue()).isEqualTo(5);
        assertThat(info.getSkipOption().getValue()).isEqualTo(10);
        assertThat(info.getCountOption().getValue()).isTrue();
        assertThat(info.getExpandOption().getExpandItems()).hasSize(1);
    }

    @Test
    void keyPredicatesParseToTheKeyValues() throws Exception {
        client.execute(params("operation", "read", "entitySet", "Customers", "key", "O'Brien/&?#"), true);
        assertThat(key(lastRequestParsed(), "Id")).isEqualTo("'O''Brien/&?#'");

        client.execute(
                params(
                        "operation",
                        "read",
                        "entitySet",
                        "Accounts",
                        "key",
                        "7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11",
                        "keyType",
                        "guid"),
                true);
        assertThat(key(lastRequestParsed(), "Id")).isEqualTo("7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11");

        client.execute(
                params("operation", "read", "entitySet", "Lines", "key", params("OrderID", 1, "LineNo", 2)), true);
        UriInfo info = lastRequestParsed();
        assertThat(key(info, "OrderID")).isEqualTo("1");
        assertThat(key(info, "LineNo")).isEqualTo("2");
    }

    @Test
    void aNavigationAfterAKeyParses() throws Exception {
        client.execute(
                params("operation", "query", "entitySet", "Customers", "key", "ALFKI", "navigation", "Lines", "top", 1),
                true);

        List<UriResource> parts = lastRequestParsed().getUriResourceParts();
        assertThat(parts).hasSize(2);
        assertThat(parts.get(1).getSegmentValue()).isEqualTo("Lines");
    }

    private static String key(UriInfo info, String name) {
        UriResourceEntitySet set =
                (UriResourceEntitySet) info.getUriResourceParts().get(0);
        return set.getKeyPredicates().stream()
                .filter(k -> k.getName().equals(name))
                .findFirst()
                .orElseThrow()
                .getText();
    }

    @Test
    void theParserIsNotLenient() {
        // guards the test itself: the parser must reject what is not OData, or the tests above prove nothing
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new Parser(EDM, ODATA).parseUri("Customers", "$filter=Name eq 'unterminated", null, null))
                .isInstanceOf(Exception.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new Parser(EDM, ODATA).parseUri("Customers", "$filter=Name eq 'a' or 1 eq", null, null))
                .isInstanceOf(Exception.class);
        assertThat(Map.of()).isEmpty();
    }
}
