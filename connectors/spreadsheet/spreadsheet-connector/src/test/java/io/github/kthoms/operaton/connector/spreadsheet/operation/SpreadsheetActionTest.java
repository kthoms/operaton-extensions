/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.operation;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.fixture;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.ordersWorkbook;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetOperationException;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The parameter handling shared by the connector and the delegate. */
class SpreadsheetActionTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return parameters;
    }

    private static Map<String, Object> run(Map<String, Object> parameters) {
        return SpreadsheetAction.execute(SERVICE, parameters, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void readReturnsRowsHeadersAndCount() {
        Map<String, Object> outputs = run(params(
                "operation", "read",
                "document", fixture("products.csv"),
                "format", "csv",
                "headerMapping", Map.of("sku", "id"),
                "columnTypes", Map.of("price", "decimal")));

        assertThat(outputs.keySet()).containsExactly("operation", "rows", "rowCount", "headers");
        assertThat(outputs.get("operation")).isEqualTo("READ");
        assertThat(outputs.get("rowCount")).isEqualTo(4);
        assertThat((List<String>) outputs.get("headers")).startsWith("id", "name", "price");
        assertThat(((List<Map<String, Object>>) outputs.get("rows")).get(0).get("price"))
                .isEqualTo(new BigDecimal("9.99"));
    }

    @Test
    void readOfAnXlsxReturnsTheSheetName() {
        Map<String, Object> outputs =
                run(params("operation", "READ", "document", ordersWorkbook(), "format", "XLSX", "sheet", "Second"));

        assertThat(outputs).containsEntry("sheet", "Second").containsEntry("rowCount", 1);
    }

    @Test
    void readAcceptsAStreamAndAFileValueAndTakesTheFormatFromItsName() {
        FileValue file =
                Variables.fileValue("people.csv").file(utf8("a,b\n1,2\n")).create();
        assertThat(run(params("operation", "READ", "document", file))).containsEntry("rowCount", 1);
        assertThat(run(params(
                        "operation", "READ", "document", new ByteArrayInputStream(utf8("a\n1\n")), "format", "CSV")))
                .containsEntry("rowCount", 1);
    }

    @Test
    void theFormatIsNotGuessed() {
        assertThatThrownBy(() -> run(params("operation", "READ", "document", utf8("a\n1\n"))))
                .hasMessageContaining("Parameter 'format' is required");
        FileValue noExtension =
                Variables.fileValue("people").file(utf8("a\n1\n")).create();
        assertThatThrownBy(() -> run(params("operation", "READ", "document", noExtension)))
                .hasMessageContaining("Parameter 'format' is required");
        assertThatThrownBy(() -> run(params("operation", "WRITE", "rows", List.of(Map.of("a", 1)))))
                .hasMessageContaining("Parameter 'format' is required");
        assertThatThrownBy(() -> run(params("operation", "READ", "document", utf8("a"), "format", "xls")))
                .hasMessageContaining("legacy XLS format is not supported");
        assertThatThrownBy(() -> run(params("operation", "READ", "document", utf8("a"), "format", "ods")))
                .hasMessageContaining("Unknown format 'ods'");
    }

    @Test
    void parametersThatDoNotApplyFailInsteadOfBeingIgnored() {
        assertThatThrownBy(() -> run(params("operation", "READ", "document", utf8("a"), "format", "csv", "sheet", "S")))
                .hasMessage("Parameter 'sheet' does not apply to the format CSV");
        assertThatThrownBy(() -> run(params(
                        "operation", "READ", "document", ordersWorkbook(), "format", "xlsx", "charset", "UTF-8")))
                .hasMessage("Parameter 'charset' does not apply to the format XLSX");
        assertThatThrownBy(() ->
                        run(params("operation", "READ", "document", utf8("a"), "format", "csv", "rows", List.of())))
                .hasMessage("Parameter 'rows' does not apply to the operation READ");
        assertThatThrownBy(
                        () -> run(params("operation", "WRITE", "rows", List.of(), "format", "csv", "hasHeader", false)))
                .hasMessage("Parameter 'hasHeader' does not apply to the operation WRITE");
        assertThatThrownBy(
                        () -> run(params("operation", "READ", "document", utf8("a"), "format", "csv", "colums", "x")))
                .hasMessageContaining("Unknown parameter 'colums'");
        assertThatThrownBy(() -> run(params("operation", "FLIP"))).hasMessageContaining("Unknown operation");
        assertThatThrownBy(() -> run(params())).hasMessage("Parameter 'operation' is required");
    }

    @Test
    void invalidParameterValuesFail() {
        Map<String, Object> read = params("operation", "READ", "document", utf8("a\n1\n"), "format", "csv");
        assertFails(read, "delimiter", "ab", "must be a single character");
        assertFails(read, "delimiter", "\"", "must not be a quote or a line break");
        assertFails(read, "decimalSeparator", ";", "must be '.' or ','");
        assertFails(read, "charset", "no-such-charset", "is not a supported charset");
        assertFails(read, "hasHeader", "maybe", "must be true or false");
        assertFails(read, "headers", "a,b", "needs 'hasHeader' to be false");
        assertFails(read, "columnTypes", Map.of("a", "number"), "Unknown column type 'number'");
        assertFails(read, "columnTypes", "a=int", "must be a map");
        assertFails(read, "headerMapping", Map.of("a", 1), "must map strings to strings");
        assertFails(read, "dateFormat", "not a pattern {", "not a valid date-time pattern");
        assertFails(read, "dateFormat", " ", "must not be blank");
        assertThatThrownBy(() -> run(params("operation", "READ", "format", "csv")))
                .hasMessage("Exactly one of 'document' and 'documentVariable' is required for READ");
        assertThatThrownBy(() -> run(
                        params("operation", "READ", "format", "csv", "document", utf8("a"), "documentVariable", "v")))
                .hasMessage("Exactly one of 'document' and 'documentVariable' is required for READ");
        assertThatThrownBy(() -> run(params("operation", "READ", "format", "csv", "documentVariable", "v")))
                .hasMessage("'documentVariable' needs a process activity to read the variable from");
        assertThatThrownBy(() -> run(params("operation", "READ", "format", "csv", "document", 42)))
                .hasMessageContaining("has the unsupported type java.lang.Integer");
    }

    private static void assertFails(Map<String, Object> base, String name, Object value, String message) {
        Map<String, Object> parameters = new HashMap<>(base);
        parameters.put(name, value);
        assertThatThrownBy(() -> run(parameters))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining(message);
    }

    @Test
    void writeReturnsAFileValueWithNameMimeTypeAndEncoding() throws IOException {
        Map<String, Object> outputs = run(params(
                "operation", "WRITE",
                "rows", List.of(Map.of("a", "x")),
                "fileName", "out.csv",
                "charset", "ISO-8859-1",
                "delimiter", "\\t"));

        FileValue file = (FileValue) outputs.get("document");
        assertThat(file.getFilename()).isEqualTo("out.csv");
        assertThat(file.getMimeType()).isEqualTo("text/csv");
        assertThat(file.getEncoding()).isEqualTo("ISO-8859-1");
        assertThat(file.getValue().readAllBytes()).isEqualTo(utf8("a\r\nx\r\n"));
        assertThat(outputs).containsEntry("rowCount", 1).containsEntry("size", 6L);

        FileValue xlsx =
                (FileValue) run(params("operation", "WRITE", "rows", List.of(Map.of("a", 1)), "format", "XLSX"))
                        .get("document");
        assertThat(xlsx.getFilename()).isEqualTo("data.xlsx");
        assertThat(xlsx.getMimeType()).isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    @Test
    void writeValidatesItsInputs() {
        Map<String, Object> write = params("operation", "WRITE", "rows", List.of(Map.of("a", 1)), "format", "csv");
        assertFails(write, "fileName", "../x.csv", "without a path");
        assertFails(write, "fileName", "x\u0001.csv", "control characters");
        assertFails(write, "resultVariable", "out", "needs a process activity");
        assertFails(write, "rows", "text", "must be a list of maps");
        assertFails(write, "rows", List.of("a"), "Row 1 of 'rows' is not a map, got java.lang.String");
        assertFails(write, "rows", Map.of(), "must be a list of maps");
        Map<String, Object> missingRows = params("operation", "WRITE", "format", "csv");
        assertThatThrownBy(() -> run(missingRows)).hasMessage("Parameter 'rows' is required for WRITE");
    }

    @Test
    void byteOrderMarkNeedsUtf8() {
        Map<String, Object> write = params(
                "operation",
                "WRITE",
                "rows",
                List.of(Map.of("a", 1)),
                "format",
                "csv",
                "charset",
                "ISO-8859-1",
                "byteOrderMark",
                "true");
        assertThatThrownBy(() -> run(write)).hasMessage("Parameter 'byteOrderMark' applies to the charset UTF-8 only");
        Map<String, Object> ok =
                params("operation", "WRITE", "rows", List.of(Map.of("a", 1)), "format", "csv", "byteOrderMark", "true");
        FileValue file = (FileValue) run(ok).get("document");
        assertThat(file.getValue()).isNotNull();
    }

    @Test
    void escapeFormulasAppliesToCsvOnlyAndFailsForXlsx() throws IOException {
        Map<String, Object> xlsx = params(
                "operation", "WRITE", "rows", List.of(Map.of("a", "=1")), "format", "xlsx", "escapeFormulas", "true");
        assertThatThrownBy(() -> run(xlsx)).hasMessage("Parameter 'escapeFormulas' does not apply to the format XLSX");

        Map<String, Object> csv = params(
                "operation", "WRITE", "rows", List.of(Map.of("a", "=1")), "format", "csv", "escapeFormulas", "true");
        FileValue file = (FileValue) run(csv).get("document");
        assertThat(new String(file.getValue().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo("a\r\n'=1\r\n");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theLocaleParameterNeedsADateFormatAndALanguageTag() {
        Map<String, Object> read = params("operation", "READ", "document", utf8("d\n15 März 2026\n"), "format", "csv");
        assertFails(read, "locale", "de", "Parameter 'locale' needs 'dateFormat'");

        Map<String, Object> withPattern = new HashMap<>(read);
        withPattern.put("dateFormat", "dd MMMM yyyy");
        withPattern.put("columnTypes", Map.of("d", "date"));
        assertFails(withPattern, "locale", "not a tag!", "is not a language tag");
        withPattern.put("locale", "de-DE");
        assertThat(((List<Map<String, Object>>) run(withPattern).get("rows"))
                        .get(0)
                        .get("d"))
                .isEqualTo(java.time.LocalDate.of(2026, 3, 15));
    }
}
