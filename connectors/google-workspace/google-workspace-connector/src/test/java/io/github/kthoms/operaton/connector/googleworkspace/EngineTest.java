/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The connector and the delegate run from BPMN in an embedded engine against WireMock. */
class EngineTest extends AbstractEngineTest {

    private static final String READ_BODY =
            "{\"range\":\"Sheet1!A1:C10\",\"majorDimension\":\"ROWS\",\"values\":[[\"Name\",\"Email\"],[\"Ada\",\"ada@example.com\"],[\"Bob\"]]}";

    @BeforeEach
    void deployProcesses() {
        deploy(
                "gw-sheets-read",
                "gw-sheets-append",
                "gw-drive-upload",
                "gw-drive-download",
                "gw-error",
                "gw-bad-parameter",
                "gw-delegate",
                "gw-delegate-download");
    }

    @Test
    void sheetsReadMapsRowsToJsonVariables() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:C10"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(READ_BODY)));

        ProcessInstance instance = start("gw-sheets-read", Map.of("sheetId", "SHEET1"));

        assertThat(historic(instance, "rows"))
                .isEqualTo("[{\"Name\":\"Ada\",\"Email\":\"ada@example.com\"},{\"Name\":\"Bob\",\"Email\":null}]");
        assertThat(historic(instance, "rowCount")).isEqualTo(2);
        assertThat(historic(instance, "status")).isEqualTo(200);
    }

    @Test
    void sheetsAppendTakesJsonTextMapsAndTheSheetHeader() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!1:1"))
                .willReturn(aResponse().withBody("{\"values\":[[\"Name\",\"Email\"]]}")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .willReturn(
                        aResponse().withBody("{\"updates\":{\"updatedRange\":\"Sheet1!A4:B4\",\"updatedRows\":1}}")));

        ProcessInstance instance = start(
                "gw-sheets-append",
                Map.of("sheetId", "SHEET1", "values", "[{\"Email\":\"cy@example.com\",\"Name\":\"Cy\"}]"));

        assertThat(historic(instance, "updatedRange")).isEqualTo("Sheet1!A4:B4");
        assertThat(historic(instance, "updatedRows")).isEqualTo(1L);
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:append"))
                .withRequestBody(equalToJson("{\"values\":[[\"Cy\",\"cy@example.com\"]]}", false, true)));
    }

    @Test
    void driveUploadSendsAFileVariable() {
        WIREMOCK.stubFor(
                post(urlPathEqualTo("/upload/drive/v3/files"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"id\":\"FILE9\",\"name\":\"offer.pdf\",\"webViewLink\":\"https://drive.google.com/file/d/FILE9/view\"}")));
        FileValue document = Variables.fileValue("offer.pdf")
                .file("%PDF-1.7 offer".getBytes(StandardCharsets.UTF_8))
                .mimeType("application/pdf")
                .create();

        ProcessInstance instance =
                start("gw-drive-upload", Map.of("fileName", "offer.pdf", "folderId", "FOLDER1", "document", document));

        assertThat(historic(instance, "fileId")).isEqualTo("FILE9");
        assertThat(historic(instance, "link")).isEqualTo("https://drive.google.com/file/d/FILE9/view");
        var request = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/upload/drive/v3/files")))
                .get(0);
        assertThat(request.getBodyAsString())
                .contains("\"parents\":[\"FOLDER1\"]")
                .contains("%PDF-1.7 offer");
    }

    @Test
    void driveDownloadMapsTheContentAsBytesAndTheNameAsText() {
        stubDownload();

        ProcessInstance instance = start("gw-drive-download", Map.of("fileId", "FILE1"));

        assertThat(historic(instance, "downloadedSize")).isEqualTo(5L);
        assertThat(historic(instance, "downloadedName")).isEqualTo("report.pdf");
        assertThat((byte[]) historic(instance, "downloaded")).isEqualTo("%PDF-".getBytes(StandardCharsets.UTF_8));
    }

    private static void stubDownload() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/drive/v3/files/FILE1"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"id\":\"FILE1\",\"name\":\"report.pdf\",\"mimeType\":\"application/pdf\",\"size\":\"5\"}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/drive/v3/files/FILE1"))
                .withQueryParam("alt", com.github.tomakehurst.wiremock.client.WireMock.equalTo("media"))
                .willReturn(aResponse().withBody("%PDF-")));
    }

    @Test
    void notFoundBecomesABpmnErrorOnlyWhenAskedFor() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/v4/spreadsheets/GONE/values/A1"))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"error\":{\"code\":404,\"message\":\"Requested entity was not found.\",\"status\":\"NOT_FOUND\"}}")));

        ProcessInstance caught = start("gw-error", Map.of("sheetId", "GONE", "raise", true));
        assertThat(endedActivities(caught)).contains("notFound", "endNotFound").doesNotContain("end", "endDenied");

        assertThatThrownBy(() -> start("gw-error", Map.of("sheetId", "GONE", "raise", false)))
                .hasStackTraceContaining("HTTP 404 (NOT_FOUND)");
    }

    @Test
    void permissionDeniedBecomesABpmnErrorWithItsOwnCode() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/v4/spreadsheets/LOCKED/values/A1"))
                        .willReturn(
                                aResponse()
                                        .withStatus(403)
                                        .withBody(
                                                "{\"error\":{\"code\":403,\"message\":\"The caller does not have permission\",\"status\":\"PERMISSION_DENIED\"}}")));

        ProcessInstance caught = start("gw-error", Map.of("sheetId", "LOCKED", "raise", true));

        assertThat(endedActivities(caught)).contains("denied", "endDenied");
        WIREMOCK.verify(
                1,
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
                        urlPathEqualTo("/v4/spreadsheets/LOCKED/values/A1")));
    }

    @Test
    void otherErrorsAreNeverMappedToBpmnErrors() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/v4/spreadsheets/BAD/values/A1"))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withBody(
                                                "{\"error\":{\"code\":400,\"message\":\"Unable to parse range\",\"status\":\"INVALID_ARGUMENT\"}}")));

        assertThatThrownBy(() -> start("gw-error", Map.of("sheetId", "BAD", "raise", true)))
                .hasStackTraceContaining("HTTP 400 (INVALID_ARGUMENT)");
    }

    @Test
    void anUnknownConnectorParameterFailsTheTask() {
        assertThatThrownBy(() -> start("gw-bad-parameter", Map.of("sheetId", "S")))
                .hasStackTraceContaining("unknown parameter 'bogus'");
    }

    @Test
    void theDelegateWritesPrefixedVariablesAndSkipsCollections() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/v4/spreadsheets/SHEET1/values/Sheet1!A1:C10"))
                .willReturn(aResponse().withBody(READ_BODY)));

        ProcessInstance instance = start("gw-delegate", Map.of("sheetId", "SHEET1"));

        assertThat(historic(instance, "sheetOk")).isEqualTo(true);
        assertThat(historic(instance, "sheetRowCount")).isEqualTo(2);
        assertThat(historic(instance, "sheetRowsJson"))
                .isEqualTo("[{\"Name\":\"Ada\",\"Email\":\"ada@example.com\"},{\"Name\":\"Bob\",\"Email\":null}]");
        assertThat(historic(instance, "sheetValuesJson")).isNotNull();
        assertThat(historic(instance, "sheetRows")).isNull();
        assertThat(historic(instance, "sheetValues")).isNull();
    }

    @Test
    void theDelegateStoresADownloadAsAFileVariableOnly() throws Exception {
        stubDownload();

        ProcessInstance instance = start("gw-delegate-download", Map.of("fileId", "FILE1"));

        assertThat(historic(instance, "googleContent")).isNull();
        try (InputStream in = (InputStream) historic(instance, "googleFile")) {
            assertThat(in.readAllBytes()).isEqualTo("%PDF-".getBytes(StandardCharsets.UTF_8));
        }
        assertThat(new ByteArrayInputStream(new byte[0])).isNotNull();
    }
}
