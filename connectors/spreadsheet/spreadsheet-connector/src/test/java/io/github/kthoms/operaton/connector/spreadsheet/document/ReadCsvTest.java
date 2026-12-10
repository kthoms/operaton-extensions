/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.fixture;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadResult;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Reading CSV fixture files: typing, header mapping, charsets and every way a file can be wrong. */
class ReadCsvTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static ReadRequest request(
            boolean hasHeader,
            List<String> headers,
            Map<String, String> mapping,
            Map<String, ColumnType> types,
            String dateFormat,
            char decimal,
            char delimiter,
            java.nio.charset.Charset charset) {
        return new ReadRequest(
                Format.CSV, hasHeader, headers, mapping, types, charset, delimiter, null, dateFormat, decimal);
    }

    private static ReadRequest types(Map<String, ColumnType> types) {
        return request(true, null, Map.of(), types, null, '.', ',', StandardCharsets.UTF_8);
    }

    @Test
    void readsQuotedFieldsBlankRowsAndEmptyCellsAsText() {
        ReadResult result = SERVICE.read(fixture("products.csv"), ReadRequest.of(Format.CSV));

        assertThat(result.headers()).containsExactly("sku", "name", "price", "in_stock", "launched", "updated");
        assertThat(result.sheet()).isEmpty();
        assertThat(result.rows()).hasSize(4);
        assertThat(result.rows().get(0))
                .containsExactly(
                        Map.entry("sku", "A-1"),
                        Map.entry("name", "Widget, large"),
                        Map.entry("price", "9.99"),
                        Map.entry("in_stock", "true"),
                        Map.entry("launched", "2026-01-15"),
                        Map.entry("updated", "2026-01-15T08:30:00"));
        assertThat(result.rows().get(1).get("name")).isEqualTo("Gadget \"Pro\"");
        // empty fields are null; the all-empty row and the blank line are skipped
        assertThat(result.rows().get(2).get("price")).isNull();
        assertThat(result.rows().get(2).get("launched")).isNull();
        assertThat(result.rows().get(3).get("name")).isEqualTo("Multi\nline");
    }

    @Test
    void convertsTypedColumns() {
        Map<String, ColumnType> types = new LinkedHashMap<>();
        types.put("price", ColumnType.DECIMAL);
        types.put("in_stock", ColumnType.BOOLEAN);
        types.put("launched", ColumnType.DATE);
        types.put("updated", ColumnType.DATETIME);
        ReadResult result = SERVICE.read(fixture("products.csv"), types(types));

        Map<String, Object> first = result.rows().get(0);
        assertThat(first.get("price")).isEqualTo(new BigDecimal("9.99"));
        assertThat(first.get("in_stock")).isEqualTo(true);
        assertThat(first.get("launched")).isEqualTo(LocalDate.of(2026, 1, 15));
        assertThat(first.get("updated")).isEqualTo(LocalDateTime.of(2026, 1, 15, 8, 30, 0));
        assertThat(result.rows().get(1).get("in_stock")).isEqualTo(false);
        assertThat(result.rows().get(2).get("price")).isNull();
        assertThat(result.rows().get(3).get("price")).isEqualTo(new BigDecimal("1200"));
    }

    @Test
    void convertsIntegerAndDoubleColumns() {
        byte[] csv = utf8("n,x\n42,1.5\n-7,2e3\n1e3,0\n");
        ReadResult result = SERVICE.read(csv, types(Map.of("n", ColumnType.INTEGER, "x", ColumnType.DOUBLE)));

        assertThat(result.rows().stream().map(r -> r.get("n"))).containsExactly(42L, -7L, 1000L);
        assertThat(result.rows().stream().map(r -> r.get("x"))).containsExactly(1.5, 2000.0, 0.0);
    }

    @Test
    void mapsHeadersToKeys() {
        ReadResult result = SERVICE.read(
                fixture("products.csv"),
                request(
                        true,
                        null,
                        Map.of("sku", "id", "price", "unitPrice"),
                        Map.of("price", ColumnType.DECIMAL),
                        null,
                        '.',
                        ',',
                        StandardCharsets.UTF_8));

        assertThat(result.headers()).containsExactly("id", "name", "unitPrice", "in_stock", "launched", "updated");
        assertThat(result.rows().get(0).get("unitPrice")).isEqualTo(new BigDecimal("9.99"));
        assertThat(result.rows().get(0)).doesNotContainKeys("sku", "price");
    }

    @Test
    void readsLatin1WithSemicolonCommaDecimalsAndPatternDates() {
        ReadRequest request = request(
                true,
                null,
                Map.of(),
                Map.of("Betrag", ColumnType.DECIMAL, "Datum", ColumnType.DATE),
                "dd.MM.yyyy",
                ',',
                ';',
                StandardCharsets.ISO_8859_1);
        ReadResult result = SERVICE.read(fixture("customers-semicolon-latin1.csv"), request);

        assertThat(result.rows().get(0).get("Kunde")).isEqualTo("Müller");
        assertThat(result.rows().get(0).get("Betrag")).isEqualTo(new BigDecimal("1234.50"));
        assertThat(result.rows().get(0).get("Datum")).isEqualTo(LocalDate.of(2026, 1, 31));
        assertThat(result.rows().get(1).get("Kunde")).isEqualTo("Ärztin Böhm");
        assertThat(result.rows().get(1).get("Betrag")).isEqualTo(new BigDecimal("99.5"));
    }

    @Test
    void theCharsetIsNotGuessed_wrongBytesFailInsteadOfBeingReplaced() {
        // the Latin-1 file is not valid UTF-8
        ReadRequest request = request(true, null, Map.of(), Map.of(), null, '.', ';', StandardCharsets.UTF_8);

        assertThatThrownBy(() -> SERVICE.read(fixture("customers-semicolon-latin1.csv"), request))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as CSV in the charset UTF-8")
                .hasMessageContaining("MalformedInputException");
    }

    @Test
    void dropsAByteOrderMark() {
        ReadResult result = SERVICE.read(fixture("bom.csv"), ReadRequest.of(Format.CSV));

        assertThat(result.headers()).containsExactly("id", "name");
        assertThat(result.rows()).hasSize(2);
    }

    @Test
    void withoutAHeaderRowTheColumnsAreNamedLikeASpreadsheetOrGivenExplicitly() {
        ReadRequest letters =
                request(false, null, Map.of(), Map.of("C", ColumnType.BOOLEAN), null, '.', ',', StandardCharsets.UTF_8);
        ReadResult result = SERVICE.read(fixture("no-header.csv"), letters);
        assertThat(result.headers()).containsExactly("A", "B", "C");
        assertThat(result.rows().get(1))
                .containsExactly(Map.entry("A", "2"), Map.entry("B", "Bob"), Map.entry("C", false));

        ReadRequest named = request(
                false,
                List.of("id", "name", "active"),
                Map.of(),
                Map.of("id", ColumnType.INTEGER),
                null,
                '.',
                ',',
                StandardCharsets.UTF_8);
        assertThat(SERVICE.read(fixture("no-header.csv"), named).rows().get(0).get("id"))
                .isEqualTo(1L);
    }

    @Test
    void aShortRowHasNullsButAValueBeyondTheHeaderFails() {
        ReadResult result = SERVICE.read(utf8("a,b,c\n1\n"), ReadRequest.of(Format.CSV));
        assertThat(result.rows().get(0)).containsEntry("b", null).containsEntry("c", null);

        assertThatThrownBy(() -> SERVICE.read(utf8("a,b\n1,2,3\n"), ReadRequest.of(Format.CSV)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("Row 2 has a value in column C, which has no header");
    }

    @Test
    void headerProblemsFail() {
        assertThatThrownBy(() -> SERVICE.read(utf8("a,,c\n1,2,3\n"), ReadRequest.of(Format.CSV)))
                .hasMessageContaining("empty header in column B");
        assertThatThrownBy(() -> SERVICE.read(utf8("a,b,a\n1,2,3\n"), ReadRequest.of(Format.CSV)))
                .hasMessageContaining("duplicate header")
                .hasMessageContaining("[C]");
        assertThatThrownBy(() -> SERVICE.read(utf8("\n\n"), ReadRequest.of(Format.CSV)))
                .hasMessageContaining("no header row");
        assertThatThrownBy(() -> SERVICE.read(
                        utf8("a,b\n1,2\n"),
                        request(true, null, Map.of("a", "b"), Map.of(), null, '.', ',', StandardCharsets.UTF_8)))
                .hasMessageContaining("The mapped headers must be distinct");
    }

    @Test
    void mappingsAndTypesNamingAnUnknownHeaderFail() {
        assertThatThrownBy(() -> SERVICE.read(
                        utf8("a,b\n1,2\n"),
                        request(true, null, Map.of("zzz", "x"), Map.of(), null, '.', ',', StandardCharsets.UTF_8)))
                .hasMessageContaining("'headerMapping' names the header 'zzz'");
        assertThatThrownBy(() -> SERVICE.read(utf8("a,b\n1,2\n"), types(Map.of("zzz", ColumnType.INTEGER))))
                .hasMessageContaining("'columnTypes' names the header 'zzz'");
    }

    @Test
    void aValueThatDoesNotFitItsTypeFailsWithRowAndColumnButNeverTheValue() {
        byte[] csv = utf8("id,qty\n1,5\n2,secret-value\n");

        assertThatThrownBy(() -> SERVICE.read(csv, types(Map.of("qty", ColumnType.INTEGER))))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("Row 3, column B ('qty'): the value is not an integer (column type INTEGER)")
                .hasMessageNotContaining("secret");
    }

    @Test
    void typeConversionsRejectWhatDoesNotFit() {
        assertFails("n\n1.5\n", "n", ColumnType.INTEGER, "is not an integer");
        assertFails("n\n99999999999999999999\n", "n", ColumnType.INTEGER, "does not fit a long integer");
        assertFails("n\n1e99999\n", "n", ColumnType.INTEGER, "exponent out of range");
        assertFails("n\nNaN\n", "n", ColumnType.DOUBLE, "is not a number");
        assertFails("n\n1e999\n", "n", ColumnType.DOUBLE, "is not a finite number");
        assertFails("n\nyes\n", "n", ColumnType.BOOLEAN, "is not true or false");
        assertFails("n\n15.01.2026\n", "n", ColumnType.DATE, "is not a date (yyyy-MM-dd)");
        assertFails("n\n2026-01-15\n", "n", ColumnType.DATETIME, "is not a date-time");
    }

    private static void assertFails(String csv, String column, ColumnType type, String reason) {
        assertThatThrownBy(() -> SERVICE.read(utf8(csv), types(Map.of(column, type))))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining(reason);
    }

    @Test
    void malformedCsvFailsWithoutQuotingTheDocument() {
        assertThatThrownBy(() -> SERVICE.read(utf8("a,b\n\"unterminated,secret\n"), ReadRequest.of(Format.CSV)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as CSV")
                .hasMessageNotContaining("secret")
                .satisfies(e -> assertThat(e.getCause())
                        .isInstanceOf(SpreadsheetOperationException.LibraryFailure.class)
                        .hasMessageNotContaining("secret"));
    }

    @Test
    void limitsFailInsteadOfTruncating() {
        SpreadsheetService small = new SpreadsheetService(new Settings(1024, 3, 3, 10, 1024, 10));
        ReadRequest request = ReadRequest.of(Format.CSV);

        assertThat(small.read(utf8("a,b\n1,2\n3,4\n5,6\n"), request).rows()).hasSize(3); // exactly the limit
        assertThatThrownBy(() -> small.read(utf8("a,b\n1,2\n3,4\n5,6\n7,8\n"), request))
                .hasMessage("The document has more than 3 rows (maxRows)");
        assertThatThrownBy(() -> small.read(utf8("a,b,c,d\n1,2,3,4\n"), request))
                .hasMessage("Row 1 has more than 3 columns (maxColumns)");
        assertThatThrownBy(() -> small.read(utf8("a,b\n12345678901,2\n"), request))
                .hasMessage("Row 2, column A has more than 10 characters (maxCellLength)");
        assertThatThrownBy(() -> small.read(new byte[1025], request))
                .hasMessage("The document is larger than the limit of 1024 bytes (maxDocumentBytes)");
    }

    @Test
    void settingsAreValidated() {
        assertThatThrownBy(() -> new Settings(0, 1, 1, 1, 1, 1)).hasMessageContaining("maxDocumentBytes");
        assertThatThrownBy(() -> new Settings(1, 0, 1, 1, 1, 1)).hasMessageContaining("maxRows");
        assertThatThrownBy(() -> new Settings(1, 1, 20_000, 1, 1, 1)).hasMessageContaining("maxColumns");
        assertThatThrownBy(() -> new Settings(1, 1, 1, 0, 1, 1)).hasMessageContaining("maxCellLength");
        assertThatThrownBy(() -> new Settings(1, 1, 1, 1, 0, 1)).hasMessageContaining("maxUncompressedBytes");
        assertThatThrownBy(() -> new Settings(1, 1, 1, 1, 1, 0)).hasMessageContaining("maxZipEntries");
    }
}
