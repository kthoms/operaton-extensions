/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The Sheets operations against WireMock. Request and response shapes: values.get
 * https://developers.google.com/sheets/api/reference/rest/v4/spreadsheets.values/get, append
 * https://developers.google.com/sheets/api/reference/rest/v4/spreadsheets.values/append (response
 * AppendValuesResponse), update
 * https://developers.google.com/sheets/api/reference/rest/v4/spreadsheets.values/update (response
 * UpdateValuesResponse); the sample rows are those of
 * https://developers.google.com/sheets/api/guides/values
 */
class SheetsOperationsTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static final String GUIDE_VALUES = """
            {"range":"Sheet1!A1:D5","majorDimension":"ROWS","values":[
              ["Item","Cost","Stocked","Ship Date"],
              ["Wheel","$20.50","4","3/1/2016"],
              ["Door","$15","2","3/15/2016"],
              ["Engine","$100","1"]]}""";

    private GoogleWorkspaceClient client;

    @BeforeEach
    void setUp() {
        Fixture.stubToken(wm);
        client = Fixture.client(wm.baseUrl());
    }

    @Test
    void readReturnsTheRowsAndRendersJson() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:D5"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(GUIDE_VALUES)));

        Map<String, Object> result = client.execute(
                Fixture.params("operation", "sheets.read", "spreadsheetId", "SHEET1", "range", "Sheet1!A1:D5"), true);

        assertThat(result).containsEntry("ok", true).containsEntry("operation", "sheets.read");
        assertThat(result)
                .containsEntry("range", "Sheet1!A1:D5")
                .containsEntry("rowCount", 4)
                .containsEntry("status", 200);
        assertThat((List<?>) result.get("values")).hasSize(4);
        assertThat(result.get("valuesJson").toString()).startsWith("[[\"Item\",\"Cost\",\"Stocked\",\"Ship Date\"]");
        assertThat(result).containsEntry("rows", null).containsEntry("rowsJson", null);
        wm.verify(getRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:D5"))
                .withQueryParam("majorDimension", equalTo("ROWS")));
    }

    @Test
    void readWithHeaderReturnsMapsAndFillsMissingTrailingCellsWithNull() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:D5"))
                .willReturn(aResponse().withBody(GUIDE_VALUES)));

        Map<String, Object> result = client.execute(
                Fixture.params(
                        "operation",
                        "sheets.read",
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        "Sheet1!A1:D5",
                        "header",
                        true,
                        "valueRenderOption",
                        "UNFORMATTED_VALUE"),
                true);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
        assertThat(result).containsEntry("rowCount", 3);
        assertThat(rows.get(0))
                .containsExactly(
                        Map.entry("Item", "Wheel"),
                        Map.entry("Cost", "$20.50"),
                        Map.entry("Stocked", "4"),
                        Map.entry("Ship Date", "3/1/2016"));
        assertThat(rows.get(2)).containsEntry("Item", "Engine").containsEntry("Ship Date", null);
        assertThat(result.get("rowsJson").toString()).startsWith("[{\"Item\":\"Wheel\"");
        wm.verify(getRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:D5"))
                .withQueryParam("valueRenderOption", equalTo("UNFORMATTED_VALUE")));
    }

    @Test
    void readOfAnEmptyRangeReturnsNoRows() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:D5"))
                .willReturn(aResponse().withBody("{\"range\":\"Sheet1!A1:D5\",\"majorDimension\":\"ROWS\"}")));

        Map<String, Object> result = client.execute(
                Fixture.params(
                        "operation", "sheets.read", "spreadsheetId", "SHEET1", "range", "Sheet1!A1:D5", "header", true),
                true);

        assertThat(result)
                .containsEntry("rowCount", 0)
                .containsEntry("valuesJson", "[]")
                .containsEntry("rowsJson", "[]");
    }

    @Test
    void aRangeWithSpacesAndQuotesIsPercentEncodedInThePath() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/'My%20Sheet'!A1:B2"))
                .willReturn(aResponse().withBody("{\"range\":\"'My Sheet'!A1:B2\"}")));

        client.execute(
                Fixture.params("operation", "sheets.read", "spreadsheetId", "SHEET1", "range", "'My Sheet'!A1:B2"),
                true);

        wm.verify(1, getRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/'My%20Sheet'!A1:B2")));
    }

    /** Class guard: the range is the only free-form path segment; every Sheets operation that sends it is covered. */
    @Test
    void aDotSegmentRangeIsRefusedForEveryOperationAndADottedRangeIsStillSent() {
        String[] operations = {"sheets.read", "sheets.append", "sheets.update"};
        for (String operation : operations) {
            for (String range : new String[] {".", "..", ""}) {
                assertThatThrownBy(() -> client.execute(sheetsParams(operation, range), true))
                        .as("%s %s", operation, range)
                        .hasMessageContaining(operation)
                        .hasMessageContaining(
                                range.isEmpty()
                                        ? "parameter 'range' is required"
                                        : "parameter 'range' must not be empty, '.' or '..'");
            }
        }
        wm.verify(0, anyRequestedFor(urlPathMatching("/v4/.*")));

        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/a.b"))
                .willReturn(aResponse().withBody("{}")));
        wm.stubFor(post(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/a.b:append"))
                .willReturn(aResponse().withBody("{}")));
        wm.stubFor(put(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/a.b"))
                .willReturn(aResponse().withBody("{}")));
        for (String operation : operations) {
            client.execute(sheetsParams(operation, "a.b"), true);
        }
        wm.verify(1, getRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/a.b")));
        wm.verify(1, postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/a.b:append")));
        wm.verify(1, putRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/a.b")));
    }

    @Test
    void readFailsLoudlyOnBadHeaderRowsWithoutEchoingCells() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/A1:B3"))
                .willReturn(aResponse().withBody("{\"values\":[[\"SECRET-ONE\",\"SECRET-ONE\"],[\"x\"]]}")));
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/A1:C3"))
                .willReturn(aResponse().withBody("{\"values\":[[\"a\",\"\",\"c\"]]}")));
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/A1:D3"))
                .willReturn(aResponse().withBody("{\"values\":[[\"a\",\"b\"],[\"1\",\"2\",\"SECRET-TWO\"]]}")));

        assertThatThrownBy(() -> read("A1:B3"))
                .hasMessageContaining("header cell 2 repeats an earlier header name")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> read("A1:C3")).hasMessageContaining("header cell 2 is blank");
        assertThatThrownBy(() -> read("A1:D3"))
                .hasMessageContaining("row 2 has 3 cells but the header names only 2 columns")
                .hasMessageNotContaining("SECRET");
    }

    private static Map<String, Object> sheetsParams(String operation, String range) {
        return operation.equals("sheets.read")
                ? Fixture.params("operation", operation, "spreadsheetId", "SHEET1", "range", range)
                : Fixture.params(
                        "operation",
                        operation,
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        range,
                        "values",
                        List.of(List.of("x")));
    }

    private Map<String, Object> read(String range) {
        return client.execute(
                Fixture.params("operation", "sheets.read", "spreadsheetId", "SHEET1", "range", range, "header", true),
                true);
    }

    @Test
    void appendSendsRowsAsGivenAndReturnsTheUpdates() {
        wm.stubFor(post(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .willReturn(aResponse().withBody("""
                        {"spreadsheetId":"SHEET1","tableRange":"Sheet1!A1:D3","updates":{"spreadsheetId":"SHEET1",
                         "updatedRange":"Sheet1!A4:D4","updatedRows":1,"updatedColumns":4,"updatedCells":4}}""")));

        Map<String, Object> result = client.execute(
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        "Sheet1!A1",
                        "values",
                        List.of(java.util.Arrays.asList("Hinge", 2.5, true, java.time.LocalDate.of(2026, 3, 1), null))),
                true);

        assertThat(result)
                .containsEntry("updatedRange", "Sheet1!A4:D4")
                .containsEntry("tableRange", "Sheet1!A1:D3")
                .containsEntry("updatedRows", 1L)
                .containsEntry("updatedCells", 4L);
        wm.verify(postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .withQueryParam("valueInputOption", equalTo("RAW"))
                .withQueryParam("insertDataOption", equalTo("INSERT_ROWS"))
                .withRequestBody(equalToJson(
                        "{\"majorDimension\":\"ROWS\",\"values\":[[\"Hinge\",2.5,true,\"2026-03-01\",\"\"]]}")));
    }

    @Test
    void appendAcceptsJsonTextAndAnExplicitUserEnteredInputOption() {
        wm.stubFor(post(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .willReturn(aResponse().withBody("{\"updates\":{\"updatedRows\":2}}")));

        Map<String, Object> result = client.execute(
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        "Sheet1!A1",
                        "values",
                        "[[\"=1+1\"],[\"b\"]]",
                        "valueInputOption",
                        "USER_ENTERED",
                        "insertDataOption",
                        "OVERWRITE"),
                true);

        assertThat(result).containsEntry("updatedRows", 2L).containsEntry("tableRange", null);
        wm.verify(postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .withQueryParam("valueInputOption", equalTo("USER_ENTERED"))
                .withQueryParam("insertDataOption", equalTo("OVERWRITE"))
                .withRequestBody(equalToJson("{\"values\":[[\"=1+1\"],[\"b\"]]}", false, true)));
    }

    @Test
    void appendOfMapsUsesTheHeaderRowOfTheSheetByName() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!1:1"))
                .willReturn(aResponse()
                        .withBody("{\"range\":\"Sheet1!A1:C1\",\"values\":[[\"Name\",\"Email\",\"Start\"]]}")));
        wm.stubFor(post(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .willReturn(aResponse().withBody("{\"updates\":{\"updatedRows\":2}}")));

        client.execute(
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        "Sheet1!A1",
                        "header",
                        true,
                        "values",
                        List.of(
                                Map.of("Email", "a@example.com", "Name", "Ada"),
                                Map.of("Name", "Bob", "Start", "2026-02-01"))),
                true);

        wm.verify(postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .withRequestBody(equalToJson(
                        "{\"values\":[[\"Ada\",\"a@example.com\",\"\"],[\"Bob\",\"\",\"2026-02-01\"]]}", false, true)));
    }

    @Test
    void appendOfMapsWithExplicitColumnsNeedsNoHeaderRead() {
        wm.stubFor(post(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/A1:append"))
                .willReturn(aResponse().withBody("{\"updates\":{\"updatedRows\":1}}")));

        client.execute(
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        "A1",
                        "columns",
                        "id, name",
                        "values",
                        "{\"name\":\"Ada\",\"id\":7}"),
                true);

        wm.verify(1, postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/A1:append")));
        wm.verify(0, getRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/1:1")));
        wm.verify(postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/A1:append"))
                .withRequestBody(equalToJson("{\"values\":[[7,\"Ada\"]]}", false, true)));
    }

    @Test
    void mapValuesFailLoudlyWithoutColumnsOrWithUnknownKeys() {
        assertThatThrownBy(() -> append("A1", List.of(Map.of("a", 1)))).hasMessageContaining("needs the column order");
        assertThatThrownBy(() -> client.execute(
                        Fixture.params(
                                "operation",
                                "sheets.append",
                                "spreadsheetId",
                                "SHEET1",
                                "range",
                                "A1",
                                "columns",
                                "a",
                                "values",
                                List.of(Map.of("a", 1, "SECRET-KEY", 2))),
                        true))
                .hasMessageContaining("entry 1 has 1 key(s) that are not among the 1 columns")
                .hasMessageNotContaining("SECRET");
    }

    @Test
    void anEmptyHeaderRowFailsTheHeaderLookup() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/1:1"))
                .willReturn(aResponse().withBody("{\"range\":\"Sheet1!A1:Z1\"}")));

        assertThatThrownBy(() -> client.execute(
                        Fixture.params(
                                "operation",
                                "sheets.append",
                                "spreadsheetId",
                                "SHEET1",
                                "range",
                                "A1",
                                "header",
                                true,
                                "values",
                                List.of(Map.of("a", 1))),
                        true))
                .hasMessageContaining("has no header row")
                .hasMessageNotContaining("A1")
                .hasMessageNotContaining("Sheet");
    }

    private Map<String, Object> append(String range, Object values) {
        return client.execute(
                Fixture.params(
                        "operation", "sheets.append", "spreadsheetId", "SHEET1", "range", range, "values", values),
                true);
    }

    @Test
    void valueShapesAreValidatedWithoutEchoingValues() {
        assertThatThrownBy(() -> append("A1", List.of())).hasMessageContaining("at least one row");
        assertThatThrownBy(() -> append("A1", "SECRET not json"))
                .hasMessageContaining("must be a list, a map or a JSON text")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> append("A1", "\"SECRET\""))
                .hasMessageContaining("must be a list of rows")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> append("A1", List.of(List.of(new Object()))))
                .hasMessageContaining("unsupported type Object");
        assertThatThrownBy(() -> append("A1", List.of(List.of("a"), "SECRET")))
                .hasMessageContaining("mixes lists and other entries")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> client.execute(
                        Fixture.params("operation", "sheets.append", "spreadsheetId", "SHEET1", "range", "A1"), true))
                .hasMessageContaining("parameter 'values' is required");
    }

    @Test
    void oversizedInputFailsLoudlyInsteadOfBeingCut() {
        List<List<Object>> rows = java.util.Collections.nCopies(SheetsOperations.MAX_CELLS + 1, List.<Object>of("x"));

        assertThatThrownBy(() -> append("A1", rows)).hasMessageContaining("more than 500000 cells");
        wm.verify(0, postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/A1:append")));
    }

    @Test
    void updatePutsTheRowsIntoTheRange() {
        wm.stubFor(
                put(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!B2:C3"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"spreadsheetId\":\"SHEET1\",\"updatedRange\":\"Sheet1!B2:C3\",\"updatedRows\":2,\"updatedColumns\":2,\"updatedCells\":4}")));

        Map<String, Object> result = client.execute(
                Fixture.params(
                        "operation",
                        "sheets.update",
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        "Sheet1!B2:C3",
                        "values",
                        List.of(List.of(1, 2), List.of(3, 4)),
                        "valueInputOption",
                        "USER_ENTERED"),
                true);

        assertThat(result).containsEntry("updatedRange", "Sheet1!B2:C3").containsEntry("updatedCells", 4L);
        wm.verify(putRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!B2:C3"))
                .withQueryParam("valueInputOption", equalTo("USER_ENTERED"))
                .withRequestBody(equalToJson(
                        "{\"range\":\"Sheet1!B2:C3\",\"majorDimension\":\"ROWS\",\"values\":[[1,2],[3,4]]}")));
    }

    @Test
    void updateDefaultsToRawAndRejectsUnknownInputOptions() {
        wm.stubFor(put(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!B2"))
                .willReturn(aResponse().withBody("{\"updatedRange\":\"Sheet1!B2\",\"updatedCells\":1}")));

        client.execute(
                Fixture.params(
                        "operation",
                        "sheets.update",
                        "spreadsheetId",
                        "SHEET1",
                        "range",
                        "Sheet1!B2",
                        "values",
                        List.of(List.of("=1+1"))),
                true);

        wm.verify(putRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!B2"))
                .withQueryParam("valueInputOption", equalTo("RAW")));
        for (String operation : new String[] {"sheets.append", "sheets.update"}) {
            assertThatThrownBy(() -> client.execute(
                            Fixture.params(
                                    "operation",
                                    operation,
                                    "spreadsheetId",
                                    "SHEET1",
                                    "range",
                                    "Sheet1!B2",
                                    "values",
                                    List.of(List.of("a")),
                                    "valueInputOption",
                                    "user_entered"),
                            true))
                    .hasMessageContaining("parameter 'valueInputOption' must be one of");
        }
    }

    @Test
    void parametersAreValidatedStrictly() {
        assertThatThrownBy(() -> client.execute(Fixture.params("operation", "sheets.read", "range", "A1"), true))
                .hasMessageContaining("parameter 'spreadsheetId' is required");
        assertThatThrownBy(() -> client.execute(
                        Fixture.params("operation", "sheets.read", "spreadsheetId", "../x", "range", "A1"), true))
                .hasMessageContaining("not a valid Google id");
        assertThatThrownBy(() -> client.execute(
                        Fixture.params("operation", "sheets.read", "spreadsheetId", "S", "range", "A1", "bogus", 1),
                        true))
                .hasMessageContaining("unknown parameter 'bogus'");
        assertThatThrownBy(() -> client.execute(
                        Fixture.params(
                                "operation", "sheets.read", "spreadsheetId", "S", "range", "A1", "token", "SECRET"),
                        true))
                .hasMessageContaining("is not accepted")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> client.execute(
                        Fixture.params(
                                "operation",
                                "sheets.read",
                                "spreadsheetId",
                                "S",
                                "range",
                                "A1",
                                "valueRenderOption",
                                "SECRET"),
                        true))
                .hasMessageContaining("must be one of")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> client.execute(Fixture.params("operation", "sheets.nope"), true))
                .hasMessageContaining("Unknown operation; valid operations: [drive.create-folder");
        assertThatThrownBy(() -> client.execute(Fixture.params(), true))
                .hasMessageContaining("parameter 'operation' is required");
        assertThatThrownBy(() -> client.execute(
                        Fixture.params(
                                "operation", "sheets.read", "spreadsheetId", "S", "range", "A1", "header", "SECRET"),
                        true))
                .hasMessageContaining("must be true or false")
                .hasMessageNotContaining("SECRET");
    }
}
