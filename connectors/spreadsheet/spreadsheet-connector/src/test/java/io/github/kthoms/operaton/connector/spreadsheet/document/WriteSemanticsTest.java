/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.cells;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadResult;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.WriteRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What is written for legacy date types, the 1900 date system, escaping at the length limit and the cell budget. */
class WriteSemanticsTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static Map<String, Object> row(Object... keyValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            row.put((String) keyValues[i], keyValues[i + 1]);
        }
        return row;
    }

    private static WriteRequest request(Format format, List<Map<String, Object>> rows, boolean escape) {
        return new WriteRequest(
                format, rows, null, Map.of(), true, StandardCharsets.UTF_8, false, ',', "Sheet1", escape);
    }

    private static String csv(List<Map<String, Object>> rows) {
        return new String(SERVICE.write(request(Format.CSV, rows, false)).bytes(), StandardCharsets.UTF_8);
    }

    // ---- JDBC date types ----

    @Test
    void javaSqlTypesFromAJdbcResultAreWrittenInsteadOfFailingInToInstant() {
        java.sql.Date date = java.sql.Date.valueOf("2026-03-01");
        java.sql.Timestamp timestamp = java.sql.Timestamp.valueOf("2026-03-01 10:15:30");

        assertThat(csv(List.of(row("d", date, "t", timestamp))))
                .isEqualTo("d,t\r\n2026-03-01,"
                        + java.time.format.DateTimeFormatter.ISO_INSTANT.format(timestamp.toInstant()) + "\r\n");
        // the same through XLSX, read back as the dates they are
        byte[] xlsx = SERVICE.write(request(Format.XLSX, List.of(row("d", date)), false))
                .bytes();
        ReadResult back = SERVICE.read(
                xlsx,
                new ReadRequest(
                        Format.XLSX,
                        true,
                        null,
                        Map.of(),
                        Map.of("d", ColumnType.DATE),
                        StandardCharsets.UTF_8,
                        ',',
                        null,
                        null,
                        '.'));
        assertThat(back.rows().get(0).get("d")).isEqualTo(LocalDate.of(2026, 3, 1));
    }

    @Test
    void aPlainJavaUtilDateIsAnInstant() {
        assertThat(csv(List.of(row("d", new Date(0L))))).isEqualTo("d\r\n1970-01-01T00:00:00Z\r\n");
    }

    @Test
    void javaSqlTimeHasNoDateAndFailsWithAnExplicitMessage() {
        assertThatThrownBy(() -> csv(List.of(row("t", java.sql.Time.valueOf("10:15:30")))))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage(
                        "Row 1 of 'rows', column A ('t'): the value is a java.sql.Time, which has no date; pass it as"
                                + " text or as a date-time");
    }

    // ---- Excel's 1900 date system ----

    @Test
    void datesBeforeTheFirstOfMarch1900AreRefusedForXlsxAndFineForCsv() {
        for (LocalDate date : List.of(LocalDate.of(1900, 1, 15), LocalDate.of(1900, 2, 28))) {
            assertThatThrownBy(() -> SERVICE.write(request(Format.XLSX, List.of(row("d", date)), false)))
                    .hasMessageContaining("is a date before 1 March 1900");
        }
        assertThat(csv(List.of(row("d", LocalDate.of(1900, 1, 15))))).contains("1900-01-15");
    }

    @Test
    void theFirstOfMarch1900IsTheEarliestXlsxDateAndRoundTrips() {
        byte[] xlsx = SERVICE.write(request(Format.XLSX, List.of(row("d", LocalDate.of(1900, 3, 1))), false))
                .bytes();

        ReadResult back = SERVICE.read(
                xlsx,
                new ReadRequest(
                        Format.XLSX,
                        true,
                        null,
                        Map.of(),
                        Map.of("d", ColumnType.DATETIME),
                        StandardCharsets.UTF_8,
                        ',',
                        null,
                        null,
                        '.'));
        assertThat(back.rows().get(0).get("d")).isEqualTo(LocalDateTime.of(1900, 3, 1, 0, 0));
    }

    // ---- escaping and the length limit ----

    @Test
    void theApostropheOfEscapingCountsAgainstTheCellLengthLimit() {
        SpreadsheetService small = new SpreadsheetService(new Settings(1 << 20, 10, 10, 5, 1 << 20, 10));

        // five characters fit; with the apostrophe six do not
        assertThat(new String(
                        small.write(request(Format.CSV, List.of(row("a", "=1234")), false))
                                .bytes(),
                        StandardCharsets.UTF_8))
                .isEqualTo("a\r\n=1234\r\n");
        assertThatThrownBy(() -> small.write(request(Format.CSV, List.of(row("a", "=1234")), true)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("Row 1 of 'rows', column A ('a'): the value has more than 5 characters (maxCellLength)"
                        + " once the apostrophe of escapeFormulas is added");
        // a text that is too long anyway gets the plain message
        assertThatThrownBy(() -> small.write(request(Format.CSV, List.of(row("a", "123456")), true)))
                .hasMessage("Row 1 of 'rows', column A ('a'): the value has more than 5 characters (maxCellLength)");
    }

    @Test
    void aHeaderThatIsTooLongFailsWithAMessageNotALibraryError() {
        SpreadsheetService small = new SpreadsheetService(new Settings(1 << 20, 10, 10, 5, 1 << 20, 10));

        assertThatThrownBy(() -> small.write(request(Format.XLSX, List.of(row("abcdefgh", 1)), false)))
                .hasMessage("The header of column A has more than 5 characters (maxCellLength)");
        assertThatThrownBy(() -> small.write(request(Format.CSV, List.of(row("=abcd", 1)), true)))
                .hasMessage("The header of column A has more than 5 characters (maxCellLength)"
                        + " once the apostrophe of escapeFormulas is added");
    }

    @Test
    void anEmptyStringIsNotRoundTrippedItReadsBackAsNull() {
        byte[] csv = SERVICE.write(request(Format.CSV, List.of(row("a", "", "b", "x")), false))
                .bytes();
        assertThat(SERVICE.read(csv, ReadRequest.of(Format.CSV)).rows().get(0))
                .containsEntry("a", null)
                .containsEntry("b", "x");

        byte[] xlsx = SERVICE.write(request(Format.XLSX, List.of(row("a", "", "b", "x")), false))
                .bytes();
        assertThat(cells(xlsx).get(1)).hasSize(2);
        ReadRequest xlsxRead = new ReadRequest(
                Format.XLSX, true, null, Map.of(), Map.of(), StandardCharsets.UTF_8, ',', null, null, '.');
        assertThat(SERVICE.read(xlsx, xlsxRead).rows().get(0)).containsEntry("a", null);
    }

    // ---- the cell budget ----

    @Test
    void theCellLimitCountsTheHeaderRowOfAWrite() {
        List<Map<String, Object>> rows = List.of(row("a", 1, "b", 2), row("a", 3, "b", 4)); // 3 rows x 2 columns
        SpreadsheetService exactly = new SpreadsheetService(new Settings(1 << 20, 10, 10, 100, 1 << 20, 10, 6));
        SpreadsheetService oneLess = new SpreadsheetService(new Settings(1 << 20, 10, 10, 100, 1 << 20, 10, 5));

        assertThat(exactly.write(request(Format.CSV, rows, false)).rows()).isEqualTo(2);
        assertThatThrownBy(() -> oneLess.write(request(Format.CSV, rows, false)))
                .hasMessage("There are more than 5 cells to write (maxCells)");
        assertThatThrownBy(() -> oneLess.write(request(Format.XLSX, rows, false)))
                .hasMessage("There are more than 5 cells to write (maxCells)");
    }
}
